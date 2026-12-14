package kapi.core.io
import org.junit.Test
import org.junit.Assert.*

class BankPdfRulesTest {
    private val bank=TransferRow(1791609549000,"EXPENSE",1230,source=BankPdfTable.SOURCE,
        externalKey="BANK_ICBC:synthetic",note="银行摘要：消费｜渠道：快捷支付")
    @Test fun walletReceiptNearBankDebitIsReviewOnly() {
        val old=bank.copy(source=BankBillParser.SOURCE_ALIPAY,externalKey="ALIPAY_TXN:one",account="支付宝",merchant="超市")
        assertEquals(ImportDuplicateMatcher.Reason.BANK_PAYMENT_TIME,ImportDuplicateMatcher(listOf(old)).suspected(bank).single().reason)
    }
    @Test fun bankAndWalletFarApartOrDifferentMoneyDoNotMatch() {
        val old=bank.copy(source=BankBillParser.SOURCE_WECHAT,externalKey="WECHAT_TXN:one",account="微信")
        assertTrue(ImportDuplicateMatcher(listOf(old.copy(occurredAt=old.occurredAt+121000))).suspected(bank).isEmpty())
        assertTrue(ImportDuplicateMatcher(listOf(old.copy(amountMinor=1231))).suspected(bank).isEmpty())
    }
    @Test fun genericManualCashWithoutPaymentEvidenceDoesNotMatchBankDebit() {
        assertTrue(ImportDuplicateMatcher(listOf(bank.copy(source="MANUAL",externalKey=null,account="现金",note="其他"))).suspected(bank).isEmpty())
    }
    @Test fun ambiguousBankTypesStayInIssuesRegardlessOfColumnMapping() {
        val headers=listOf("时间","收支","金额","银行待核对提示")
        val p=SmartBillParser.preview(SmartBillParser.Table(headers,listOf(listOf("2026-10-10 13:19:09","支出","12.30","充值需要确认目标账户")),
            SmartBillParser.infer(headers),BankPdfTable.SOURCE))
        assertEquals(0,p.rows.size);assertEquals(1,p.issues.size)
        assertFalse(SmartBillParser.allowsCategoryPreservation(BankPdfTable.SOURCE))
    }
    @Test fun malformedOrUnsupportedPdfPagesCannotBecomeGenericTextBills() {
        assertThrows(IllegalArgumentException::class.java) {BillFileReader.inspect("%PDF-1.7".toByteArray())}
        assertThrows(IllegalArgumentException::class.java) {BankPdfTable.inspect(listOf(BankPdfTable.Page(emptyList())))}
    }
}
