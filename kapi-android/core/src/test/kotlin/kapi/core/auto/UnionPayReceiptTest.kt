package kapi.core.auto

import kapi.core.llm.LocalTextParser
import kapi.core.llm.Direction
import org.junit.Assert.*
import org.junit.Test

class UnionPayReceiptTest {
    private val order="""返回
        |云闪付交易详情
        |客服按钮
        |财付通(银联云闪付)
        |-¥34.87
        |优惠信息
        |云闪付立减至高9.9元，招行储蓄卡日享1笔-¥0.13
        |当前状态
        |交易成功
        |订单金额
        |¥35.00
        |收款方
        |示例茶园
        |付款方式
        |招商银行银联储蓄卡[1234]
        |订单描述
        |【堂食】_示例广场
        |订单时间
        |2025年03月05日 12:00:00
        |订单编号
        |101234567890123456789
        |商户订单号
        |201234567890123456789
        |在此商户的交易""".trimMargin()

    @Test fun reconciledOrderIncludesPayeeAndPurposeButOnlyOrderTime() {
        val pkg=UnionPayReceipt.PACKAGE
        val inline=order.replace(Regex("(订单描述|订单金额|订单时间|收款方|付款方式|当前状态|优惠信息|订单编号|商户订单号)\n"),"$1：")
        for (text in listOf(order,inline,order.lines().reversed().joinToString("\n"),order.lines().flatMap {listOf(it,it)}.joinToString("\n"))) {
            val receipt=requireNotNull(UnionPayReceipt.read(text))
            assertEquals(3487L,receipt.paidMinor)
            assertEquals("示例茶园",receipt.merchant)
            assertEquals("餐饮",CategoryRules.classify(receipt.merchant,text,false)?.text)
            assertEquals(3487L,ForeignReceipt.automaticCny(text)?.baseAmountMinor)
            assertNotNull(WalletOcrPolicy.accepted(pkg,text))
            assertTrue(PaymentPageIdentity.isDetail(text))
            val proof=ReceiptEvidence.evaluate(pkg,text)
            assertTrue(proof.reason.toString(),proof.canPrompt)
            assertEquals("示例茶园",proof.parsed?.merchant)
            assertEquals(listOf(3487L),proof.parsed?.amountsMinor)
            assertEquals("CREATION",proof.time?.source)
            assertEquals(setOf(ReceiptEvidence.Field.PAYMENT_TIME),proof.reviewFields)
            assertEquals(PaymentPageIdentity.key(order,0),PaymentPageIdentity.key(text,8000))
        }
        assertNull(WalletOcrPolicy.acceptedForWindow(pkg,UnionPayReceipt.ACTIVITY,order,order.replace("101234","101235")))
        assertNotEquals(PaymentPageIdentity.key(order,0),PaymentPageIdentity.key(order.replace("101234","101235"),0))
        assertNull(CategoryRules.classify("示例茶园",order.replace("【堂食】_示例广场","普通消费"),false))
    }

