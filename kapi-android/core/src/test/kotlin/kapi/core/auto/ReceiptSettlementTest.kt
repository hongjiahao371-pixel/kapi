package kapi.core.auto

import org.junit.Assert.*
import org.junit.Test

class ReceiptSettlementTest {
    private val waiting="退货退款详情\n商家处理\n寄回商品\n商家收货\n退款成功\n待商家收货\n6天23小时后商家未处理将自动退款\n测试运动户外专营店\n退货包运费\n¥5\n.47\n您已享全额运费保障，实付0元\n申请金额:\n¥224\n退款原因:\n尺码没选对\n申请时间:\n2026-10-28 20:19:05\n订单编号:\n261028-000000000000001"
    @Test fun journeyFutureLabelsNeverBecomeMoneyEvenForCurrencyReview() {
        val variants=listOf("待商家收货","待快递员取件","预约成功","快递员已取件","等待商家处理")
        for(state in variants)for(reverse in listOf(false,true))for(currency in listOf("¥224","USD224","JPY224")) {
            var text=waiting.replace("待商家收货",state).replace("¥224",currency)
            if(reverse)text=text.lines().reversed().joinToString("\n")
            assertNotNull(text,ReceiptSettlement.problem(text))
            assertNull(text,ForeignReceipt.inspect(text));assertNull(text,ForeignReceipt.review(text));assertNull(text,ForeignReceipt.automaticCny(text))
            assertTrue(text,PaymentGate.screenVerdict(text,CommerceOrder.PDD) is PaymentGate.Verdict.NotPayment)
            assertTrue(text,PaymentGate.verdict(text) is PaymentGate.Verdict.NotPayment)
        }
    }
    @Test fun completedRefundNeedsActualAmountAndTimeInsteadOfApplicationReferences() {
        val real="退货退款详情\n商家处理\n寄回商品\n商家收货\n退款成功\n退款金额 US$12.34\n退款成功时间 2026-10-29 09:12:13\n申请金额 ¥224\n申请时间 2026-10-28 20:19:05\n商户全称 测试商户"
        assertNull(ReceiptSettlement.problem(real+"\n快递员已取件\n预约成功"))
        for(reverse in listOf(false,true)) {
            val text=if(reverse)real.lines().reversed().joinToString("\n") else real
            assertNull(text,ReceiptSettlement.problem(text))
            val refund=requireNotNull(ForeignReceipt.review(text))
            assertTrue(refund.income);assertEquals("USD",refund.currency);assertEquals("12.34",refund.amount)
            assertEquals("测试商户",refund.preview().merchant)
            assertEquals(TransactionTime.timestamp("2026-10-29 09:12:13"),TransactionTime.resolve(refund.canonical(8150),0,"INCOME").selectedAt)
        }
        for(bad in listOf(real.replace("US$12.34","US$0"),real.replace("2026-10-29 09:12:13","--"),real.replace("退款金额","预计退款"),real+"\n待商家收货")) {
            assertNotNull(bad,ReceiptSettlement.problem(bad));assertNull(ForeignReceipt.review(bad))
        }
    }
    @Test fun ordinaryPaidBillsAndStandaloneSettledRefundsAreStillSupported() {
        val paid="交易详情\n测试商户\nUS$12.34\n当前状态 支付成功\n支付时间 2026-10-29 09:12:13\n支付方式 信用卡\n商品说明 申请售后帮助"
        assertNull(ReceiptSettlement.problem(paid));assertNotNull(ForeignReceipt.read(paid))
        val refunded=paid.replace("交易详情","退款详情").replace("支付成功","退款成功")
        assertNull(ReceiptSettlement.problem(refunded));assertTrue(ForeignReceipt.review(refunded)?.income==true)
        assertFalse(MerchantName.isInterfaceLabel("测试商户"));assertTrue(MerchantName.isInterfaceLabel("退款原因:"))
    }
    @Test fun visualNavigationDecorationDoesNotHideTheActualPendingState() {
        val ocr="10:03\nく 退货退款详情\nO商家处理 --o寄回商品 商家收货 -退款成功\n待商家收货\n6天23小时后商家未处理将自动退款\ny5. 退货包运费\n47 您已享全额运费保障,实付0元"
        assertNotNull(ReceiptSettlement.problem(ocr));assertNull(ForeignReceipt.review(ocr))
    }
}
