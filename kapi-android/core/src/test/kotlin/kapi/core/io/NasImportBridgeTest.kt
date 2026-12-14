package kapi.core.io
import org.junit.Test
import org.junit.Assert.*

class NasImportBridgeTest {
 private val row=TransferRow(1791609549000,"EXPENSE",1230,note="账本：测试",source=SmartBillParser.SOURCE_ICOST)
 @Test fun deletedExactIdentityIsOfferedForExplicitRestoration(){
  val r=row.copy(externalKey="ALIPAY_TXN:test-id")
  val p=NasImportMain.execute(NasImportMain.Request("match",ledgerId="L1",rows=listOf(r),existing=listOf(NasImportMain.Existing("deleted","L1",true,r))))
  assertEquals("DELETED",p.candidates.single().match);assertTrue(p.candidates.single().existingDeleted)
  assertEquals(TransferFingerprint.stableImportId("ALIPAY_TXN:test-id","EXPENSE"),p.candidates.single().importId)
 }
 @Test fun deletedWeakContentDoesNotBlockReimport(){
  val p=NasImportMain.execute(NasImportMain.Request("match",ledgerId="L1",rows=listOf(row),existing=listOf(NasImportMain.Existing("old","L1",true,row))))
  assertEquals("NEW",p.candidates.single().match)
 }
 @Test fun deletedExactInAnotherLedgerCannotBeRestoredHere(){
  val r=row.copy(externalKey="ALIPAY_TXN:test-id")
  val p=NasImportMain.execute(NasImportMain.Request("match",ledgerId="L2",rows=listOf(r),existing=listOf(NasImportMain.Existing("deleted","L1",true,r))))
  assertEquals("DUPLICATE",p.candidates.single().match)
 }
 @Test fun activeExactTakesPriorityOverLegacyDeletedDuplicate(){
  val r=row.copy(externalKey="ALIPAY_TXN:test-id")
  val p=NasImportMain.execute(NasImportMain.Request("match",ledgerId="L1",rows=listOf(r),existing=listOf(NasImportMain.Existing("active","L1",false,r),NasImportMain.Existing("deleted","L1",true,r))))
  assertEquals("DUPLICATE",p.candidates.single().match);assertEquals("active",p.candidates.single().existingId)
 }
 @Test fun assignedAccountStillProducesReviewForRepeatedForeignExport(){
  val p=NasImportMain.execute(NasImportMain.Request("match",ledgerId="L1",rows=listOf(row),existing=listOf(NasImportMain.Existing("old","L1",false,row.copy(account="现金",category="午餐")))))
  assertEquals("SUSPECTED",p.candidates.single().match)
 }
 @Test fun weakMatchingStaysInSelectedLedger(){
  val p=NasImportMain.execute(NasImportMain.Request("match",ledgerId="L2",rows=listOf(row),existing=listOf(NasImportMain.Existing("old","L1",false,row))))
  assertEquals("NEW",p.candidates.single().match)
 }
 @Test fun distinctPaymentIdentitiesNeverBecomeWeakDuplicates(){
  val p=NasImportMain.execute(NasImportMain.Request("match",ledgerId="L1",rows=listOf(row.copy(externalKey="ALIPAY_TXN:one")),existing=listOf(NasImportMain.Existing("old","L1",false,row.copy(externalKey="ALIPAY_TXN:two")))))
  assertEquals("NEW",p.candidates.single().match)
 }
}

class NasImportRepairTest {
 @Test fun repairsAccumulateWithoutChangingOriginalAndFieldsCannotEditIdentity(){
  val text="支付宝账单\n交易时间,交易分类,收/支,金额,交易订单号\n错误,测试分类,支出,1.29,123456789012\n2026-10-11,测试分类,支出,1.005,123456789013"
  val file=java.util.Base64.getEncoder().encodeToString(text.toByteArray())
  val original=NasImportMain.execute(NasImportMain.Request("parse",file=file))
  assertEquals(2,original.issueCount);assertEquals(2,original.sourceRecords)
  val fields=NasImportMain.execute(NasImportMain.Request("fields",file=file,repairRow=1))
  assertEquals("错误",fields.repairValues[SmartBillParser.Field.TIME]);assertFalse(fields.repairValues.containsKey(SmartBillParser.Field.ID))
  val edits=listOf(NasImportMain.Edit(1,mapOf(SmartBillParser.Field.TIME to "2026-10-10")),NasImportMain.Edit(2,mapOf(SmartBillParser.Field.AMOUNT to "1.80")))
  val fixed=NasImportMain.execute(NasImportMain.Request("repair",file=file,edits=edits))
  assertEquals(309L,fixed.expenseMinor);assertEquals(2,fixed.rows.size);assertEquals(0,fixed.issueCount);assertEquals(2,fixed.correctedRows)
  assertEquals(2,NasImportMain.execute(NasImportMain.Request("parse",file=file)).issueCount)
  assertTrue(runCatching {NasImportMain.execute(NasImportMain.Request("repair",file=file,edits=listOf(NasImportMain.Edit(1,mapOf(SmartBillParser.Field.ID to "other")))))}.isFailure)
  assertTrue(runCatching {NasImportMain.execute(NasImportMain.Request("fields",file=file,repairRow=0))}.isFailure)
 }
}
