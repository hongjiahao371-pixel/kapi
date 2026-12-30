package kapi.ledger.data

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kapi.core.io.*
import kapi.ledger.sync.LocalEditWriter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ImportIntelligenceAcceptanceTest {
 @Test fun formatIsLearnedOnlyAfterSuccessfulCommitAndNeverContainsCells()=runBlocking<Unit> {
  val ctx=InstrumentationRegistry.getInstrumentation().targetContext;check(ctx.packageName=="kapi.ledger.verify")
  val db=Room.inMemoryDatabaseBuilder(ctx,KapiDatabase::class.java).build()
  try {
   val editor=LocalEditWriter(db);LedgerRepository(db,editor).ensureSeeded()
   val prefs=ImportCategoryPreferences(ctx);val transfer=LedgerImportExport(db,editor,categoryPreferences=prefs)
   val bytes="验收发生日,验收流向,验收发生额,验收说明\n2026-10-10,支出,12.35,只在本机的秘密商户".toByteArray()
   val t=SmartBillParser.inspect(String(bytes));val key="format:L1:"+ImportIntelligence.formatKey(t)
   val raw=ctx.getSharedPreferences("import-category-mapping-v1",android.content.Context.MODE_PRIVATE)
   raw.edit().remove(key).commit()
   assertTrue(transfer.previewBill(bytes).candidates.isEmpty());assertNull(prefs.format("L1",t))
   val mapping=mapOf(SmartBillParser.Field.TIME to 0,SmartBillParser.Field.DIRECTION to 1,SmartBillParser.Field.AMOUNT to 2,SmartBillParser.Field.NOTE to 3)
   val p=transfer.preview(SmartBillParser.preview(t,mapping))
   assertNull(prefs.format("L1",t));assertEquals(1235L,p.candidates.single().row.amountMinor)
   assertFalse(transfer.canSaveTemplate())
   transfer.canSaveTemplate={true} // this acceptance case exercises the opt-in template path
   assertTrue(transfer.commit(p,setOf(0),null,"v2",true) is LedgerImportExport.ImportResult.Failed)
   assertNull(prefs.format("L1",t));assertTrue(db.txnDao().allNotDeleted().isEmpty())
   assertTrue(transfer.commit(p,setOf(0),"A1","v2",true) is LedgerImportExport.ImportResult.Ok)
   val repeated=transfer.previewBill(bytes);assertEquals(1,repeated.candidates.size);assertTrue(repeated.candidates.none{it.match==LedgerImportExport.Match.NEW})
   val saved=raw.getString(key,"").orEmpty();assertTrue(saved.isNotBlank())
   for(s in listOf("秘密商户","12.35","2026-10-10"))assertFalse(saved.contains(s))
   assertNull(prefs.format("other-ledger",t));raw.edit().remove(key).commit()
  }finally{db.close()}
 }
}
