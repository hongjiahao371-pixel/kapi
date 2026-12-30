package kapi.core.auto

import java.text.Normalizer
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/** Native 招商银行 personal credit-card detail. Only the fixed receipt fields may supply values. */
internal object CmbStatement {
    private val price = Regex("""¥((?:0|[1-9]\d{0,8}|[1-9]\d{0,2}(?:,\d{3}){1,2})\.\d{2})""")
    private val card = Regex("""信用卡 \d{4}\*{8}(\d{4})""")
    private val sensitive = Regex("""(?:\d[\s-]*){7,}""")
    private val clock = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
        .withResolverStyle(ResolverStyle.STRICT)
    private val channels = setOf("支付宝", "支付宝支付", "微信支付", "微信", "财付通", "银联", "银联在线支付", "云闪付")
    private val conflict = Regex(
        """列表|筛选|汇总|合计|编辑|保存|提交|密码|验证|输入|金额|订单|单号|状态|明细|详情页|交易详情|入账|""" +
            """交易时间|交易卡号|交易渠道|交易类型|交易日期|交易记录|流水号|付款时间|支付时间|银行应用|""" +
            """(?:交易|支付|付款|扣款|消费)(?:中|成功)|[待未](?:支付|付|确认|处理|完成|结算|授权|审核)|""" +
            """失败|未结清|未记账|处理中|撤销|取消|冲正|预授权|退款|退货|收款|收入|支出|本人|同名|转账|转帐|互转|""" +
            """汇款|还款|划转|理财|取现|提现|充值|外币|原币|美元|日元|港币|USD|HKD|JPY|EUR|GBP|""" +
            """\p{Sc}|\d+\.\d|[+-]\s*\d|\d+\s*元|\d{4}[-/年]\d|\d{1,2}月\d{1,2}日|\d{1,2}:\d{2}""",
        RegexOption.IGNORE_CASE,
    )

    fun normalize(lines: List<String>): String? {
        if (lines.size !in 16..140 || lines.any { it.length !in 1..240 || '\n' in it || '\r' in it }) return null
        val rows = lines.map { Normalizer.normalize(it, Normalizer.Form.NFKC).trim() }
        var i = 0
        fun take() = rows.getOrNull(i++)
        fun accept(value: String) = take() == value
        fun field(label: String) = if (accept(label)) take() else null
        val merchant = take() ?: return null
        if (merchant.length !in 2..64 || merchant.none(Char::isLetter) || '*' in merchant ||
            merchant in channels || sensitive.containsMatchIn(merchant) ||
            conflict.containsMatchIn(merchant) || MerchantName.isInterfaceLabel(merchant) ||
            MerchantName.isMetadataRow(merchant)) return null
        if (!accept("支出")) return null
        val yuan = price.matchEntire(take() ?: return null)?.groupValues?.get(1)?.replace(",", "") ?: return null
        if (yuan == "0.00") return null
        if (rows.getOrNull(i) == "跳转交易存疑") i++
        val tail = card.matchEntire(field("交易卡号") ?: return null)?.groupValues?.get(1) ?: return null
        val paid = field("交易时间") ?: return null
        val booked = field("入账时间") ?: return null
        val purchase = runCatching { LocalDateTime.parse(paid, clock) }.getOrNull() ?: return null
        val posting = runCatching { LocalDate.parse(booked) }.getOrNull() ?: return null
        if (purchase.year !in 1..9999 || posting.year > 9999 || posting.isBefore(purchase.toLocalDate())) return null
        val channel = field("交易渠道") ?: return null
        if (channel !in channels) return null
        if (rows.getOrNull(i) == channel) i++
        if (field("国家或地区") != "中国" || field("银行交易类型") != "消费") return null

        // Navigation, promotions and ledger controls vary. Never use these nodes as
        // evidence, but do not discard a second amount, another event or an edit form.
        val footer = rows.drop(i)
        if (footer.count { it == "交易详情" } != 1) return null
        for ((index, row) in footer.withIndex()) {
            if (row == "交易详情") continue
            if (conflict.containsMatchIn(row)) return null
            if (row.all(Char::isDigit) && footer.getOrNull(index - 1)?.contains("未读") != true) return null
        }
        return listOf(
            "交易详情", "交易金额 -${yuan}元", "交易时间 $paid", "交易账户 招商银行信用卡($tail)",
            "对方户名 $merchant", "摘要 消费 · $channel",
        ).joinToString("\n")
    }
}
