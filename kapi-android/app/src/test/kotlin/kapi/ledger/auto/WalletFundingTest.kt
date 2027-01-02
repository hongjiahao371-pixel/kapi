package kapi.ledger.auto

import kapi.core.auto.AlipayPaymentResult
import kapi.core.auto.WechatPaymentResult
import kapi.ledger.data.AccountEntity
import org.junit.Assert.*
import org.junit.Test

class WalletFundingTest {
    private val wx = WechatPaymentResult.PACKAGE
    private val ali = AlipayPaymentResult.PACKAGE
    private val debit = AccountEntity("d","L1","工行储蓄卡 1234","DEBIT")
    private val defaults = listOf(debit, debit.copy(id="c",name="中国工商银行 1234",kind="CREDIT"),
        debit.copy(id="A4",name="微信"), debit.copy(id="A3",name="支付宝"),debit.copy(id="A10",kind="CREDIT",name="花呗"))
    private fun resolve(text:String,pkg:String?=wx,direction:String="EXPENSE",a:List<AccountEntity> = defaults,ledger:String="L1") =
        WalletFunding.match(a,ledger,WalletFunding.method(text,pkg,direction),pkg)

    @Test fun aliasesAndFullwidthDigitsRetainCardKindInAllSources() {
        for(p in listOf(wx,ali,"com.alipay.mobile.androidclient",null)) {
            for(label in listOf("付款账户","支付方式","支付账户","扣款方式","扣款账户","付款方式")) {
                assertEquals("d",resolve("$label：中国工商银行借记卡（１２３４）",p))
                assertEquals("c",resolve("$label 工行信用卡 尾号1234",p))
                assertEquals("d",resolve("支付时间\n2026-12-31 12:34:56\n$label\n工商银行储蓄卡****1234",p))
                assertEquals("d",resolve("2026-12-31 12:34:56\n支付时间\n工商银行借记卡(1234)\n$label",p))
            }
        }
    }
    @Test fun missingConflictingAndPartialEvidenceDoesNotDefaultToChannel() {
        for (p in listOf(wx,ali,null)) {
            for(raw in listOf("商户全称 工行信用卡(1234)","支付方式 微信支付","付款方式 支付宝","支付方式 银行卡",
                "付款方式 工行(1234)","支付方式 工行储蓄卡","付款方式 工行储蓄卡(12B4)","付款方式 工行储蓄卡(12345)",
                "支付方式 工行储蓄卡(1234) + 余额","支付方式 工行储蓄卡(1234)\n+余额宝","支付方式 工行储蓄卡(1234)\n组合支付","付款方式 工行储蓄卡(1234)\n支付方式 工行信用卡(1234)",
                "工行储蓄卡(1234)\n支付方式\n工行信用卡(1234)","收款方 工行储蓄卡(1234)\n支付方式\n完成")) {
                assertNull(raw,resolve(raw,p))
            }
            assertNull(resolve("付款方式 工行储蓄卡(1234)",p,a=defaults+debit.copy(id="dup")))
        }
    }
    @Test fun walletBalancesAndIncomingPaymentsAreDistinct() {
        for(m in listOf("零钱","微信零钱","零钱通")) {
            assertEquals("A4",resolve("支付方式 $m"))
            assertNull(resolve("支付方式 $m",ali))
        }
        for(m in listOf("余额宝","账户余额","支付宝余额","余额宝> 查看扣款顺序 ›")) {
            assertEquals("A3",resolve("付款方式 $m",ali))
            assertNull(resolve("付款方式 $m",wx))
        }
        assertEquals("A10",resolve("付款方式 花呗分期",ali))
        assertNull(resolve("付款方式 工行储蓄卡(1234)",ali,"INCOME"))
        assertEquals("A3",resolve("付款方式 工行储蓄卡(1234)\n退款方式 余额宝",ali,"INCOME"))
    }
    @Test fun onlyOneGenericDebitCanStandInForAnExplicitDebit() {
        val generic=debit.copy(id="A2",name="银行卡")
        val base=defaults.filter {it!=debit}+generic
        for (p in listOf(wx,ali,null)) {
            for(method in listOf("中国建设银行储蓄卡(1234)","工行借记卡尾号1234","借记卡","招行储蓄卡")) {
                assertEquals("A2",resolve("付款方式 $method",p,a=base))
                assertNull(resolve("付款方式 $method",p,a=base+debit.copy(name="中行 4567")))
            }
            assertEquals("d",resolve("付款方式 工商银行借记卡(1234)",p,a=base+debit))
            assertEquals("c",resolve("付款方式 工商银行信用卡(1234)",p,a=base))
            for(method in listOf("银行卡","其他信用卡","招行信用卡(1234)","工行借记卡(12B4)","工行借记卡(1234)+余额","工尚银行储蓄卡(1234)"))
                assertNull(method,resolve("付款方式 $method",p,a=base))
            assertNull(resolve("支付方式 工行储蓄卡(1234)",p,a=base+generic.copy(id="other")))
            assertNull(resolve("支付方式 工行储蓄卡(1234)",p,a=base,ledger="family:test:L1"))
        }
    }

    @Test fun privateCardsAreNeverSelectedForFamily() {
        val book="family:test:L1"
        val accounts=defaults+debit.copy(id="family:test:A4",ledgerId=book,name="微信")
        assertNull(resolve("支付方式 工行储蓄卡(1234)",a=accounts,ledger=book))
        assertEquals("family:test:A4",resolve("支付方式 零钱通",a=accounts,ledger=book))
        assertNull(resolve("支付方式 零钱通",a=defaults.map{if(it.id=="A4")it.copy(hidden=true) else it}+debit.copy(id="other",name="微信")))
    }

    @Test fun splitLegsAndAmbiguousAdjacentMethodsRequireReview() {
        for (text in listOf("支付方式 零钱通\n招商银行储蓄卡","零钱\n付款方式\n中国银行储蓄卡",
            "支付时间\n2026-12-31 12:34:56\n付款方式\n零钱通\n工行信用卡(1234) ¥1.00",
            "2026-12-31 12:34:56\n支付时间\n工行借记卡\n零钱通\n支付方式")) {
            assertNull(text,resolve(text))
        }
        assertNull(resolve("付款方式 余额宝\n花呗 ¥12.50",ali))
        assertEquals("A3",resolve("付款方式 余额宝\n商品 花呗 ¥12.50",ali))
        assertEquals("A4",resolve("支付方式 零钱通\n商户名称 招商银行储蓄卡",wx))
    }

    @Test fun renamedPlatformRowsCannotBeReusedAsCardsOrOtherWallets() {
        fun renamed(name:String)=defaults.map { if(it.id=="A4") it.copy(name=name) else it }
        for(name in listOf("工行储蓄卡 1234","银行卡","支付宝","我的支付宝")) {
            assertNull(resolve("支付方式 零钱通",a=renamed(name)))
        }
        assertEquals("A4",resolve("支付方式 零钱通",a=renamed("我的微信")))
        assertEquals("d",resolve("支付方式 工行储蓄卡(1234)",a=renamed("工行储蓄卡 1234")))
        assertNull(resolve("支付方式 工行储蓄卡(1234)",a=renamed("工行储蓄卡 1234")-debit))
    }
}