    @Test fun rejectIncompleteOrConflictingOrdersBeforeCurrencyAndDuplicatePrompts() {
        val pkg=UnionPayReceipt.PACKAGE
        for(text in listOf("交易记录\n$order","风险提示\n$order",order+"\n-¥34.87",order+"\n银联交易详情",
            order.replace("0.13","0.23"),order.replace("日享1笔","另扣1元"),order.replace("示例茶园\n",""),
            order.replace("交易成功","交易处理中"),order.replace("交易成功","未支付"),order.replace("订单时间","预计时间"),
            order.replace("【堂食】","转账"),order.replace("付款方式","对方账户"),order.replace("商户订单号","流水"),
            order.replace("¥34.87","JP¥34.87"),order.replace("交易成功","已退款"))) {
            assertNull(text,UnionPayReceipt.read(text))
            assertFalse(text,ReceiptEvidence.evaluate(pkg,text).canPrompt)
            assertNull(text,WalletOcrPolicy.accepted(pkg,text))
            assertTrue(text,PaymentGate.screenVerdict(text,pkg) is PaymentGate.Verdict.NotPayment)
        }
    }
    private val raw="银联交易详情\n财付通(银联云闪付)\n−¥34.87\n优惠信息\n银联优惠-¥0.13\n收款方\nExample示例茶园\n卡号\n招商银行银联储蓄卡[3456]\n交易时间\n2025-03-05 12:00:00\n订单金额\n¥35.00\n交易类别\n消费\n分类\n其他门类-其他\n受理网络\n银联\n点击展开更多\n在此商户的交易\n余额查询"
    @Test fun fullStructureChoosesActualPayeeAndPaidAmountAcrossNativeAndOcrLayouts() {
        val pairs=listOf("优惠信息","收款方","卡号","交易时间","订单金额","交易类别","分类","受理网络")
        for(inline in listOf(false,true))for(reverse in listOf(false,true))for(duplicate in listOf(false,true)) {
            var text=raw
            if(inline)for(label in pairs)text=text.replace("$label\n","$label：")
            var rows=text.lines();if(reverse)rows=rows.reversed();if(duplicate)rows=rows.flatMap {listOf(it,it)}
            text=rows.joinToString("\n")
            val receipt=UnionPayReceipt.read(text);assertNotNull(text,receipt)
            assertEquals(3487L,receipt!!.paidMinor);assertEquals(3500L,receipt.orderMinor)
            assertEquals("Example示例茶园",receipt.merchant);assertEquals("3456",receipt.tail)
            assertEquals(TransactionTime.timestamp("2025-03-05 12:00:00"),receipt.paidAt)
            assertTrue(PaymentGate.screenVerdict(text,UnionPayReceipt.PACKAGE) is PaymentGate.Verdict.LooksLikePayment)
            assertTrue(PaymentGate.verdict(text) is PaymentGate.Verdict.LooksLikePayment)
            assertEquals(listOf(3487L),LocalTextParser.parse(text)?.amountsMinor)
            assertEquals("Example示例茶园",LocalTextParser.parse(text)?.merchant)
            assertEquals(Direction.EXPENSE,LocalTextParser.parse(text)?.direction)
            assertTrue(PaymentPageIdentity.isDetail(text))
            assertEquals(PaymentPageIdentity.key(raw,0),PaymentPageIdentity.key(text,0))
            if(!reverse)assertNotNull(text,WalletOcrPolicy.accepted(UnionPayReceipt.PACKAGE,text))
        }
    }
    @Test fun subtotalIsNotUsedAsPaidAndSignedOrPendingConflictsAreRejected() {
        for(bad in listOf(raw.replace("34.87","34.88"),raw.replace("0.13","0.12"),raw.replace("消费","预授权"),
            raw.replace("消费","退款"),raw.replace("消费","待支付"),raw.replace("交易时间","预计时间"),raw.replace("3456","345"),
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
        for(other in listOf(raw.replace("Example示例茶园","另一家咖啡店"),raw.replace("12:00:00","12:00:01"),raw.replace("3456","3457")))
            assertNull(WalletOcrPolicy.acceptedForWindow(pkg,UnionPayReceipt.ACTIVITY,raw,other))
    }
    @Test fun noDiscountReceiptStillNeedsAllFinancialFieldsAndTimeIdentity() {
        val text=raw.replace("优惠信息\n银联优惠-¥0.13\n","").replace("35.00","34.87")
        assertNotNull(UnionPayReceipt.read(text))
        assertNotEquals(PaymentPageIdentity.key(text,0),PaymentPageIdentity.key(text.replace("12:00:00","12:01:00"),0))
    }
    @Test fun reconciledFractionalSettlementIdentifiesCnyWithoutLosingTheReceipt() {
        for(text in listOf(raw,raw.lines().reversed().joinToString("\n"))) {
            val review=requireNotNull(ForeignReceipt.inspect(text))
            assertEquals("CNY",review.currency);assertEquals(listOf("CNY"),review.candidates)
            assertEquals("34.87",review.amount)
            assertEquals(0L,review.preview().amountMinor)
            assertEquals("Example示例茶园",review.preview().merchant)
            assertNull(ForeignReceipt.review(text))
            assertEquals(3487L,ForeignReceipt.automaticCny(text)?.baseAmountMinor)
            val confirmed=review.canonical(3487)
            assertNull(ForeignReceipt.review(confirmed))
            assertEquals(3487L,UnionPayReceipt.read(confirmed)?.paidMinor)
            assertEquals("Example示例茶园",LocalTextParser.parse(confirmed)?.merchant)
        }
        val whole=raw.replace("优惠信息\n银联优惠-¥0.13\n","").replace("34.87","35.00")
        assertNull(ForeignReceipt.inspect(whole)?.currency)
        assertNotNull(ForeignReceipt.review(whole))
    }
}
