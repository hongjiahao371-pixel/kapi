package kapi.core.auto
import org.junit.Test
import org.junit.Assert.*
import kapi.core.llm.LocalTextParser

class WalletCompletionLayoutTest {
    private val wx=WechatPaymentResult.PACKAGE;private val ali=AlipayPaymentResult.PACKAGE
    @Test fun missingYuanGlyphRequiresCompleteWechatOcrAndExplicitUnit() {
        val raw="微信支付\n支付成功\n|悅味餐厅\n付教金额\n26.43元\n返回小程序"
        val clean=kapi.core.llm.ReceiptOcrScript.normalize(raw)
        assertEquals("支付成功\n悦味餐厅\n￥26.43\n完成",WalletPaymentCompletion.read(wx,clean,true)?.canonicalText)
        assertNull(WalletPaymentCompletion.read(wx,raw))
        for(bad in listOf(clean.replace("元",""),clean.replace("元","美元"),clean.replace("支付成功","等待支付"),
            clean.replace("付教金额","商品价格"),clean+"\n￥26.43",clean.substringBefore("返回小程序")))
            assertNull(bad,WalletPaymentCompletion.read(wx,bad,true))
    }
    @Test fun splitCurrencyAndKnownLabelsRetainTheSameWechatReceiptIdentity() {
        val canonical="支付成功\n悦味餐厅\n￥26.43\n完成"
        val variants=listOf("微信支付\n支付成功\n悦味餐厅\n￥\n26.43\n完成", "支付成功\n悦味餐厅\n付款金额\n￥\n26.43元\n返回应用", "支付结果\n支付成功 ￥26.43\n悦味餐厅\n完成并返回", "支付成功\n悦味餐厅\n实付金额：￥26.43\n返回小程序")
        for(raw in variants){val text=WalletPaymentCompletion.read(wx,raw)!!.canonicalText;assertEquals(canonical,text);assertEquals(PaymentPageIdentity.key(canonical,0),PaymentPageIdentity.key(text,1000));assertEquals(2643L,LocalTextParser.parse(text,123)!!.best!!.amountMinor)}
        val transfer="付款结果\n支付成功\n待测试朋友确认收款\n¥\n26.43\n元\n完成并返回"
        assertEquals(WalletPaymentCompletion.Kind.TRANSFER,WalletPaymentCompletion.read(wx,transfer)!!.kind)
    }
    @Test fun alipayOneCompletionControlStillRequiresPayeeMethodStatusAndSingleAmount() {
        for(exit in listOf("完成","返回商家","返回商户","返回应用")) {
            val raw="支付结果\n支付成功\n￥\n26.43\n收款方\n悦味餐厅\n付款方式\n中国银行储蓄卡(0000)\n$exit"
            val receipt=WalletPaymentCompletion.read(ali,raw)!!;assertEquals(2643L,LocalTextParser.parse(receipt.canonicalText)!!.best!!.amountMinor)
            for(bad in listOf(raw.replace("支付成功","确认付款"),raw.replace("支付成功","支付中"),raw.replace("收款方\n悦味餐厅", ""),raw.replace("付款方式\n中国银行储蓄卡(0000)",""),raw.replace(exit,""),raw+"\n￥88.00",raw+"\n选择聊天"))assertNull(bad,WalletPaymentCompletion.read(ali,bad))
        }
    }
    @Test fun currencyGlyphRepairNeedsBothPaymentAmountLabelAndExplicitYuanUnit() {
        val raw="|微信支付\n支付成功\n悦味餐厅\n付款金额\n大\n26.43元\n返回小程序"
        assertNull(WalletPaymentCompletion.read(wx,raw))
        val huawei=raw.replace("微信支付","徵信支付").replace("付款金额","付款金額").replace("\n大\n","\n天\n")
        assertNotNull(WalletPaymentCompletion.read(wx,huawei,true))
        assertNull(WalletPaymentCompletion.read(wx,huawei))
        assertNull(WalletPaymentCompletion.read(wx,huawei.replace("付款金額","商品价格"),true))
        assertEquals(2643L,LocalTextParser.parse(WalletPaymentCompletion.read(wx,raw,true)!!.canonicalText)!!.best!!.amountMinor)
        assertNotNull(WalletPaymentCompletion.read(wx,raw.replace("返回小程序","完成井返回"),true))
        assertNull(WalletPaymentCompletion.read(wx,raw.replace("返回小程序","完成井返回")))
        for(bad in listOf(raw.replace("付款金额","商品价格"),raw.replace("26.43元","26.43"),raw.replace("支付成功","确认付款"),raw+"\n￥88.00"))assertNull(bad,WalletPaymentCompletion.read(wx,bad,true))
    }
    @Test fun ocrOnlyLostCurrencyUsesTheWholeNormalizedResultAndNeverDropsUnknownContent() {
        val transfer="付款结果\n支付成功\n待测试朋友确认收款\n26.43\n完成并返回"
        val receipt=WalletPaymentCompletion.read(wx,transfer,true)!!
        assertEquals(WalletPaymentCompletion.Kind.TRANSFER,receipt.kind)
        assertEquals(2643L,LocalTextParser.parse(receipt.canonicalText)!!.best!!.amountMinor)
        assertNull(WalletPaymentCompletion.read(wx,transfer))
        for(extra in listOf("聊天记录","商品详情","26.44","￥88.00","收款方 另一个人","订单待付款"))
            assertNull(extra,WalletPaymentCompletion.read(wx,transfer+"\n"+extra,true))
        for(bad in listOf(transfer.replace("支付成功","确认付款"),transfer.replace("待测试朋友确认收款","待你确认收款"),
            transfer.replace("完成并返回",""),transfer.replace("26.43","2643"),transfer.replace("26.43","26.4")))
            assertNull(bad,WalletPaymentCompletion.read(wx,bad,true))
    }
    @Test fun alipayOcrStandaloneLabelsUseTheSameKnownLabelRepairsAsJoinedRows() {
        val raw="支付结果\n支付成功\n26.43\n|收款方\n测试便使利店\n付款歆方式\n中国银行储蓋卡(0000)\n返回商家"
        val accepted=WalletOcrPolicy.accepted(ali,raw)
        assertNotNull(accepted)
        assertEquals(2643L,LocalTextParser.parse(accepted)!!.best!!.amountMinor)
        assertEquals("测试便使利店",LocalTextParser.parse(accepted)!!.best!!.merchant)
        assertNull(WalletOcrPolicy.accepted(ali,raw.replace("付款歆方式","陌生字段")))
        assertNull(WalletOcrPolicy.accepted(ali,raw+"\n88.00"))
    }
    @Test fun unknownContentSecondAmountsChatsAndPricesArePreservedAndRejected() {
        val raw="支付成功\n悦味餐厅\n实付金额：￥26.43\n返回小程序"
        for(extra in listOf("优惠20元","￥20.00","余额100元","按住说话","选择聊天","商品详情","领取88元红包","订单待付款"))assertNull(extra,WalletPaymentCompletion.read(wx,"$raw\n$extra"))
        assertNull(WalletPaymentCompletion.read(wx,"商品详情\n悦味餐厅\n实付金额：￥26.43\n返回小程序"))
        assertNull(WalletPaymentCompletion.read(ali,"支付成功\n￥26.43\n完成"))
        assertNull(WalletPaymentCompletion.read("com.example.shop",raw))
        for(activity in listOf("ChattingUI","ImageGalleryUI","SelectConversationUI"))assertNull(WalletOcrPolicy.acceptedForWindow(wx,activity,"",raw,true))
    }
}
