package kapi.core.auto

import kapi.core.llm.LocalTextParser
import org.junit.Assert.*
import org.junit.Test

class WalletCompletionMatrixTest {
    private val wx=WechatPaymentResult.PACKAGE
    private val ali=AlipayPaymentResult.PACKAGE
    private val web="com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI"
    private fun wx(merchant:String)="支付成功\n$merchant\n￥26.43\n完成"
    private fun ali(payee:String,status:String="支付成功")="回首页\n$status\n￥26.43\n收款方\n$payee\n付款方式\n中国银行储蓄卡(0000)\n完成"

    @Test fun allCompletionKindsShareTheRecoveryPathAndKeepAmountDirectionAndCounterparty() {
        val cases=listOf(
            Triple(wx,wx("悦味餐厅"),WalletPaymentCompletion.Kind.MERCHANT_OR_SCAN),
            Triple(wx,wx("测试朋友"),WalletPaymentCompletion.Kind.MERCHANT_OR_SCAN),
            Triple(wx,wx("待测试朋友确认收款"),WalletPaymentCompletion.Kind.TRANSFER),
            Triple(wx,wx("微信红包-发给测试朋友"),WalletPaymentCompletion.Kind.REDPACKET),
            Triple(ali,ali("测试便利店"),WalletPaymentCompletion.Kind.MERCHANT_OR_SCAN),
            Triple(ali,ali("测试朋友","转账成功"),WalletPaymentCompletion.Kind.TRANSFER),
            Triple(ali,ali("支付宝红包"),WalletPaymentCompletion.Kind.REDPACKET))
        for((pkg,raw,kind) in cases) {
            val typed=WalletPaymentCompletion.read(pkg,raw)
            assertNotNull("$pkg: $raw",typed)
            typed!!
            assertEquals(kind,typed.kind)
            val profile=WalletOcrPolicy.recoveredActivity(pkg,"",true)
            assertTrue(WalletOcrPolicy.candidate(pkg,profile,""))
            val accepted=WalletOcrPolicy.acceptedForWindow(pkg,profile,"",raw)!!
            val best=LocalTextParser.parse(accepted,1000)!!.best!!
            assertEquals(2643L,best.amountMinor);assertEquals("EXPENSE",best.direction.name)
            assertEquals(1000L,best.occurredAt)
            assertTrue(PaymentGate.screenVerdict(raw,pkg) is PaymentGate.Verdict.LooksLikePayment)
            assertNotNull(best.merchant)
        }
    }
    @Test fun observedSuccessVerbVariantsAndOcrCurrencyLossUseTheSameTemplate() {
        for(status in listOf("支付成功","付款成功","交易成功","支付完成")) {
            val raw=wx("测试门店").replace("支付成功",status)
            assertEquals(wx("测试门店"),WalletPaymentCompletion.read(wx,raw)!!.canonicalText)
            val noCurrency=raw.replace("￥","")
            assertNull(WalletPaymentCompletion.read(wx,noCurrency))
            assertEquals(wx("测试门店"),WalletPaymentCompletion.read(wx,noCurrency,true)!!.canonicalText)
            assertNotNull(WalletOcrPolicy.accepted(wx,noCurrency))
        }
        for(status in listOf("支付成功","付款成功","交易成功","转账成功"))
            assertNotNull(WalletPaymentCompletion.read(ali,ali("测试门店",status)))
        for((pkg,raw) in listOf(wx to wx("测试门店"),ali to ali("测试门店"))) {
            for(symbol in listOf("Y ","y ","Ｙ")) {
                val damaged=raw.replace("￥",symbol)
                assertNull(WalletPaymentCompletion.read(pkg,damaged))
                assertNotNull(WalletPaymentCompletion.read(pkg,damaged,true))
                assertNotNull(WalletOcrPolicy.accepted(pkg,damaged))
                assertNull(WalletPaymentCompletion.read(pkg,damaged+"\nY 88.00",true))
            }
        }
    }
    @Test fun actualReversedNativeAndOcrOfferTypoShareOneReceipt() {
        val canonical="支付成功\nAnn\n￥0.10\n完成"
        val native="完成\n完成\n摇一摇，有优惠\n￥0.10\nAnn\n支付成功\n支付成功。"
        val ocr="支付成功\nAnn\n0.10\n摇一摇,有优憲\n完成"
        assertEquals(canonical,WechatMerchantPaymentResult.canonicalText(native))
        assertEquals(canonical,WalletPaymentCompletion.read(wx,native)!!.canonicalText)
        assertTrue(PaymentGate.screenVerdict(native,wx) is PaymentGate.Verdict.LooksLikePayment)
        assertNull(WalletPaymentCompletion.read(wx,ocr))
        assertEquals(canonical,WalletPaymentCompletion.read(wx,ocr,true)!!.canonicalText)
        assertNotNull(WalletOcrPolicy.accepted(wx,ocr))
        for(icon in listOf("。", "〇", "○", "◯", "O ", "0 ")) {
            assertEquals(canonical,WalletPaymentCompletion.read(wx,icon+ocr,true)!!.canonicalText)
            assertNotNull(WalletOcrPolicy.accepted(wx,icon+ocr))
            assertNull(WalletPaymentCompletion.read(wx,icon+ocr))
        }
        for(status in listOf("支付成功。","支付成功.","付款成功。","交易成功。","支付完成。")) {
            assertEquals(canonical,WechatMerchantPaymentResult.canonicalText(canonical.replace("支付成功",status)))
            assertNotNull(WechatPaymentResult.read(wx("待测试朋友确认收款").replace("支付成功",status)))
        }
        for(extra in listOf("￥88.00","88.00","摇一摇,有优惠88元","摇一摇,有优￥","摇一摇,有好礼","聊天记录")) {
            assertNull(extra,WalletPaymentCompletion.read(wx,"$ocr\n$extra",true))
        }
        assertNull(WalletPaymentCompletion.read(wx,ocr.replace("摇一摇,有优憲","摇一摇,有好礼"),true))
        for(activity in listOf("ChattingUI","ImageGalleryUI","ImagePreviewUI"))
            assertNull(WalletOcrPolicy.acceptedForWindow(wx,activity,"",ocr,true))
        assertNull(WalletPaymentCompletion.read(ali,ocr,true))
    }
    @Test fun sharedWebContainersNeedNativeRootProofForShortResults() {
        val w=wx("测试便利店")
        assertNull(WalletOcrPolicy.acceptedForWindow(wx,web,"",w))
        assertNotNull(WalletOcrPolicy.acceptedForWindow(wx,web,"",w,opaqueNativeRoot=true))
        val a=ali("测试门店")
        for(activity in listOf("com.alipay.mobile.nebulax.xriver.activity.XRiverActivity","com.alipay.mobile.nebulacore.ui.H5Activity")) {
            assertTrue(WalletOcrPolicy.candidate(ali,activity,""))
            assertNull(WalletOcrPolicy.acceptedForWindow(ali,activity,"",a))
            assertNotNull(WalletOcrPolicy.acceptedForWindow(ali,activity,"",a,opaqueNativeRoot=true))
        }
    }
    @Test fun chatsPhotosPickersAndWrongPlatformCannotBorrowACompletionTemplate() {
        for((pkg,raw) in listOf(wx to wx("测试门店"),ali to ali("测试门店"))) {
            for(activity in listOf("ImageGalleryUI","ImagePreviewUI","ChattingUI","PhotoSelectActivity","SelectConversationUI")) {
                assertFalse(WalletOcrPolicy.candidate(pkg,activity,""))
                assertNull(WalletOcrPolicy.acceptedForWindow(pkg,activity,"",raw,true))
            }
            assertNull(WalletPaymentCompletion.read("com.example.shop",raw))
            for(noise in listOf("按住说话","选择聊天","账单列表"))
                assertNull(WalletOcrPolicy.accepted(pkg,"$raw\n$noise"))
        }
        assertNull(WalletPaymentCompletion.read(ali,wx("测试门店")))
        assertNull(WalletPaymentCompletion.read(wx,ali("测试门店")))
    }
    @Test fun incompleteResultsUncollectedIncomeFailedPaymentsAndMultipleAmountsStayRejected() {
        val w=wx("测试门店");val a=ali("测试门店")
        val negatives=listOf(w.replace("支付成功","确认付款"),w.replace("支付成功","支付失败"),
            w.replace("完成",""),w.replace("测试门店\n",""),w.replace("￥26.43","￥26.43\n￥88.00"),
            wx("待你确认收款"),"支付成功\n￥26.43",
            a.replace("支付成功","处理中"),a.replace("完成",""),a.replace("中国银行储蓄卡(0000)",""),
            a.replace("￥26.43","￥26.43\n￥88.00"),"这笔以前支付成功26.43元")
        for(raw in negatives)for(pkg in listOf(wx,ali)) {
            assertNull(raw,WalletPaymentCompletion.read(pkg,raw,true))
            assertNull(raw,WalletOcrPolicy.acceptedForWindow(pkg,WalletOcrPolicy.recoveredActivity(pkg,"",true),"",raw))
        }
    }
}
