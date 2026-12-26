package kapi.core.auto

import org.junit.Assert.*
import org.junit.Test

class AlipayFulfilmentTest {
    private val wallet = AlipayPaymentResult.PACKAGE
    private val main = """账单详情
示例运营商
-28.60
交易成功
管理极速付款
订单金额
30.00
平台专享
-1.20
红包
-0.20
支付时间
2026-01-10 15:11:10
付款方式
余额宝
商品说明
为10000000001话费充值
充值号码
100 0000 0001
交易对象
示例运营商
支付奖励
立即领取积分
收单机构
示例机构
交易详情
示例运营商
充值成功
本地运营商30元话费
更多
账单管理"""
    private val reverse = "账单详情\n" + main.lines().drop(1).asReversed().joinToString("\n").replace("-28.60","支出28.6元")
    private val ocr = main.replace("示例运营商\n-","示例运营商>\n-").replace("交易成功","交易戌功")
        .replace("平台专享\n","|平台专享 ").replace("红包\n","红包 ").replace("订单金额\n","订单金额 ")
        .replace("支付时间\n","支付时间 ").replace("付款方式\n余额宝","付款方式 余额宝>")
        .replace("商品说明\n","商品说明 ").replace("交易对象\n","交易对象 ")
        .replace("充值号码\n","充值号码 ").replace("示例运营商\n充值成功","2示例运营商> |充值成功")
        .replace("本地运营商30元话费\n更多\n账单管理","")

    @Test fun fullPriceAndDiscountsAreNotIndependentDebits() {
        val key = checkNotNull(ReceiptAmountBreakdown.rechargeSection(main))
        for (raw in listOf(main,reverse,"商户全称：示例运营商\n$reverse",ocr,reverse.replace("-0.20","-0.20\n-0.20"))) {
            val route = WalletPageRules.evaluate(wallet,raw)
            val e = checkNotNull(route.evidence)
            assertEquals(WalletPageRules.Scene.MERCHANT,route.scene)
            assertEquals(ReceiptEvidence.Verdict.READY,e.verdict)
            assertEquals(listOf(2860L),e.parsed?.amountsMinor)
            assertEquals("示例运营商",e.parsed?.merchant)
            assertEquals("PAYMENT",e.time?.source)
            assertEquals(CategoryRules.Path("通讯","话费"),CategoryRules.classify(e.parsed?.merchant,e.text,false))
            assertEquals(key,ReceiptAmountBreakdown.rechargeSection(e.text))
        }
        val full = main.replace("-28.60","-30.00").replace("平台专享\n-1.20\n红包\n-0.20\n","")
        assertEquals(listOf(3000L),ReceiptEvidence.evaluate(wallet,full).parsed?.amountsMinor)
        assertFalse(ReceiptEvidence.evaluate(wallet,full+"\n交易已撤销").canPrompt)
    }

    @Test fun latePanelPreservesReceiptIdentityAcrossLoadingAndReentry() {
        val early = main.substringBefore("\n交易详情")
        val key = checkNotNull(ReceiptAmountBreakdown.rechargeSection(main))
        for (text in listOf(early, "账单详情\n" + early.lines().drop(1).asReversed().joinToString("\n"))) {
            assertEquals(key, ReceiptAmountBreakdown.rechargeSection(text))
            assertTrue(ReceiptEvidence.evaluate(wallet, text).canPrompt)
            assertNull(ReceiptAmountBreakdown.rechargeSection(text.replace("充值号码","其他号码")))
            for (invalid in listOf("交易已撤销", "充值失败", "充值状态：失败", "充值处理中", "退款成功")) {
                assertFalse(invalid, ReceiptEvidence.evaluate(wallet, text + "\n" + invalid).canPrompt)
            }
            assertFalse(ReceiptEvidence.evaluate(wallet, text + "\n-30.00").canPrompt)
        }
        assertNull(ReceiptAmountBreakdown.rechargeSection(early + "\n交易详情\n其他商户\n充值成功"))
    }

