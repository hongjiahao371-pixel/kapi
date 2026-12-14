package kapi.core.auto

import kapi.core.llm.LocalTextParser
import org.junit.Assert.*
import org.junit.Test

class ReceiptAmountBreakdownTest {
    @Test fun familiarDiscountLabelsNeverHideAnotherDebitWithTheSameValue() {
        for(label in listOf("支付遇财神","优惠","立减金","品牌补贴")) {
            val raw=receipt(label)+"\n另一条\n-0.08"
            assertNull(raw,ReceiptAmountBreakdown.read(raw))
            assertTrue(raw,PaymentShape.inspect(raw.lines().map {PaymentShape.Node(it)}) is PaymentShape.Verdict.ManyTransactions)
        }
    }
    private fun receipt(campaign:String="支付遇财神")="账单详情\n全部账单\n嫂子饺子店\n支出140.92元\n交易成功\n管理极速付款\n极速付款\n订单金额\n141.00\n$campaign\n-0.08\n支付时间\n2026-10-28 13:47:36\n付款方式\n余额宝\n商品说明\n盘龙区嫂子饺子店（个体工商户）-支付宝\n支付奖励\n立即领取9积分\n收款方全称\n盘龙区嫂子饺子店（个体工商户）"
    @Test fun renamedCampaignNeedsIndependentExactReconciliationInBothOrders() {
        for(name in listOf("支付遇财神\ue601","商家让利","品牌专享补贴","随机立享金"))for(text in listOf(receipt(name),receipt(name).lines().reversed().joinToString("\n"))) {
            assertEquals(14092L,ReceiptAmountBreakdown.read(text)?.paidMinor)
            assertTrue(PaymentShape.inspect(text.lines().map {PaymentShape.Node(it)}) is PaymentShape.Verdict.OneTransaction)
            assertEquals(listOf(14092L),LocalTextParser.parse(text)?.amountsMinor)
            assertTrue(PaymentGate.screenVerdict(text,AlipayPaymentResult.PACKAGE) is PaymentGate.Verdict.LooksLikePayment)
        }
    }
    @Test fun screenshotRowsUseSameReconciledAmount() {
        val raw=receipt().replace("账单详情\n全部账单","账单详情 全部账单").replace("支出140.92元","-140.92")
            .replace("订单金额\n141.00","订单金额 141.00").replace("支付遇财神\n-0.08","支付遇财神 -0.08")
            .replace("支付时间\n2026","支付时间 2026")
        assertNotNull(WalletOcrPolicy.accepted(AlipayPaymentResult.PACKAGE,raw))
        assertEquals(14092L,LocalTextParser.parse(WalletOcrPolicy.accepted(AlipayPaymentResult.PACKAGE,raw))?.best?.amountMinor)
    }
    @Test fun inconsistentOrIncompleteEvidenceNeverMakesADiscount() {
        val good=receipt()
        for(bad in listOf(good.replace("-0.08","-0.09"),good.replace("141.00","142.00"),good.replace("交易成功","等待付款"),good.replace("支付时间","创建日期"),good.replace("订单金额","相关金额"),good.replace("-0.08","+0.08"),"聊天记录\n"+good,good+"\n另一笔\n支出20.00元\n交易成功",good+"\n-22.00",good+"\n另一条\n-0.08",good.replace("余额宝","USD 美元账户")))assertNull(bad,ReceiptAmountBreakdown.read(bad))
        assertTrue(PaymentShape.inspect(good.replace("-0.08","-0.09").lines().map {PaymentShape.Node(it)}) is PaymentShape.Verdict.ManyTransactions)
    }
}
