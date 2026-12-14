package kapi.core.io

import kapi.core.auto.TransactionTime
import org.junit.Test
import org.junit.Assert.*

class ImportIntelligenceTest {
    private val h="交易日期,摘要,交易金额,账户余额,对方户名"
    private fun preview(s:String)=SmartBillParser.preview(SmartBillParser.inspect(s))
    @Test fun knownProfilesHaveVersionedSignaturesAndAmbiguousHeadersStayGeneric() {
        assertEquals("CCB_SIGNED_V2",ImportProfiles.detect(listOf("交易日期","交易金额","账户余额","摘要","对方账号与户名"))?.id)
        assertNull(ImportProfiles.detect(listOf("日期","金额","备注")))
        assertEquals(4,ImportProfiles.all.map {it.id}.distinct().size)
    }
    @Test fun financialNatureIsPendingUntilExplicitlyReviewedAndOriginalNeverChanges() {
        val p=preview(h+"\n20261010,信用卡还款,200,500,银行\n20261010,ETC通行费,-12.35,487.65,通行公司\n20261010,退款,2,489.65,餐厅")
        assertEquals(1,p.rows.size);assertEquals(2,p.issues.size);assertEquals(0L,p.incomeMinor)
        val normal=ImportReview.repair(p.table,1,mapOf(SmartBillParser.Field.NATURE to "NORMAL"))
        assertEquals(2,normal.rows.size);assertEquals(1,normal.issues.size);assertEquals(20000L,normal.incomeMinor)
        assertEquals("",p.table.records[0][p.table.mapping.getValue(SmartBillParser.Field.NATURE)])
        val moved=ImportReview.repair(p.table,1,mapOf(SmartBillParser.Field.NATURE to "TRANSFER",SmartBillParser.Field.TO_ACCOUNT to "信用卡",SmartBillParser.Field.ACCOUNT to "储蓄卡"))
        assertEquals("信用卡",moved.rows.first().toAccount);assertEquals("EXPENSE",moved.rows.first().direction);assertEquals(0L,moved.incomeMinor)
        val missing=ImportReview.repair(p.table,1,mapOf(SmartBillParser.Field.NATURE to "TRANSFER"));assertEquals(2,missing.issues.size)
        val ignored=ImportReview.repair(p.table,1,mapOf(SmartBillParser.Field.NATURE to "IGNORE"));assertEquals(1,ignored.neutral)
        val bad=ImportReview.repair(p.table,1,mapOf(SmartBillParser.Field.NATURE to "NORMAL",SmartBillParser.Field.AMOUNT to "1.005"));assertEquals(1,bad.rows.size)
    }
    @Test fun transferFeesRemainExpensesButCashMovementAndFeeReversalNeedReview() {
        assertNull(ImportIntelligence.natureWarning("跨行转账手续费"))
        assertNotNull(ImportIntelligence.natureWarning("手续费退回"))
        for(s in listOf("现金存款","ATM取款","银证转入","贷款放款")) assertNotNull(s,ImportIntelligence.natureWarning(s))
    }
    @Test fun fullStatementTotalsIncludePendingNatureAndMismatchBlocksAllWrites() {
        val p=preview(h+"\n20261010,消费,-10,20,餐厅\n20261010,退款,2,22,餐厅\n合计金额,,-8,,")
        assertEquals(1,p.rows.size);assertEquals(1,p.issues.size);assertTrue(p.checks.single().contains("已核对"))
        val bad=preview(h+"\n20261010,消费,-10,20,餐厅\n合计金额,,-11,,")
        assertTrue(bad.rows.isEmpty());assertEquals(0,bad.issues.single().row)
        val corrected=ImportReview.repair(bad.table,1,mapOf(SmartBillParser.Field.AMOUNT to "-11"))
        assertEquals(1100L,corrected.expenseMinor);assertTrue(corrected.issues.isEmpty())
    }
    private fun bank()=TransferRow(1791609549000,"EXPENSE",1235,note="支付宝消费",account="工商银行(5678)",source=SmartBillParser.SOURCE_BANK_TABLE,timeEvidence=TransactionTime.Evidence(1791609549000,"IMPORT_TIME","MINUTE"))
    private fun wallet()=bank().copy(note="普通付款",account="工商银行(5678)",source=BankBillParser.SOURCE_ALIPAY,externalKey="ALIPAY_TXN:123456789012")
    @Test fun bankPaymentEvidenceNeedsChannelPreciseTimeAndMatchingCardOrMerchant() {
        val b=bank();val w=wallet()
        assertEquals(ImportDuplicateMatcher.Reason.BANK_PAYMENT_TIME,ImportDuplicateMatcher(listOf(w)).suspected(b).single().reason)
        for(other in listOf(b.copy(account="工商银行(1234)"),b.copy(timeEvidence=b.timeEvidence!!.copy(precision="DATE")),b.copy(note="财付通消费"),b.copy(occurredAt=b.occurredAt+121000),b.copy(amountMinor=1236))) assertTrue(ImportDuplicateMatcher(listOf(w)).suspected(other).isEmpty())
        assertTrue(ImportDuplicateMatcher(listOf(w,w.copy(externalKey="ALIPAY_TXN:999999999999"))).suspected(b).size==2)
    }
    @Test fun aiOnlyProposesIndicesAndCannotChangeNatureMoneyOrIdentity() {
        val t=SmartBillParser.inspect("发生日,流向,发生额,附言\n2026-10-10,支出,12.35,秘密商户")
        val prompt=ImportFieldAI.prompt(t)
        assertFalse(prompt.contains("秘密商户"));assertFalse(prompt.contains("12.35"));assertFalse(prompt.contains("2026-10-10"))
        val m=ImportFieldAI.parse("""{"mapping":{"TIME":0,"DIRECTION":1,"AMOUNT":2,"NOTE":3}}""",t)
        val p=SmartBillParser.preview(t,m);assertEquals(1235L,p.expenseMinor);assertEquals("秘密商户",p.rows.single().note)
        for(raw in listOf("""{"mapping":{"TIME":0,"AMOUNT":0}}""","""{"mapping":{"TIME":0,"AMOUNT":99}}""","""{"mapping":{"TIME":0,"AMOUNT":2,"NATURE":1}}""","""{"mapping":{"TIME":0,"AMOUNT":2},"amount":1}""")) assertTrue(runCatching{ImportFieldAI.parse(raw,t)}.isFailure)
    }
    @Test fun accountHintsNeverReturnConflictingCardAndVirtualColumnsKeepImportIdentityStable() {
        assertEquals(listOf("工商银行(5678)"),ImportIntelligence.accountCandidates("工商银行储蓄卡(5678)",listOf("工商银行(1234)","工商银行(5678)")))
        val t=SmartBillParser.inspect(h+",交易号\n20261010,消费,-1,10,餐厅,123456789012")
        assertFalse(t.identityHeaders!!.contains("交易性质（核对）"));assertTrue(ImportIntelligence.profile(t).endsWith("v2"))
    }
}