    @Test fun emptyOrderSectionAndLateNavigationDoNotSplitTheReceipt() {
        val first = main.substringBefore("\n交易详情") + "\n交易详情\n更多\n账单管理"
        val withoutBar = first.substringAfter("\n").lines().asReversed().joinToString("\n")
        val key = checkNotNull(ReceiptAmountBreakdown.rechargeSection(main))
        for (text in listOf(first, "商户全称:示例运营商\n$withoutBar", first.substringAfter("\n"))) {
            assertTrue(ReceiptEvidence.evaluate(wallet,text).canPrompt)
            assertEquals(key,ReceiptAmountBreakdown.rechargeSection(text))
            for (bad in listOf("交易已撤销", "充值失败", "另一商家", "-30.00", "充值中", "订单状态：已取消")) {
                val conflict = if (text.contains("更多\n交易详情"))
                    text.replace("更多\n交易详情", "更多\n$bad\n交易详情")
                else text.replace("交易详情\n更多","交易详情\n$bad\n更多")
                assertFalse(bad,ReceiptEvidence.evaluate(wallet,conflict).canPrompt)
            }
        }
    }

    @Test fun neverExplainASecondTransactionOrAnUnsettledOrder() {
        for (other in listOf("-0.20","收入30元","实付 12.00","交易金额 9.00","交易已撤销","订单状态：已取消",
            "充值状态：失败","充值未成功","扣款处理中","充值失败","退款成功","支付成功","交易详情","账单详情",
            "收款方全称 另一商家","支付时间 2026-01-10 15:12:10","交易单号 123456789001\n交易单号 123456789002")) {
            for (text in listOf(main,reverse,ocr)) assertFalse(other,ReceiptEvidence.evaluate(wallet,text+"\n"+other).canPrompt)
        }
        for (bad in listOf(main.replace("-0.20","-0.19"),main.replace("-28.60","-30.00"),
            main.replace("30元话费","40元话费"),main.replace("本地运营商","收到"),
            main.replace("交易成功","支付失败"),main.replace("交易对象\n示例运营商","交易对象\n别家商户"),
            main.replace("话费充值","余额充值"),main.replace("充值成功","充值处理中"),
            main.replace("充值成功","充值失败"),main.replace("支付时间","创建时间"),
            "账单列表\n筛选\n$main","聊天记录\n$main",ocr.replace("交易戌功","交易未成功"))) {
            assertFalse(ReceiptEvidence.evaluate(wallet,bad).canPrompt)
        }
        assertNull(WalletOcrPolicy.acceptedForWindow(wallet,"ImageGallery","",ocr,true))
        assertNull(WalletOcrPolicy.acceptedForWindow(wallet,"com.alipay.mobile.nebulax.xriver.activity.XRiverActivity","",ocr,true))
    }

    @Test fun sameWindowSeparatesRecipientsWithoutSplittingTheSameTopUp() {
        val session = ReceiptSession()
        val first = main.replace("100 0000 0001","10000000001")
        val another = first.replace("10000000001","10000000002")
        assertEquals(AutoBook.normalize(first),AutoBook.normalize(another))
        val id = checkNotNull(session.detail(wallet,1,first.substringBefore("\n交易详情"),0,false))
        assertTrue(session.claim(id))
        assertTrue(session.pending(id,"draft"))
        assertEquals(id,session.detail(wallet,1,first,0,false))
        assertEquals(id,session.detail(wallet,1,ocr,0,true))
        val next = checkNotNull(session.detail(wallet,1,another,0,false))
        assertNotEquals(id,next)
        assertTrue(session.claim(next))
    }

    @Test fun samePriceSameSecondDoesNotProveSameCustomer() {
        val other = main.replace("0001","0002")
        val a = ReceiptEvidence.evaluate(wallet,main)
        val b = ReceiptEvidence.evaluate(wallet,other)
        assertTrue(a.canPrompt && b.canPrompt)
        assertNotEquals(ReceiptAmountBreakdown.rechargeSection(main),ReceiptAmountBreakdown.rechargeSection(other))
        assertEquals(ReceiptEvidence.Reason.IDENTITY_CONFLICT,ReceiptEvidence.conflict(a,b))
        assertNull(ReceiptAmountBreakdown.rechargeSection(main.replace("100 0000 0001","100 **** 0001")))
        assertNull(ReceiptAmountBreakdown.rechargeSection(main.replace("100 0000 0001","100 0000 0002")))
    }
}
