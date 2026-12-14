package kapi.ledger.data

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import kapi.ledger.pro.BookSelection
import kapi.ledger.sync.LocalEditWriter
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ManualBookScopeTest {
 @Test fun tagFailureRollsBackBillAndPendingChangesBeforeRetry()=runBlocking<Unit> {
  val context=InstrumentationRegistry.getInstrumentation().targetContext;check(context.packageName=="kapi.ledger.verify")
  val db=Room.inMemoryDatabaseBuilder(context,KapiDatabase::class.java).build()
  try {
   val writer=LocalEditWriter(db)
   writer.saveAccount(AccountEntity("A1","L1","现金","CASH"),"atomic")
   val syncBefore=db.syncStateDao().get()
   db.openHelper.writableDatabase.execSQL("CREATE TRIGGER reject_test_tag BEFORE INSERT ON txn_tag BEGIN SELECT RAISE(ABORT, 'tag write failed'); END")
   assertTrue(runCatching {writer.createTransaction(500,"EXPENSE","A1",System.currentTimeMillis(),"L1","atomic",tags=listOf("测试标签"))}.isFailure)
   assertTrue(db.txnDao().allIncludingDeleted().isEmpty())
   assertEquals(syncBefore,db.syncStateDao().get())
   db.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_test_tag")
   val saved=writer.createTransaction(500,"EXPENSE","A1",System.currentTimeMillis(),"L1","atomic",tags=listOf("测试标签"))
   assertEquals(1,db.txnDao().allIncludingDeleted().size)
   assertEquals(listOf("测试标签"),db.txnTagDao().tagsFor(saved.id))
   assertTrue(saved.pendingJson.contains("测试标签"))
  }finally {db.close()}
 }
 @Test fun selectedBookDuplicateLookupAndAccountScopeAreEnforcedBeforeWriting()=runBlocking<Unit> {
  val context=InstrumentationRegistry.getInstrumentation().targetContext;check(context.packageName=="kapi.ledger.verify")
  val selection=BookSelection(context);val previous=selection.selected.value
  val db=Room.inMemoryDatabaseBuilder(context,KapiDatabase::class.java).build()
  try {
   val writer=LocalEditWriter(db);val repo=LedgerRepository(db,writer).apply {bookSelection=selection}
   writer.saveAccount(AccountEntity("A1","L1","共享现金","CASH"),"scope")
   writer.saveAccount(AccountEntity("restricted","L1","个人银行卡","DEBIT",ledgerScopeJson="[\"L1\"]"),"scope")
   val now=System.currentTimeMillis()
   val old=writer.createTransaction(100,"EXPENSE","A1",now,"L1","scope",merchant="同名餐厅")
   selection.select("B2");assertNull(repo.findDuplicateTxn("同名餐厅",100,"EXPENSE",now))
   val other=writer.createTransaction(100,"EXPENSE","A1",now,"B2","scope",merchant="同名餐厅")
   assertEquals(other.id,repo.findDuplicateTxn("同名餐厅",100,"EXPENSE",now)?.id)
   val before=db.txnDao().allIncludingDeleted()
   assertTrue(runCatching {writer.createTransaction(100,"EXPENSE","restricted",now,"B2","scope")}.isFailure)
   assertTrue(runCatching {writer.createTransaction(100,"EXPENSE","A1",now,"B2","scope",toAccountId="restricted")}.isFailure)
   assertEquals(before,db.txnDao().allIncludingDeleted())
   selection.select("L1");assertEquals(old.id,repo.findDuplicateTxn("同名餐厅",100,"EXPENSE",now)?.id)
  }finally {db.close();selection.select(previous)}
 }
}
