package kapi.core.auto

import kapi.core.llm.Direction
import kapi.core.llm.LocalTextParser
import kapi.core.llm.Money
import org.junit.Assert.*
import org.junit.Test

class CaptureRuleSafetyTest {
    private val at = 1_800_000_000_000L
    private fun inspect(text: String) = PaymentShape.inspect(text.lines().map { PaymentShape.Node(it) })

    @Test fun failedStatusWinsOverHelpAndReceiptShape() {
        val page = """
            交易详情
            合成商店
            -59.00
            当前状态
            支付失败
            支付方式
            零钱
            商品
            茶饮
            帮助：查看支付成功示例
        """.trimIndent()
        assertTrue(PaymentGate.screenVerdict(page) is PaymentGate.Verdict.NotPayment)
        assertTrue(inspect(page) is PaymentShape.Verdict.ManyTransactions)
        assertNull(LocalTextParser.parse(page, at))
    }

    @Test fun pendingTransactionCannotBorrowAnotherSuccessLabel() {
        val page = "付款详情\n支付状态：处理中\n付款金额 ¥59.00\n交易成功\n收款方：合成商家"
        assertTrue(PaymentGate.verdict(page) is PaymentGate.Verdict.NotPayment)
        assertNull(LocalTextParser.parse(page, at))
    }

    @Test fun deliberateSameAmountHistoryRowsAreNotOneReceipt() {
        val page = "账单\n支出 ¥20.00\n支出 ¥20.00\n同一天"
        assertTrue(inspect(page) is PaymentShape.Verdict.ManyTransactions)
        assertTrue(PaymentGate.verdict(page) is PaymentGate.Verdict.NotPayment)
    }

    @Test fun paidAmountWinsWithinOneLabelledNode() {
        val page = "交易成功\n原价 ¥79.00，优惠 ¥20.00，实付 ¥59.00\n收款方：合成商家"
        assertTrue(inspect(page) is PaymentShape.Verdict.OneTransaction)
        val entry = LocalTextParser.parse(page, at)!!
        assertEquals(listOf(5900L), entry.amountsMinor)
        assertEquals(Direction.EXPENSE, entry.direction)
    }

    @Test fun signedAmountAndReceiptStatusUseOwnDirection() {
        val credit = LocalTextParser.parse("交易成功\n+59.00", at)!!
        assertEquals(Direction.INCOME, credit.direction)
        assertEquals(5900L, credit.best!!.amountMinor)
        assertEquals(Direction.INCOME, LocalTextParser.parse("收款成功\n¥59.00", at)!!.direction)
        assertEquals(Direction.EXPENSE, LocalTextParser.parse("支付成功\n¥59.00", at)!!.direction)
    }

    @Test fun conflictingOrMissingEvidenceNeverBecomesExpense() {
        assertEquals(Direction.UNKNOWN, LocalTextParser.parse("支付成功\n+59.00", at)!!.direction)
        assertEquals(Direction.UNKNOWN, LocalTextParser.parse("交易成功\n¥59.00", at)!!.direction)
        assertEquals(Direction.UNKNOWN, LocalTextParser.parse("交易成功\n实付 ¥59.00\n实付 ¥69.00", at)!!.direction)
    }

    @Test fun navigationTextDoesNotMoveTheDirectionAnchor() {
        val body = "入账\n¥59.00\n交易成功\n消费帮助"
        val base = LocalTextParser.parse(body, at)!!
        val withNavigation = LocalTextParser.parse("消费图鉴 / 侧栏1\n$body", at)!!
        assertEquals(Direction.INCOME, base.direction)
        assertEquals(base.direction, withNavigation.direction)
        assertEquals(base.amountsMinor, withNavigation.amountsMinor)
    }


    private fun settledWallet(amount:String, status:String="支付成功", withId:Boolean=true) =
        listOfNotNull("账单详情","合成商店",amount,"当前状态",status,"付款方式","零钱","付款时间",
            "2027-01-03 10:08:20","商品","合成茶饮",if(withId)"交易单号" else null,
            if(withId)"2027010322001234567890123456" else null).joinToString("\n")

    @Test fun onlySettledSingleWalletEvidenceCanRequestDirection() {
        val proof=ReceiptEvidence.evaluate(WechatPaymentResult.PACKAGE,settledWallet("+59.00"),at)
        assertEquals(proof.toString(),ReceiptEvidence.Verdict.REVIEW,proof.verdict)
        assertEquals(ReceiptEvidence.Reason.DIRECTION_CONFLICT,proof.reason)
        assertEquals(Direction.UNKNOWN,proof.parsed?.direction)
        assertTrue(ReceiptEvidence.Field.DIRECTION in proof.reviewFields)
        assertFalse(ReceiptEvidence.evaluate(WechatPaymentResult.PACKAGE,settledWallet("+59.00",withId=false),at).canPrompt)
        assertFalse(ReceiptEvidence.evaluate(WechatPaymentResult.PACKAGE,settledWallet("+59.00",status="付款失败"),at).canPrompt)
    }

    @Test fun settledWalletDoesNotLetAConflictingStatusOverridePaymentMethod() {
        val text=settledWallet("¥59.00\n收款成功",status="交易成功")
        val parsed=LocalTextParser.parse(text,at)!!
        assertEquals(Direction.UNKNOWN,parsed.direction)
        assertEquals(ReceiptEvidence.Reason.DIRECTION_CONFLICT,
            ReceiptEvidence.evaluate(WechatPaymentResult.PACKAGE,text,at).reason)
        val refund=settledWallet("+59.00",status="退款成功")
        assertEquals(Direction.INCOME,LocalTextParser.parse(refund,at)!!.direction)
    }

    @Test fun conflictingWalletAmountsRequireTheirOwnExplicitVerification() {
        val evidence=ReceiptEvidence.evaluate(WechatPaymentResult.PACKAGE,
            settledWallet("实付 ¥59.00\n付款金额 ¥69.00"),at)
        assertEquals(evidence.toString(),ReceiptEvidence.Verdict.REVIEW,evidence.verdict)
        assertEquals(ReceiptEvidence.Reason.AMOUNT_CONFLICT,evidence.reason)
        assertEquals(true,evidence.parsed?.amountConflict)
        assertNull(evidence.fact(ReceiptEvidence.Field.PAID_AMOUNT).value)
    }

    @Test fun noLongOverflowAndPositiveControls() {
        assertNull(Money.parse("184467440737095516.17"))
        assertEquals(123456L, Money.parse("1,234.56")!!.minor)
        assertEquals(Direction.INCOME, LocalTextParser.parse("退款成功\n退款金额 ¥9.90", at)!!.direction)
        assertEquals(Direction.EXPENSE, LocalTextParser.parse("支付成功\n支出 ￥1,234.56", at)!!.direction)
    }
}
