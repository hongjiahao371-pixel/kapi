package kapi.core.auto

import kapi.core.llm.Direction
import org.junit.Assert.*
import org.junit.Test

class AlipayEscrowTest {
    private val ap=AlipayPaymentResult.PACKAGE
    private val activity="com.alipay.mobile.nebulax.xriver.activity.XRiverActivity"
    private val body="""示例**店
-8.50
等待确认收货
支付时间
2026-10-01 12:34:52
付款方式
中国银行储蓄卡(1234) 查看扣款顺序
交易详情
示例商品
更多
账单管理
账单分类
购物"""
    private val native="$body\n账单详情"
    private val pixels="账单详情\n"+body.replace("支付时间\n","支付时间 ").replace("付款方式\n","付款方式 ")
        .replace(" 查看扣款顺序","\n查看扣款顺序")

    @Test fun debitAndFulfilmentAreIndependentFacts() {
        for (raw in listOf(native,pixels,pixels.replace("中国银行储蓄卡(1234)","余额宝"))) {
            val e=ReceiptEvidence.evaluate(ap,raw)
            assertTrue(e.toString(),e.canPrompt)
            assertEquals(Direction.EXPENSE,e.parsed?.direction)
            assertEquals("示例**店",e.parsed?.merchant)
            assertEquals("850",e.fact(ReceiptEvidence.Field.PAID_AMOUNT).value)
            assertEquals("PAYMENT",e.time?.source)
            assertEquals(ReceiptEvidence.Confidence.VERIFIED,e.fact(ReceiptEvidence.Field.ACCOUNT).confidence)
            assertEquals(WalletPageRules.Scene.MERCHANT,WalletPageRules.evaluate(ap,raw).scene)
            assertFalse(ReceiptEvidence.evaluate(WechatPaymentResult.PACKAGE,raw).canPrompt)
        }
        assertFalse(PaymentGate.isSettledStatusLine("等待确认收货"))
        assertNotNull(WalletOcrPolicy.acceptedForWindow(ap,activity,native,pixels))
        assertNotNull(WalletOcrPolicy.acceptedForWindow(ap,activity,"",pixels,true))
        assertNull(WalletOcrPolicy.acceptedForWindow(ap,"ImageGallery","",pixels,true))
    }

    @Test fun onlyReverseACompleteVisibleXriverBill() {
        val rows=body.replace("示例商品","示例商品\n共1件").lines()
        val tree="账单详情\n返回\n\uE642\n"+rows.asReversed().joinToString("\n")
        val geo="返回 \uE642 账单详情\n"+rows.joinToString("\n").replace("支付时间\n","支付时间 ")
            .replace("示例商品\n","示例商品 ")
        assertEquals("账单详情\n"+rows.joinToString("\n"), AlipayNativeRows.verified(tree,geo,0))
        for (bad in listOf(geo.replace("1234","3333"),geo.replace("等待确认收货","未支付"),
            geo.replace("8.50","8.51"),geo.replace("示例**店","另家**店"),geo.replace("支付时间","创建时间"),
            geo.replace("12:34:52","12:34:53"),geo+"\n-9.90",geo+"\n退款处理中")) {
            assertNull(AlipayNativeRows.verified(tree,bad,0))
        }
        assertNull(AlipayNativeRows.verified(tree+"\n隐藏账户",geo,0))
        assertNull(AlipayNativeRows.verified(tree.replace("1234","4321"),geo,0))
    }

    @Test fun shippingOrPaymentIntentAloneCannotBecomeAnExpense() {
        for (raw in listOf(native,pixels)) {
            for (bad in listOf(raw.replace("账单详情","订单详情"),raw.replace("交易详情","商品详情"),
                raw.replace("支付时间","创建时间"),raw.replace("12:34:52","25:10:10"),
                raw.replace("付款方式","推荐付款方式"),raw.replace("中国银行储蓄卡(1234)","未选择"),
                raw.replace("-8.50","8.50"),raw.replace("-8.50","+8.50"),
                raw.replace("等待确认收货","等待付款"), raw.replace("等待确认收货","备注 等待确认收货"),
                raw+"\n-12.50",raw+"\n先用后付",raw+"\n待扣款",raw+"\n退款处理中",raw+"\n已退款",
                raw+"\n支付时间 2026-10-01 12:35:55",raw+"\n支付方式 余额宝","账单列表\n$raw")) {
                assertFalse(bad,ReceiptEvidence.evaluate(ap,bad).canPrompt)
                assertNull(bad,WalletOcrPolicy.accepted(ap,bad))
            }
        }
    }
}
