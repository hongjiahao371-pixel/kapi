package kapi.core.auto

import java.text.Normalizer
import java.util.Locale

/** Evidence from the transaction's own status fields, not recommendations or help text. */
internal object CaptureBoundary {
    private val status = Regex("""^(?:当前状态|交易状态|付款状态|支付状态|转账状态|退款状态)\s*[:：]?\s*(.*)$""")
    private val failed = Regex("""^(?:(?:支付|付款|交易|消费|扣款|转账|退款|还款|收款)(?:失败|未成功|不成功|已关闭|已取消|已撤销)|失败|交易关闭|订单关闭|已关闭|关闭|已取消|已撤销|未支付|未付款|超时关闭|payment failed|payment declined|cancelled|canceled)$""")
    private val pending = Regex("""^(?:(?:支付|付款|交易|转账|退款|还款|收款)(?:进行中|处理中|待确认)|等待(?:付款|支付|确认|退款)|待(?:付款|支付|退款|处理)|处理中|进行中|未完成|pending|processing)$""")
    private val terminalHeading = setOf("支付失败", "付款失败", "交易失败", "转账失败", "退款失败", "扣款失败", "收款失败",
        "交易关闭", "订单关闭", "支付已取消", "付款已取消", "payment failed", "payment declined")
    private val pendingHeading = setOf("待付款", "等待付款", "待支付", "等待支付", "交易进行中", "支付处理中", "付款处理中", "转账处理中")
    private val history = setOf("账单", "账单列表", "交易记录", "交易明细", "历史账单", "账单记录", "收支明细")
    private val recordRow = Regex("""^(?:(?:支出|收入|消费|收款|退款|扣款|转出|转入)\s*)?(?:[+\-−]\s*)?(?:[¥￥]\s*)?\d+(?:,\d{3})*(?:\.\d{1,2})?(?:\s*元)?$""")
    private val recordPrefix = Regex("""^(?:支出|收入|消费|收款|退款|扣款|转出|转入|[+\-−])""")
    private val fields = setOf("账单详情", "交易详情", "转账详情", "退款详情", "当前状态", "交易状态")
    private val componentSeparator = Regex("[，；;、]")
    private val settledComponents = setOf("实付", "实收", "实际支付", "退款金额", "实退", "实际退款")
    private val referenceComponents = setOf("原价", "优惠", "折扣", "立减", "运费", "抵扣", "手续费", "订单金额")
    private val component = Regex("""^([\p{IsHan}]+)\s*[:：]?\s*(?:[+\-−]\s*)?(?:[¥￥]\s*)?\d+(?:,\d{3})*(?:\.\d{1,2})?(?:\s*元)?$""")

    /** One financial amount and labelled arithmetic context, not prose or several payments. */
    fun isStructuredAmountLine(line: String): Boolean {
        if (line.none { it in "，；;、" }) return false
        val labels = componentSeparator.split(line).map { part ->
            component.matchEntire(part.trim())?.groupValues?.get(1) ?: return false
        }
        return labels.size in 2..6 && labels.count { it in settledComponents } == 1 &&
            labels.all { it in settledComponents || it in referenceComponents }
    }

    private fun rows(text: String) = text.lineSequence().map {
        Normalizer.normalize(it.trim(), Normalizer.Form.NFKC).trim().lowercase(Locale.ROOT)
    }.filter { it.isNotEmpty() }.toList()
    private fun nonFinal(value: String) = failed.matches(value) || pending.matches(value)
    fun problem(text: String): String? {
        if (text.isBlank() || text.length > 8_000) return if(text.length > 8_000) "读屏文本过长，不能确认单笔交易" else null
        val r = rows(text)
        if (r.any { it in terminalHeading }) return "交易未成功，不生成账单"
        for (i in r.indices) {
            val m = status.matchEntire(r[i]) ?: continue
            val v = m.groupValues[1].trim()
            if ((v.isNotEmpty() && nonFinal(v)) ||
                (v.isEmpty() && listOfNotNull(r.getOrNull(i - 1), r.getOrNull(i + 1)).any(::nonFinal))) {
                return "该笔交易状态尚未完成，不生成账单"
            }
        }
        if (r.any { it in pendingHeading } && r.none(PaymentGate::isSettledStatusLine)) return "该笔交易尚未完成"
        // Check before text-only deduplication. Two equal visible ledger rows may be two payments.
        if (r.any { it in history } && r.count { recordRow.matches(it) } >= 2 &&
            (r.none { it in fields } || r.count { recordPrefix.containsMatchIn(it) && recordRow.matches(it) } >= 2)) {
            return "流水列表，不能记成一笔"
        }
        return null
    }
}
