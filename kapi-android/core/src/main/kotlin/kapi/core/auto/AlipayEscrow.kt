package kapi.core.auto

import kapi.core.llm.Money
import kapi.core.llm.ScreenshotBillParser

/** Waiting for delivery describes fulfilment. It is never payment proof on its own.
 * Alipay can append the navigation title after the entire native bill body. */
internal object AlipayEscrow {
    private val delivery = setOf("等待确认收货", "等待买家确认收货", "待确认收货", "待收货")
    fun deliveryStatus(row: String): Boolean = row in delivery
    private val incompatible = listOf("先用后付", "先享后付", "先买后付", "待扣", "未扣", "待付款", "未付款",
        "待支付", "未支付", "扣款中", "处理中", "预授权", "冻结", "代付", "退款", "退回", "撤销", "关闭交易",
        "已关闭", "失败", "已取消", "转账", "对方账户", "收款方式", "账单列表", "筛选", "月支出", "订单列表")
    private val amount = Regex("""(?:支出\s*[-−]?|[-−])\s*[¥￥]?\s*((?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?)\s*元?""")
    private val card = Regex("""[\p{IsHan}]{2,24}(?:储蓄卡|借记卡|信用卡|银行卡|银行|信用社)\(\d{4}\)""")
    private val funds = setOf("支付宝余额", "账户余额", "余额", "余额宝", "花呗")
    private val time = Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}""")
    private val methods = setOf("付款方式", "支付方式")
    private val times = setOf("支付时间", "付款时间")

    fun paid(pkg: String?, lines: List<String>): Boolean {
        if (pkg != AlipayPaymentResult.PACKAGE || lines.size !in 7..120) return false
        val state = lines.indices.singleOrNull { lines[it] in delivery } ?: return false
        if (state !in 2..8 || lines.count { it=="账单详情" }!=1 ||
            lines.count { it=="交易详情" }!=1 || lines.any { row -> incompatible.any(row::contains) }) return false
        val debit = amount.matchEntire(lines[state-1]) ?: return false
        val minor = Money.parse(debit.groupValues[1])?.minor ?: return false
        if (minor<=0 || lines.count(amount::matches)!=1 ||
            ScreenshotBillParser.displayHeading(lines.joinToString("\n"),minor)==null) return false

        // Match only forward, labelled fields. Never borrow the value on the
        // other side of a missing label, or a card from the product description.
        var cursor = state+1
        fun field(keys: Set<String>): String? {
            val row = lines.getOrNull(cursor++) ?: return null
            val key = row.takeWhile { it !in " :：" }
            if (key !in keys || lines.count { it.takeWhile { ch -> ch !in " :：" } in keys }!=1) return null
            return row.drop(key.length).trimStart(' ',':','：').ifBlank { lines.getOrNull(cursor++) }
        }
        val paidAt = field(times) ?: return false
        if (!time.matches(paidAt) || TransactionTime.timestamp(paidAt)==null) return false
        val method = field(methods)?.removeSuffix("查看扣款顺序")?.filterNot(Char::isWhitespace)
            ?.trimEnd('>','〉','›') ?: return false
        if (method !in funds && !card.matches(method)) return false
        if (lines.getOrNull(cursor)=="查看扣款顺序") cursor++
        return lines.getOrNull(cursor)=="交易详情"
    }
}
