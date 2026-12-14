package kapi.core.auto

import kapi.core.llm.LocalTextParser
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** Test the cross-product of rendering choices, rather than one campaign's text. */
@RunWith(Parameterized::class)
class ReceiptStructureMatrixTest(private val inline: Boolean, private val separator: String,
    private val reverse: Boolean, private val duplicated: Boolean) {
    companion object {
        @JvmStatic @Parameterized.Parameters(name="inline={0},sep={1},reverse={2},duplicate={3}")
        fun layouts():List<Array<Any>> = listOf(false,true).flatMap { inline ->
            listOf(" ", ":", "：").flatMap { separator -> listOf(false,true).flatMap { reverse ->
                listOf(false,true).map { duplicate -> arrayOf<Any>(inline,separator,reverse,duplicate) }
            } }
        }
    }
    private fun yuan(minor: Long):String = "%d.%02d".format(java.util.Locale.ROOT,minor/100,minor%100)
    private fun receipt(paid:Long,adjustments:List<Long>,order:String="订单金额"):String {
        val field: (String,String) -> List<String> = { label,value -> if(inline)listOf(label+separator+value) else listOf(label,value) }
        val rows=mutableListOf("账单详情","全部账单","结构样本饺子店","支出${yuan(paid)}元","交易成功")
        rows+=field(order,yuan(paid+adjustments.sum()))
        for((i,amount) in adjustments.withIndex())rows+=field("专属礼遇${'甲'+i}","-${yuan(amount)}")
        rows+=field("支付时间","2026-10-28 13:47:36")
        rows+=field("付款方式","余额宝")
        rows+=field("商品说明","结构样本饺子店正餐")
        val ordered=if(reverse)rows.reversed() else rows
        return (if(duplicated)ordered.flatMap {listOf(it,it)} else ordered).joinToString("\n")
    }
    @Test fun allConsumersAgreeAcrossLayoutAmountAndMultipleAdjustments() {
        for(paid in listOf(1L,14092L,9999999L))for(parts in listOf(listOf(8L),listOf(2L,6L),List(6){1L})) {
            val raw=receipt(paid,parts)
            val evidence=ReceiptAmountBreakdown.read(raw)
            assertNotNull(raw,evidence)
            assertEquals(paid,evidence!!.paidMinor)
            assertEquals(parts.sum(),evidence.adjustmentsMinor.sum())
            assertEquals(paid+parts.sum(),evidence.originalMinor)
            assertTrue(raw,PaymentShape.inspect(raw.lines().map {PaymentShape.Node(it)}) is PaymentShape.Verdict.OneTransaction)
            assertEquals(raw,listOf(paid),LocalTextParser.parse(raw)?.amountsMinor)
            for(pkg in WalletPaymentCompletion.packages) {
                assertTrue(raw,PaymentGate.screenVerdict(raw,pkg) is PaymentGate.Verdict.LooksLikePayment)
                if(!reverse) {
                    val accepted=WalletOcrPolicy.accepted(pkg,raw)
                    assertNotNull(raw,accepted)
                    assertEquals(paid,LocalTextParser.parse(accepted)?.best?.amountMinor)
                }
            }
        }
    }
    @Test fun primaryAmountAndIndependentDebitsNeverDisappearWithDiscountRows() {
        val good=receipt(14092,listOf(2,6))
        for(unsafe in listOf(
            good.replace("140.92","140.91"),
            good.replace("交易成功","等待付款"),
            good.replace("支付时间","创建日期"),
            good+"\n另一条\n-0.02",
            good+"\n+0.02",
            good+"\n支出140.92元\n交易成功",
            good+"\n账单详情\n交易成功\n-9.00",
            "聊天记录\n按住说话\n"+good,
            "账单列表\n筛选\n"+good,
            good.replace("余额宝","AUD 账户"),
            good.replace("余额宝","付款方式"),
        )) assertNull(unsafe,ReceiptAmountBreakdown.read(unsafe))
        val without=PaymentShape.withoutAdjustmentRows(good)
        assertFalse(without,without.contains("专属礼遇"))
        assertTrue(without,without.contains("140.92"))
    }
    @Test fun signedHeadersAndOriginalFieldVariantsKeepTheSameExplicitPaidAmount() {
        for(order in listOf("订单金额","订单原价","商品金额","原价")) {
            val raw=receipt(14092,listOf(2,6),order).replace("支出140.92元","-140.92")
            assertEquals(raw,14092L,ReceiptAmountBreakdown.read(raw)?.paidMinor)
            assertTrue(raw,PaymentShape.inspect(raw.lines().map {PaymentShape.Node(it)}) is PaymentShape.Verdict.OneTransaction)
            assertEquals(raw,listOf(14092L),LocalTextParser.parse(raw)?.amountsMinor)
        }
    }
}
