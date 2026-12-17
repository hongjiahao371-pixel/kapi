package kapi.core.auto
import org.junit.Assert.*
import org.junit.Test

class AlipayRefundReceiptTest {
    private val pkg=AlipayPaymentResult.PACKAGE
    private val sample="商**店\n67.19\n退款成功\n关联记录\n查看原账单\n优惠\n已退回\n创建时间\n2026-10-06 16:25:34\n退款方式\n测试银行信用卡(1234)\n退款进度\n提交银行处理\n10-06 16:25\n银行处理中\n10-06 16:26\n银行处理成功\n10-06 16:27\n银行已受理，预计稍后入账\n账单管理\n账单分类\n退款\n账单详情"
    @Test fun terminalRefundIsReviewOnly(){
        for(raw in listOf(sample,sample.lines().reversed().joinToString("\n"),"(退)\n"+sample.replace("退款成功","退散戌功").replace("时间\n","时间 ").replace("方式\n","方式 "))){
            val canon=requireNotNull(AlipayRefundReceipt.canonical(pkg,raw))
            val a=ReceiptEvidence.evaluate(pkg,raw)
            assertTrue("$canon $a",a.requiresReview)
            assertTrue(ReceiptEvidence.Field.STATUS in a.reviewFields)
            assertEquals("INCOME",a.parsed?.direction?.name)
            assertEquals(6719L,a.parsed?.best?.amountMinor)
            assertEquals("CREATION",a.time?.source)
            assertNotNull(WalletOcrPolicy.accepted(pkg,raw))
        }
    }
    @Test fun alipayDetailWithOrderNumberCollapsedStillNeedsAnOwnedWindow(){
        val web="com.alipay.mobile.nebulax.xriver.activity.XRiverActivity"
        val text="く账单详情\n样本超市\n-18.50\n交易成功\n订单金额 20.00\n支付优惠 -1.50\n支付时间 2026-11-12 13:44:39\n付款方式 测试银行信用卡(1234)\n收款方全称 样本超市\n账单分类 日用百货"
        fun read(raw:String)=WalletOcrPolicy.acceptedForWindow(pkg,web,"",raw,true)
        assertNotNull(read(text))
        assertNull(read(text.replace("交易成功","交易关闭")))
        assertNull(read(text.replace("账单分类","广告分类")))
        assertNull(read(text+"\n-23.00\n交易成功"))
        assertNull(read("聊天记录\n"+text))
        assertNull(WalletOcrPolicy.acceptedForWindow(pkg,web,"",text,false))
        assertNull(WalletOcrPolicy.acceptedForWindow(pkg,"ImageGalleryUI","",text,true))
    }

    @Test fun rejectUnsettledOriginalAndMultiple(){
        for(raw in listOf(sample+ "\n银行处理中",sample+"\n27.98",sample+sample,"聊天记录\n"+sample,
            sample.replace("银行处理成功","银行处理中"),sample.replace("退款成功","申请退款"),
            sample.replace("67.19","-67.19"),sample.replace("退款成功","部分退款成功"),
            sample.replace("2026-10-06","2026-02-31"),sample.replace("退款方式","支付方式")))
            assertNull(AlipayRefundReceipt.canonical(pkg,raw))
        assertNull(AlipayRefundReceipt.canonical(WechatPaymentResult.PACKAGE,sample))
    }
}
