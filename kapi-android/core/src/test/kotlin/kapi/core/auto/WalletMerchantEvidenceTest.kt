package kapi.core.auto

import kapi.core.llm.Direction
import org.junit.Assert.*
import org.junit.Test

class WalletMerchantEvidenceTest {
    private val time=1797120000000
    private val ali=AlipayPaymentResult.PACKAGE
    private val wx=WechatPaymentResult.PACKAGE
    private fun read(pkg:String, vararg lines:String)=ReceiptEvidence.evaluate(pkg,lines.joinToString("\n"),time)
    private fun name(e:ReceiptEvidence.Assessment)=e.fact(ReceiptEvidence.Field.MERCHANT)

    @Test fun alipayPlainPayeeOverridesProductAndAmountIsIndependentOfCurrencyReview() {
        for(prefix in listOf("商品说明 ","商品说明：")) {
            val fields=listOf("账单详情","实付 ￥69.00","当前状态 交易成功",prefix+"生日蛋糕",
                "收款方 谷风烘焙","付款方式 余额宝","创建时间 2026-12-12 15:30:00")
            val unresolved=read(ali,*fields.toTypedArray())
            assertEquals(ReceiptEvidence.Verdict.REVIEW,unresolved.verdict)
            assertTrue(ReceiptEvidence.Field.CURRENCY in unresolved.reviewFields)
            assertEquals("谷风烘焙",name(unresolved).value)
            assertEquals(ReceiptEvidence.Confidence.VERIFIED,name(unresolved).confidence)
            val cny=read(ali,*(fields+"币种 CNY").toTypedArray())
            assertEquals(6900L,cny.parsed!!.best!!.amountMinor)
            assertEquals(Direction.EXPENSE,cny.parsed!!.direction)
            assertEquals("谷风烘焙",cny.parsed!!.merchant)
        }
    }

    @Test fun wechatBillTitleAndExplicitNativeValueWorkInDifferentPositions() {
        val title=read(wx,"账单详情","栖岸咖啡","-32.00","当前状态","支付成功","商品","燕麦拿铁",
            "支付时间","2026-12-12 15:30:00","付款方式","零钱","交易单号","4200002946202612120001234567")
        assertEquals("栖岸咖啡",name(title).value)
        assertEquals(ReceiptEvidence.Confidence.VERIFIED,name(title).confidence)
        val native=read(wx,"支付成功","白露面馆","¥12.55","完成")
        assertEquals("白露面馆",name(native).value)
        assertTrue(native.canPrompt)
    }

    @Test fun aliasesConflictingOrOnlyMetadataCannotBeVerified() {
        val tail=arrayOf("当前状态 支付成功","支付方式 零钱","支付时间 2026-12-12 15:30:00",
            "交易单号 4200002946202612120001234567")
        val conflicting=read(wx,"账单详情","-32.00","商户全称 听雨书房","商户名称 秋岛咖啡",*tail)
        assertEquals(ReceiptEvidence.Confidence.CONFLICT,name(conflicting).confidence)
        assertNull(conflicting.parsed!!.merchant)
        val noisy=read(wx,"账单详情","-32.00","商品说明：燕麦拿铁","支付服务商 财付通支付科技有限公司",*tail)
        assertNull(name(noisy).value)
        assertNotEquals(ReceiptEvidence.Confidence.VERIFIED,name(noisy).confidence)
        assertEquals(3200L,noisy.parsed!!.best!!.amountMinor)
    }

    @Test fun peerNicknameCannotBecomeVerifiedMerchantOrChangeAmountAndDirection() {
        val e=read(ali,"转账详情","转账收款","+72.00","收款成功","付款方","木小南","收款方式","余额","收款时间","2026-12-12 15:30:00")
        assertNull(name(e).value)
        assertEquals(7200L,e.parsed!!.best!!.amountMinor)
        assertEquals(Direction.INCOME,e.parsed!!.direction)
        assertEquals(ReceiptEvidence.Confidence.MISSING,name(e).confidence)
    }

    @Test fun unprovenWechatPromotionAndConflictingAmountStayRejected() {
        val promotion=read(wx,"账单详情","田边早餐","-26.00","原价 ¥34.00","优惠 ¥8.00","实付 ¥26.00",
            "支付成功","付款方式：零钱","支付时间：2026-12-12 15:30:00")
        assertFalse(promotion.canPrompt)
        val multiple=read(ali,"账单详情","槐湾茶铺","交易成功","¥35.00","¥53.00","商品说明",
            "冷泡茶","创建时间","2026-12-12 15:30:00","付款方式","余额宝")
        assertEquals(ReceiptEvidence.Reason.MULTIPLE_PAYMENTS,multiple.reason)
        assertFalse(multiple.canPrompt)
    }
}
