package kapi.core.io

import kapi.core.auto.TransactionTime
import kapi.core.llm.ForeignMoney
import org.junit.Assert.*
import org.junit.Test

class BankScreenMatchTest {
    private val at = 1781322315000L
    private val time = TransactionTime.Evidence(at, "PAYMENT")
    private val bank = TransferRow(at, "EXPENSE", 1550, merchant="微信支付-春晖咖啡", account="建设银行储蓄卡(1234)",
        source=BankScreenMatch.SOURCE, externalKey="BANK_TXN:建设银行:202600000001", timeEvidence=time)
    private val wechat = TransferRow(at+3000, "EXPENSE", 1550, merchant="春晖咖啡", account="微信",
        source=BankBillParser.SOURCE_WECHAT, externalKey="WECHAT_TXN:420000000000001", timeEvidence=time.copy(selectedAt=at+3000))

    private fun verifyBoth(expected: Boolean, one: TransferRow, two: TransferRow) {
        for ((a,b) in listOf(one to two, two to one)) {
            assertEquals(expected, BankScreenMatch.possible(a, b))
            val hits = ImportDuplicateMatcher(listOf(a)).suspected(b)
            assertEquals(if (expected) listOf(ImportDuplicateMatcher.Reason.BANK_PAYMENT_TIME) else emptyList(), hits.map { it.reason })
        }
    }

    @Test fun distinctBankAndWalletReferencesCanOfferComparisonInEitherOrder() {
        verifyBoth(true, bank, wechat)
        verifyBoth(true, bank, wechat.copy(source="LOCAL_FALLBACK", externalKey=null))
        verifyBoth(true, bank.copy(merchant="支付宝-春晖咖啡"),
            wechat.copy(source=BankBillParser.SOURCE_ALIPAY, account="支付宝", externalKey="ALIPAY_TXN:20261200000001"))
        verifyBoth(true, bank.copy(direction="INCOME"), wechat.copy(direction="INCOME"))
        verifyBoth(true, bank.copy(externalKey=wechat.externalKey), wechat)
    }

    @Test fun unlikeProviderOrdersChannelsAndCardsAreNotInterchangeable() {
        verifyBoth(false, bank, bank.copy(externalKey="BANK_TXN:建设银行:202600000002"))
        verifyBoth(false, bank.copy(externalKey="WECHAT_TXN:420000000000002"), wechat)
        verifyBoth(false, bank, wechat.copy(account="建行信用卡(9999)"))
        verifyBoth(false, bank, wechat.copy(account="招商银行信用卡(1234)"))
        verifyBoth(false, bank, wechat.copy(source=BankBillParser.SOURCE_ALIPAY, account="支付宝", externalKey="ALIPAY_TXN:2026000001"))
    }

    @Test fun amountAloneOrIncompleteEvidenceCannotSuggestAMatch() {
        verifyBoth(false, bank.copy(merchant=null), wechat.copy(merchant=null))
        verifyBoth(false, bank, wechat.copy(merchant="长青书店"))
        verifyBoth(false, bank, wechat.copy(occurredAt=at+120001))
        verifyBoth(false, bank, wechat.copy(amountMinor=1560))
        verifyBoth(false, bank, wechat.copy(direction="INCOME"))
        verifyBoth(false, bank, wechat.copy(toAccount="现金"))
        verifyBoth(false, bank, wechat.copy(timeEvidence=time.copy(precision="DATE")))
        verifyBoth(false, bank, wechat.copy(currencyConversionJson="{}"))
        verifyBoth(false, bank, wechat.copy(timeEvidence=time.copy(precision="READ_TIME")))
    }

    @Test fun unionPayIdentifiedCnyIsLocalMoneyButDoesNotOverrideAnyOtherGuard() {
        val local = ForeignMoney.identifiedCny("15.50", "2026-06-13")
        val debit = bank.copy(merchant="云闪付-春晖咖啡")
        val union = wechat.copy(source="UNIONPAY_SCREEN", externalKey=null, account="建行储蓄卡[1234]",
            currencyConversionJson=local.encode())
        verifyBoth(true, debit, union)
        // Posted wallet rows can lose the original app label after a manual edit.
        verifyBoth(true, debit, union.copy(source="MANUAL"))
        verifyBoth(false, debit, union.copy(account="建行储蓄卡[5678]"))
        verifyBoth(false, bank, union)
        verifyBoth(false, debit, union.copy(merchant=null, account=null))
        for (fx in listOf(local.copy(kind="REFERENCE"), local.copy(originalAmount="15.49"),
            local.copy(baseAmountMinor=1551), local.copy(rateToCny="1.01"),
            ForeignMoney.settled("USD","2.10",1550,"2026-06-13"),
            ForeignMoney.reference("USD","15.50","1","2026-06-13","test"))) {
            verifyBoth(false, debit, union.copy(currencyConversionJson=fx.encode()))
        }
    }

    @Test fun genericMerchantNeedsBankCardOrPreciseWalletEvidence() {
        val bare = bank.copy(merchant="微信支付")
        verifyBoth(true, bare, wechat.copy(account="建行(1234)"))
        verifyBoth(true, bare, wechat.copy(occurredAt=at, timeEvidence=time))
        verifyBoth(false, bare, wechat.copy(occurredAt=at, timeEvidence=time.copy(precision="MINUTE")))
        verifyBoth(false, bare, wechat)
        verifyBoth(false, bare.copy(merchant=null, note=null), wechat.copy(occurredAt=at, timeEvidence=time))
    }

    @Test fun bankFilesCanBeReviewedWithoutReplacingAnExistingPaymentId() {
        val file = wechat.copy(account="建设银行(1234)", source=SmartBillParser.SOURCE_BANK_TABLE, externalKey="BILL_GENERIC:abc:123")
        verifyBoth(true, bank, file)
        verifyBoth(true, bank, file.copy(source=BankPdfTable.SOURCE))
        verifyBoth(false, bank, file.copy(account="建行(5678)"))
        assertEquals(2, ImportDuplicateMatcher(listOf(file, wechat)).suspected(bank).size)
        val mapped = file.copy(account=null)
        val matcher = ImportDuplicateMatcher(listOf(bank))
        assertTrue(matcher.suspected(mapped, bankEvidence=file.copy(account="建行(5678)")).isEmpty())
        assertEquals(1, matcher.suspected(mapped, bankEvidence=file).size)
    }
}
