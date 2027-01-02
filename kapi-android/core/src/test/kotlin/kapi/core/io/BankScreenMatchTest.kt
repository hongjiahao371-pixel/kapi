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

    @Test fun bankNamesMatchWholeLabelsAndUnambiguousAccountTokensOnly() {
        for ((name, alias, canonical) in listOf(
            Triple("中国工商银行","工行","工商银行"),
            Triple("中国建设银行","建行","建设银行"),
            Triple("中国农业银行","农行","农业银行"),
            Triple("中国银行","中行","中国银行"),
            Triple("招商银行","招行","招商银行"),
            Triple("交通银行","交行","交通银行"),
            Triple("中国邮政储蓄银行","邮储","邮储银行"),
            Triple("上海浦东发展银行","浦发","浦发银行"),
            Triple("中国民生银行","民生","民生银行"),
        )) {
            assertEquals(canonical, BankScreenMatch.knownIssuer(name))
            assertEquals(canonical, BankScreenMatch.exactIssuer(alias))
            assertEquals(canonical, BankScreenMatch.issuer("工资卡 · ${alias}储蓄卡(1234)"))
            assertEquals(canonical, BankScreenMatch.issuer("${name}信用卡尾号 1234"))
        }
        assertNull(BankScreenMatch.knownIssuer("昆明示例银行"))
        assertEquals("昆明示例银行", BankScreenMatch.exactIssuer("昆明示例银行"))
        assertEquals("昆明示例银行", BankScreenMatch.issuer("昆明示例银行借记卡(0001)"))
        assertNull(BankScreenMatch.exactIssuer("工商银行（1234）"))
        assertNull(BankScreenMatch.exactIssuer("工商银行建设银行"))
        assertNull(BankScreenMatch.issuer("平安保险(1234)"))
        assertNull(BankScreenMatch.issuer("中行/招行(1234)"))
        assertNull(BankScreenMatch.issuer("交行程费用(1234)"))
        assertNull(BankScreenMatch.tail("招行(1234) / 工行(5678)"))
    }

    @Test fun matchingActualCardCanSuggestReviewButNeverTrumpsCardOrChannelConflicts() {
        for ((route, pay) in listOf(
            "微信支付" to wechat, "支付宝" to wechat.copy(
                source=BankBillParser.SOURCE_ALIPAY, externalKey="ALIPAY_TXN:20261200000001")
        )) {
            val cardDebit = bank.copy(merchant=route)
            val paid = pay.copy(account="建行借记卡(1234)")
            verifyBoth(true, cardDebit, paid)
            verifyBoth(true, cardDebit, paid.copy(account="中国建设银行(1234)"))
            verifyBoth(false, cardDebit, paid.copy(account="建行信用卡(1234)"))
            verifyBoth(false, cardDebit, paid.copy(account="建设银行借记卡(1324)"))
            verifyBoth(false, cardDebit, paid.copy(account="农行储蓄卡(1234)"))
            verifyBoth(false, cardDebit, paid.copy(occurredAt=at+120001))
        }
        verifyBoth(false, bank, wechat.copy(account="建行贷记卡(1234)"))
        verifyBoth(false, bank, wechat.copy(account="建设银行信用卡(1234)", occurredAt=at, timeEvidence=time))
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
