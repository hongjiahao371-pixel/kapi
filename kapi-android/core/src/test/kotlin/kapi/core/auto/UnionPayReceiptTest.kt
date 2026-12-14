package kapi.core.auto

import kapi.core.llm.LocalTextParser
import kapi.core.llm.Direction
import org.junit.Assert.*
import org.junit.Test

class UnionPayReceiptTest {
    private val raw="银联交易详情\n财付通(银联云闪付)\n−¥24.87\n优惠信息\n银联优惠-¥0.13\n收款方\nTamKoKo泰柯茶园\n卡号\n招商银行银联储蓄卡[0726]\n交易时间\n2026-10-28 14:57:06\n订单金额\n¥25.00\n交易类别\n消费\n分类\n其他门类-其他\n受理网络\n银联\n点击展开更多\n在此商户的交易\n余额查询"
    @Test fun fullStructureChoosesActualPayeeAndPaidAmountAcrossNativeAndOcrLayouts() {
        val pairs=listOf("优惠信息","收款方","卡号","交易时间","订单金额","交易类别","分类","受理网络")
        for(inline in listOf(false,true))for(reverse in listOf(false,true))for(duplicate in listOf(false,true)) {
            var text=raw
            if(inline)for(label in pairs)text=text.replace("$label\n","$label：")
            var rows=text.lines();if(reverse)rows=rows.reversed();if(duplicate)rows=rows.flatMap {listOf(it,it)}
            text=rows.joinToString("\n")
            val receipt=UnionPayReceipt.read(text);assertNotNull(text,receipt)
            assertEquals(2487L,receipt!!.paidMinor);assertEquals(2500L,receipt.orderMinor)
            assertEquals("TamKoKo泰柯茶园",receipt.merchant);assertEquals("0726",receipt.tail)
            assertEquals(TransactionTime.timestamp("2026-10-28 14:57:06"),receipt.paidAt)
            assertTrue(PaymentGate.screenVerdict(text,UnionPayReceipt.PACKAGE) is PaymentGate.Verdict.LooksLikePayment)
            assertTrue(PaymentGate.verdict(text) is PaymentGate.Verdict.LooksLikePayment)
            assertEquals(listOf(2487L),LocalTextParser.parse(text)?.amountsMinor)
            assertEquals("TamKoKo泰柯茶园",LocalTextParser.parse(text)?.merchant)
            assertEquals(Direction.EXPENSE,LocalTextParser.parse(text)?.direction)
            assertTrue(PaymentPageIdentity.isDetail(text))
            assertEquals(PaymentPageIdentity.key(raw,0),PaymentPageIdentity.key(text,0))
            if(!reverse)assertNotNull(text,WalletOcrPolicy.accepted(UnionPayReceipt.PACKAGE,text))
        }
    }
    @Test fun subtotalIsNotUsedAsPaidAndSignedOrPendingConflictsAreRejected() {
        for(bad in listOf(raw.replace("24.87","24.88"),raw.replace("0.13","0.12"),raw.replace("消费","预授权"),
            raw.replace("消费","退款"),raw.replace("消费","待支付"),raw.replace("交易时间","预计时间"),raw.replace("0726","072"),
            raw.replace("收款方","对方"),raw+"\n另一笔\n-¥0.13",raw+"\n+¥9.00",raw+"\n-9.00",
            raw.replace("银联优惠-¥0.13","银联优惠-¥0.13 另一笔+¥8.00"),"首页\n"+raw,"聊天记录\n"+raw,
            "风险提示\n"+raw,raw+"\n币种 JPY",raw+"\n银联交易详情",raw.replace("受理网络\n银联","受理网络\n其他"))) {
            assertNull(bad,UnionPayReceipt.read(bad))
            assertNull(bad,WalletOcrPolicy.accepted(UnionPayReceipt.PACKAGE,bad))
            assertTrue(bad,PaymentGate.screenVerdict(bad,UnionPayReceipt.PACKAGE) is PaymentGate.Verdict.NotPayment)
        }
    }
    @Test fun sameWindowMustNotCombineDifferentAmountPayeeTimeOrCard() {
        val pkg=UnionPayReceipt.PACKAGE
        assertTrue(pkg in WalletOcrPolicy.packages)
        assertFalse(WalletOcrPolicy.preferPixels(pkg,true))
        assertTrue(WalletOcrPolicy.preferPixels(WechatPaymentResult.PACKAGE,true))
        assertTrue(WalletOcrPolicy.preferPixels(AlipayPaymentResult.PACKAGE,true))
        assertTrue(WalletOcrPolicy.candidate(pkg,UnionPayReceipt.ACTIVITY,raw,true))
        assertFalse(WalletOcrPolicy.candidate(pkg,UnionPayReceipt.ACTIVITY,"",true))
        assertNotNull(WalletOcrPolicy.acceptedForWindow(pkg,UnionPayReceipt.ACTIVITY,raw,raw))
        for(other in listOf(raw.replace("TamKoKo泰柯茶园","另一家咖啡店"),raw.replace("14:57:06","14:57:07"),raw.replace("0726","0727")))
            assertNull(WalletOcrPolicy.acceptedForWindow(pkg,UnionPayReceipt.ACTIVITY,raw,other))
    }
    @Test fun noDiscountReceiptStillNeedsAllFinancialFieldsAndTimeIdentity() {
        val text=raw.replace("优惠信息\n银联优惠-¥0.13\n","").replace("25.00","24.87")
        assertNotNull(UnionPayReceipt.read(text))
        assertNotEquals(PaymentPageIdentity.key(text,0),PaymentPageIdentity.key(text.replace("14:57:06","14:58:06"),0))
    }
    @Test fun reconciledFractionalSettlementIdentifiesCnyWithoutLosingTheReceipt() {
        for(text in listOf(raw,raw.lines().reversed().joinToString("\n"))) {
            val review=requireNotNull(ForeignReceipt.inspect(text))
            assertEquals("CNY",review.currency);assertEquals(listOf("CNY"),review.candidates)
            assertEquals("24.87",review.amount)
            assertEquals(0L,review.preview().amountMinor)
            assertEquals("TamKoKo泰柯茶园",review.preview().merchant)
            assertNull(ForeignReceipt.review(text))
            assertEquals(2487L,ForeignReceipt.automaticCny(text)?.baseAmountMinor)
            val confirmed=review.canonical(2487)
            assertNull(ForeignReceipt.review(confirmed))
            assertEquals(2487L,UnionPayReceipt.read(confirmed)?.paidMinor)
            assertEquals("TamKoKo泰柯茶园",LocalTextParser.parse(confirmed)?.merchant)
        }
        val whole=raw.replace("优惠信息\n银联优惠-¥0.13\n","").replace("24.87","25.00")
        assertNull(ForeignReceipt.inspect(whole)?.currency)
        assertNotNull(ForeignReceipt.review(whole))
    }
}
