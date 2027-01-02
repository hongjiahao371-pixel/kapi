package kapi.ledger.auto

import kapi.core.auto.WechatPaymentResult
import kapi.core.auto.AlipayPaymentResult
import kapi.ledger.data.AccountEntity
import kapi.ledger.data.AutoDraftEntity
import kapi.ledger.data.LedgerDedupe
import org.junit.Assert.*
import org.junit.Test

class BankCrossSourceTest {
    private val card = AccountEntity("bank1", "L1", "建行储蓄卡(1234)", "DEBIT")
    private fun account(vararg options: AccountEntity) = BankCrossSource.matchingAccount(options.toList(), "L1", "建设银行", "1234", "DEBIT")

    @Test fun exactBankTailKindAndVisibilityRequired() {
        assertEquals("bank1", account(card))
        assertNull(account(card, card.copy(id="bank2")))
        assertNull(account(card.copy(name="建行(12345)")))
        assertNull(account(card.copy(name="建行(1234) / 工行(1234)")))
        assertNull(account(card.copy(name="招商银行(1234)")))
        assertNull(account(card.copy(kind="CREDIT")))
        assertNull(account(card.copy(name="建设银行信用卡(1234)")))
        assertNull(account(card.copy(name="建行储蓄卡/信用卡(1234)")))
        assertEquals("bank1", account(card.copy(name="中国建设银行借记卡 1234")))
        assertEquals("bank1", BankCrossSource.matchingAccount(listOf(card),"L1","建行","1234","DEBIT"))
        for(id in listOf("A3","A4","A7","A9")) assertNull(account(card.copy(id=id)))
        val family=card.copy(id="family:test:A4",ledgerId="family:test:L1")
        assertNull(BankCrossSource.matchingAccount(listOf(family),family.ledgerId,"建行","1234","DEBIT"))
        assertNull(account(card.copy(hidden=true)))
        assertNull(account(card.copy(currency="USD")))
        assertNull(account(card.copy(deleted=true)))
        assertNull(account(card.copy(ledgerScopeJson="""["L2"]""")))
        assertNull(account(card.copy(ledgerId="family:f:L1")))
        assertNull(BankCrossSource.matchingAccount(listOf(card),"L1","建设银行",null,"DEBIT"))
        assertNull(BankCrossSource.matchingAccount(listOf(card),"L1","建设银行","1234",null))
    }

    private val bank = AutoDraftEntity("b","L1",1550,"EXPENSE",1781322315000L,"春晖咖啡",
        source="A11Y",fingerprint="fp-b",createdAt=1781322320000L,originPackage="com.icbc",
        rawText="交易详情\n银行应用 com.icbc\n交易金额 -15.50元\n交易时间 2026-06-13 10:25:15\n摘要 微信支付\n银行流水号 202600000001")
    private val wallet = bank.copy(id="w",fingerprint="fp-w",originPackage=WechatPaymentResult.PACKAGE,
        rawText="账单详情\n支付时间 2026-06-13 10:25:15\n付款方式 工商银行储蓄卡(1234)")

    @Test fun sameAccountStillComparesBothViewsAndCardContradictionsBlockMerchantOnlyMatch() {
        for ((app,channel) in listOf(WechatPaymentResult.PACKAGE to "微信支付", AlipayPaymentResult.PACKAGE to "支付宝")) {
            val debit = bank.copy(accountId="card", rawText=bank.rawText!!.replace("微信支付",channel)+"\n交易账户 工商银行储蓄卡(1234)")
            for (field in listOf("付款方式", "支付方式", "付款账户", "支付账户", "扣款账户")) {
                fun bill(label: String) = wallet.copy(accountId="card", originPackage=app,
                    rawText="账单详情\n支付时间 2026-06-13 10:25:15\n$field $label\n收款账户 交行(9999)")
                val good = bill("工行借记卡(1234)")
                assertTrue(BankCrossSource.similarDrafts(debit, good))
                assertTrue(BankCrossSource.similarDrafts(good, debit))
                assertFalse(BankCrossSource.similarDrafts(debit, bill("工行借记卡(5678)")))
                assertFalse(BankCrossSource.similarDrafts(debit, bill("工行信用卡(1234)")))
                assertFalse(BankCrossSource.similarDrafts(debit, bill("建行借记卡(1234)")))
            }
        }
    }

    @Test fun compareDraftsOnlyWithinSameLedgerAndPreserveSerialNamespace() {
        assertTrue(BankCrossSource.similarDrafts(bank, wallet))
        assertTrue(BankCrossSource.similarDrafts(wallet, bank))
        assertFalse(BankCrossSource.similarDrafts(bank, wallet.copy(ledgerId="L2")))
        assertFalse(BankCrossSource.similarDrafts(bank, wallet.copy(direction="INCOME")))
        assertFalse(BankCrossSource.similarDrafts(bank, bank.copy(id="c",rawText=bank.rawText!!.replace("202600000001","202600000002"))))
        val key = "BANK_TXN:工商银行:202600000001"
        assertEquals(key, BankCrossSource.identity(bank))
        assertEquals(key, LedgerDedupe.identity(key, "微信支付交易单号 42000000000000000000001234"))
        assertFalse(LedgerDedupe.compatibleIdentity(key,"BANK_TXN:工商银行:202600000002"))
    }
}
