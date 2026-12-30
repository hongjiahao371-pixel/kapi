package kapi.core.auto

import kapi.core.llm.LocalTextParser
import org.junit.Assert.*
import org.junit.Test

/** Scene contracts: completed debits must never swallow an incoming/refund/own-account event. */
class WalletCompletionSafetyTest {
    private val wx=WechatPaymentResult.PACKAGE
    private val ali=AlipayPaymentResult.PACKAGE
    private fun result(pkg:String,status:String="支付成功",name:String="测试便利店") = if(pkg==wx)
        "$status\n$name\n￥26.43\n完成" else
        "$status\n￥26.43\n收款方\n$name\n付款方式\n支付宝余额\n完成"

    @Test fun merchantScanTransferAndPacketSuccessHaveOneOutgoingMeaning() {
        for(pkg in listOf(wx,ali))for(status in listOf("支付成功","付款成功","交易成功","支付完成")) {
            val canonical=WalletPaymentCompletion.read(pkg,result(pkg,status))?.canonicalText
            assertNotNull("$pkg/$status",canonical)
            val parsed=LocalTextParser.parse(canonical,1000)!!.best!!
            assertEquals(2643L,parsed.amountMinor);assertEquals("EXPENSE",parsed.direction.name)
            assertEquals(WalletPageRules.Surface.COMPLETION,WalletPageRules.evaluate(pkg,canonical!!).surface)
        }
    }
    @Test fun competingFinancialStatesCannotBeDiscardedByCanonicalization() {
        for(pkg in listOf(wx,ali))for(extra in listOf("退款成功","已退款","退款中","收款成功","已收款","到账成功",
            "还款成功","充值成功","提现成功","等待付款","等待收款","待收款","支付已取消","交易关闭","扣款失败")) {
            val raw=result(pkg)+"\n"+extra
            assertNull("$pkg/$extra",WalletPaymentCompletion.read(pkg,raw,true))
            assertTrue("$pkg/$extra",PaymentGate.screenVerdict(raw,pkg) is PaymentGate.Verdict.NotPayment)
            assertNull("$pkg/$extra",WalletOcrPolicy.accepted(pkg,raw))
        }
    }
    @Test fun signedAndAdditionalMonetaryRowsCannotBecomeTheOldOutgoingAmount() {
        for(pkg in listOf(wx,ali))for(extra in listOf("+26.43","-26.43","实收金额：￥88.00","优惠券 ￥5.00","账户余额 88.00元")) {
            val raw=result(pkg)+"\n"+extra
            assertNull("$pkg/$extra",WalletPaymentCompletion.read(pkg,raw,true))
            assertNull("$pkg/$extra",WalletOcrPolicy.accepted(pkg,raw))
        }
    }
    @Test fun outgoingPacketsKeepTheirCategoryWithoutTurningPeerNamesOrOffersIntoPackets() {
        val packet=CategoryRules.Path("人情","红包")
        for ((pkg,name) in listOf(wx to "微信红包-发给火锅店", wx to "拼手气红包", ali to "支付宝红包",ali to "发普通红包")) {
            val raw=result(pkg,name=name)
            val canonical=requireNotNull(WalletPaymentCompletion.read(pkg,raw)).canonicalText
            for (text in listOf(raw,canonical)) {
                assertEquals(text,packet,CategoryRules.classify(null,text,false))
                assertEquals(text,listOf(packet),CategoryRules.candidates(null,text,false))
                assertNull(CategoryRules.classify(null,text,true))
            }
        }
        val transfer=result(ali,"转账成功","支付宝红包")
        assertEquals(WalletPaymentCompletion.Kind.TRANSFER,WalletPaymentCompletion.read(ali,transfer)?.kind)
        for (text in listOf(transfer, result(wx,name="待微信红包确认收款"), "账单列表\n微信红包",
                "支付成功\n领取红包优惠\n￥26.43\n完成", result(ali,"支付失败","支付宝红包"))) {
            assertNull(text,CategoryRules.classify(null,text,false))
            assertTrue(text,CategoryRules.candidates(null,text,false).isEmpty())
        }
        assertEquals(CategoryRules.Path("退款"),CategoryRules.classify(null,"退款成功\n微信红包\n退款方式 零钱",true))
    }
    @Test fun merchantNamesAndPromotionsAreNotProofOfARedPacket() {
        for ((merchant, text) in listOf(
            "领取红包优惠" to result(wx,name="领取红包优惠"),
            "支付宝红包" to result(ali,"支付失败","支付宝红包"),
            "微信红包" to result(wx,name="待微信红包确认收款"),
            "支付宝红包" to result(ali,"转账成功","支付宝红包"),
            "微信红包" to "账单列表\n微信红包",
            "红包优惠" to "账单详情\n红包说明：红包优惠",
            "领红包" to "领取红包"
        )) {
            for (income in listOf(false,true)) {
                assertNull(text,CategoryRules.classify(merchant,text,income))
                assertTrue(text,CategoryRules.candidates(merchant,text,income).isEmpty())
            }
        }
        assertEquals(CategoryRules.Path("日用","便利店"), CategoryRules.classify("红包便利店",result(wx,name="红包便利店"),false))
        assertEquals(CategoryRules.Path("红包"),CategoryRules.classify(null,"商品：生日红包",true))
        assertEquals(CategoryRules.Path("人情","红包"),CategoryRules.classify("支付宝红包",null,false))
    }
    @Test fun peerRecipientNamesAreNotMerchantCategoryEvidence() {
        for(name in listOf("火锅烧烤","加油无忧","中国移动","腾讯视频会员")) {
            for(raw in listOf("支付成功\n待${name}确认收款\n￥26.43\n完成",result(ali,"转账成功",name))) {
                assertNull(CategoryRules.classify(name,raw,false))
                assertTrue(CategoryRules.candidates(name,raw,false).isEmpty())
            }
        }
        assertEquals(CategoryRules.Path("餐饮","火锅"),CategoryRules.classify("火锅烧烤",result(wx,name="火锅烧烤"),false))
    }
    @Test fun fullFailurePendingAndOrdinaryScreensNeverMatchACompletion() {
        for(pkg in listOf(wx,ali))for(status in listOf("支付失败","付款失败","扣款失败","处理中","等待付款","确认付款","退款成功","还款成功","收款成功")) {
            val raw=result(pkg,status)
            assertNull("$pkg/$status",WalletPaymentCompletion.read(pkg,raw,true))
            assertNull("$pkg/$status",WalletOcrPolicy.accepted(pkg,raw))
        }
        for(pkg in listOf(wx,ali))for(extra in listOf("按住说话","选择聊天","账单列表","筛选","月支出","加入购物车")) {
            val raw=result(pkg)+"\n"+extra
            assertNull("$pkg/$extra",WalletOcrPolicy.accepted(pkg,raw))
        }
    }
}
