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
}
