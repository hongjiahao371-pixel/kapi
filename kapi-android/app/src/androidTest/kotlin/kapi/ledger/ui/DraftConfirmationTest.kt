package kapi.ledger.ui

import android.os.SystemClock
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kapi.ledger.data.*
import kapi.ledger.sync.LocalEditWriter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DraftConfirmationTest {
 private val instrument = InstrumentationRegistry.getInstrumentation()
 private fun draft(id:String,amount:Long,account:String="A1",duplicate:String?=null)=AutoDraftEntity(
  id,"L1",amount,"EXPENSE",System.currentTimeMillis(),merchant="队列测试$id",accountId=account,
  source="A11Y",confidence=.95,fingerprint=id,createdAt=System.currentTimeMillis(),likelyDuplicateOf=duplicate)
 private suspend fun exercise(test:suspend (KapiDatabase,DraftsViewModel)->Unit) {
  check(instrument.targetContext.packageName=="kapi.ledger.verify")
  val db=Room.inMemoryDatabaseBuilder(instrument.targetContext,KapiDatabase::class.java).build()
  val writer=LocalEditWriter(db);val repo=LedgerRepository(db,writer);repo.ensureSeeded()
  val model=DraftsViewModel(db,repo,writer,{"queue-test"});val lifecycle=ViewModelStore()
  instrument.runOnMainSync {lifecycle.put("queue",model)}
  try {test(db,model)} finally {instrument.runOnMainSync {lifecycle.clear()};db.close()}
 }
 private fun finish(model:DraftsViewModel) {
  val deadline=SystemClock.uptimeMillis()+6000
  while(model.busy.value && SystemClock.uptimeMillis()<deadline) SystemClock.sleep(20)
  assertFalse("Queue remained busy",model.busy.value)
 }
 @Test fun snapshotDiscardSkipsNewAndUpdatedDrafts()=runBlocking<Unit> {exercise {db,model->
  val first=draft("first",100);val second=draft("second",200);val third=draft("third",300)
  listOf(first,second.copy(amountMinor=210),third).forEach {db.autoDraftDao().upsert(it)}
  instrument.runOnMainSync {model.discardAll(listOf(first,second))};finish(model)
  assertNull(db.autoDraftDao().byId(first.id))
  assertEquals(210L,db.autoDraftDao().byId(second.id)?.amountMinor)
  assertEquals(2,db.autoDraftDao().count())
 }}
 @Test fun cannotDirectlyPostWeakMatchAndCanKeepOriginal()=runBlocking<Unit> {exercise {db,model->
  val prior=LocalEditWriter(db).createTransaction(1250,"EXPENSE","A1",System.currentTimeMillis(),"L1","queue-test",merchant="咖啡店")
  val twin=draft("twin",1250,duplicate=prior.id)
  db.autoDraftDao().upsert(twin)
  instrument.runOnMainSync {model.confirm(twin)};finish(model)
  assertNotNull(db.autoDraftDao().byId(twin.id))
  instrument.runOnMainSync {model.keepExisting(twin,prior)};finish(model)
  assertNull(db.autoDraftDao().byId(twin.id))
  assertEquals(prior,db.txnDao().allNotDeleted().single())
 }}
 @Test fun failedSingleConfirmationIsVisibleAndRetainsDraft()=runBlocking<Unit> {exercise {db,model->
  val bad=draft("bad",100,"missing");db.autoDraftDao().upsert(bad)
  instrument.runOnMainSync {model.confirm(bad)};finish(model)
  assertNotNull(db.autoDraftDao().byId(bad.id));assertTrue(db.txnDao().allNotDeleted().isEmpty())
  assertTrue(model.feedbackIsError.value);assertTrue(model.feedback.value.orEmpty().contains("草稿仍保留"))
 }}
 @Test fun batchReadsFreshQueueKeepsFailuresAndSkipsSuspectedDuplicates()=runBlocking<Unit> {exercise {db,model->
  val good=draft("good",100);val bad=draft("bad",200,"missing");val twin=draft("twin",300,duplicate="existing")
  listOf(good,bad,twin).forEach {db.autoDraftDao().upsert(it)}
  // No collector: the screen's cached StateFlow is still empty. The action must read the DAO.
  assertTrue(model.state.value.isEmpty())
  instrument.runOnMainSync {model.confirmAll()};finish(model)
  assertEquals(100L,db.txnDao().allNotDeleted().single().amountMinor)
  assertNotNull(db.autoDraftDao().byId("bad"));assertNotNull(db.autoDraftDao().byId("twin"))
  assertTrue(model.feedback.value.orEmpty().contains("已入账 1 笔，2 笔仍待确认"))
  db.autoDraftDao().upsert(bad.copy(accountId="A1"));db.autoDraftDao().upsert(twin.copy(likelyDuplicateOf=null))
  instrument.runOnMainSync {model.confirmAll()};finish(model)
  assertEquals(600L,db.txnDao().allNotDeleted().sumOf {it.amountMinor})
  assertFalse(model.feedbackIsError.value);assertEquals("已入账 2 笔。",model.feedback.value)
 }}
 @Test fun reentrantActionsAreIgnoredUntilTheFirstFinishes()=runBlocking<Unit> {exercise {db,model->
  val first=draft("first",100);val second=draft("second",200)
  db.autoDraftDao().upsert(first);db.autoDraftDao().upsert(second)
  instrument.runOnMainSync {model.confirm(first);model.confirm(second)};finish(model)
  assertEquals(1,db.txnDao().allNotDeleted().size);assertNotNull(db.autoDraftDao().byId(second.id))
 }}
 @Test fun categoryConflictSurvivesBulkAndRequiresOneFreshChoice()=runBlocking<Unit> {exercise {db,model->
  val unresolved=draft("review",210).copy(merchant="松林小铺")
  val ids=db.categoryDao().allForPush().filter { !it.deleted && it.ledgerId=="L1" && it.kind=="EXPENSE" }
   .take(2).map { it.id }
  assertEquals(2,ids.size)
  ids.forEachIndexed { i,id ->
   db.categoryRuleDao().upsert(CategoryRuleEntity("same-$i","L1","MERCHANT_EXACT","松林小铺",id,i.toLong()))
  }
  db.autoDraftDao().upsert(unresolved)
  db.autoDraftDao().upsert(draft("ordinary",510))
  instrument.runOnMainSync {model.confirmAll()};finish(model)
  assertEquals(510L,db.txnDao().allNotDeleted().single().amountMinor)
  assertNull(model.categoryCheck.value)
  assertEquals(unresolved,db.autoDraftDao().byId(unresolved.id))
  instrument.runOnMainSync {model.confirm(unresolved)};finish(model)
  val first=requireNotNull(model.categoryCheck.value)
  assertEquals(ids.toSet(),first.paths.keys)
  val edited=unresolved.copy(amountMinor=290)
  db.autoDraftDao().upsert(edited)
  instrument.runOnMainSync {model.confirmCategory(first,ids.first())};finish(model)
  assertTrue(model.feedbackIsError.value)
  assertEquals(edited,db.autoDraftDao().byId(edited.id))
  instrument.runOnMainSync {model.confirm(edited)};finish(model)
  val current=requireNotNull(model.categoryCheck.value)
  repeat(2) {instrument.runOnMainSync {model.confirmCategory(current,ids.last())};finish(model)}
  val posted=db.txnDao().allNotDeleted().single {it.merchant=="松林小铺"}
  assertEquals(290L,posted.amountMinor)
  assertEquals(ids.last(),posted.categoryId)
  assertEquals("MANUAL",posted.source)
  assertNull(db.autoDraftDao().byId(edited.id))
  assertNull(model.categoryCheck.value)
  assertEquals(2,db.txnDao().allNotDeleted().size)
 }}
 @Test fun conflictedRmbDraftRejectsInvalidAmountsAndRequiresIndividualConfirmation()=runBlocking<Unit> {exercise {db,model->
  val pending=draft("rmb-conflict",0).copy(direction="UNKNOWN",rawText="证据金额待核对\n账单详情\n交易成功\n测试商户")
  db.autoDraftDao().upsert(pending)
  for (value in listOf("0","-11.00","3.141","12元")) {
   instrument.runOnMainSync {model.resolveRmbAmount(pending,value)};finish(model)
   assertEquals(0L,db.autoDraftDao().byId(pending.id)?.amountMinor)
   assertTrue(model.feedbackIsError.value)
  }
  instrument.runOnMainSync {model.resolveRmbAmount(pending,"42.50")};finish(model)
  val withAmount=requireNotNull(db.autoDraftDao().byId(pending.id))
  assertEquals(4250L,withAmount.amountMinor)
  assertEquals(pending.rawText,withAmount.rawText)
  assertTrue(withAmount.sources.split(',').contains("MANUAL_AMOUNT"))
  assertTrue(db.txnDao().allNotDeleted().isEmpty())
  instrument.runOnMainSync {model.confirm(withAmount)};finish(model)
  assertTrue(db.txnDao().allNotDeleted().isEmpty())
  instrument.runOnMainSync {model.chooseDirection(withAmount,"EXPENSE")};finish(model)
  instrument.runOnMainSync {model.confirmAll()};finish(model)
  assertTrue(db.txnDao().allNotDeleted().isEmpty())
  val reviewed=requireNotNull(db.autoDraftDao().byId(pending.id))
  instrument.runOnMainSync {model.confirm(reviewed)};finish(model)
  assertEquals(4250L,db.txnDao().allNotDeleted().single().amountMinor)
  assertNull(db.autoDraftDao().byId(pending.id))
 }}
}
