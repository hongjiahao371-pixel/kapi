package kapi.core.auto

import kapi.core.llm.Money

/** Explains a single settled receipt's amount roles, independently of campaign names.
 * All consumers use the same row evidence. Subtraction never invents a paid amount. */
object ReceiptAmountBreakdown {
    data class Evidence(
        val paidMinor: Long,
        val originalMinor: Long,
        val adjustmentsMinor: List<Long>,
        val adjustmentRows: Set<Int>,
    )

    private const val number = "(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?"
    private val money = Regex("^([+\\-−]?)[¥￥]?\\s*($number)\\s*元?$")
    private val primary = Regex("^(支出|[-−])\\s*[¥￥]?\\s*($number)\\s*元?$")
    private val directional = Regex("^(?:收入|支出)\\s*[¥￥]?\\s*$number\\s*元?$")
    private val inlineDiscount = Regex("^(.{2,40}?)[\\s:：]+([-−][¥￥]?\\s*$number\\s*元?)$")
    private val blocked = listOf("聊天记录", "按住说话", "发送给朋友", "账单列表", "筛选", "月支出", "总资产", "支付失败", "交易失败", "等待付款", "退款", "转账", "红包说明")
    private val foreign = Regex("(?i)USD|HKD|JPY|EUR|GBP|KRW|AUD|CAD|SGD|THB|TWD|MOP|美元|日元|港币|欧元|英镑|韩元|澳元|加元|泰铢|台币|澳门元|円|\\$|€|£|₩|฿")
    private val date = Regex("\\d{4}[-年/.]\\d{1,2}[-月/.]\\d{1,2}日?\\s+\\d{1,2}:\\d{2}(?::\\d{2})?")
    private val orderLabels = listOf("订单金额", "订单原价", "商品金额", "原价")
    private val timeLabels = listOf("支付时间", "付款时间")
    private data class Row(val text: String, val sources: Set<Int>)

    private fun hasLabel(line: String, label: String): Boolean =
        line == label || (line.startsWith(label) && line.getOrNull(label.length) in listOf(' ', ':', '：'))

    private fun labelCandidate(text: String): Boolean {
        val clean = text.filterNot { it.category == CharCategory.PRIVATE_USE }.trim()
        return clean.length in 2..40 && clean.any { it in '\u4e00'..'\u9fff' } &&
            !money.matches(clean) && ScreenFields.FIELD_LABELS.none(clean::contains) &&
            (orderLabels + listOf("支出", "收入", "付款", "收款", "提现", "借款", "订单", "金额", "完成", "成功", "失败", "另一笔", "另一条")).none(clean::contains)
    }

    /** Keep all source row indices when a parent and child repeat the same text.
     * Inline label/value pairs stay linked even in reversed native traversal. */
    private fun rows(text: String): List<Row> {
        val collapsed = mutableListOf<Row>()
        for ((source, raw) in text.lines().withIndex()) {
            val value = raw.trim().replace('\u00a0', ' ')
            if (value.isBlank()) continue
            if(collapsed.lastOrNull()?.text == value) {
                val previous=collapsed.removeAt(collapsed.lastIndex)
                collapsed += previous.copy(sources=previous.sources+source)
            } else collapsed += Row(value,setOf(source))
        }
        val out = mutableListOf<Row>()
        for(row in collapsed) {
            val match = inlineDiscount.matchEntire(row.text)
            val parts = if (match != null && labelCandidate(match.groupValues[1]))
                listOf(match.groupValues[1], match.groupValues[2]) else listOf(row.text)
            for (part in parts) {
                if (out.lastOrNull()?.text == part) {
                    val previous = out.removeAt(out.lastIndex)
                    out += previous.copy(sources = previous.sources + row.sources)
                } else out += Row(part, row.sources)
            }
        }
        return out
    }

    /** Extra identity for a verified discount detail without a transaction ID.
     * Only remove the redundant heading injected by the reader. Preserve the
     * entire body (including every adjustment, time, item and payment method).
     * Never sort the rows: only a whole reversed accessibility traversal is safe. */
    fun canonicalDetail(e:ReceiptEvidence.Assessment):String? {
        if(!e.canPrompt || !e.detail || e.completion || e.identity!=null ||
            e.packageName !in WalletPaymentCompletion.packages ||
            e.parsed?.direction?.name!="EXPENSE" || e.time?.source!="PAYMENT" ||
            e.time.precision!="SECOND" || e.time.requiresReview || e.time.malformed ||
            orderLabels.none(e.text::contains))return null
        val body=MerchantConsensus.withoutReview(e.text)
        if(PaymentId.extract(body)!=null)return null
        val rows=body.lines()
        val names=rows.filter {it.startsWith("商户全称")}
        if(names.size>1 || (names.isNotEmpty() && !names.single().startsWith("商户全称:")))return null
        val rest=rows.filterNot {it.startsWith("商户全称:")}
        fun title(s:String)=s=="账单详情" || s=="交易详情" || s=="账单详情 全部账单"
        val ordered=when {
            rest.size<8 -> return null
            title(rest.first()) -> rest
            title(rest.last()) -> rest.asReversed()
            else -> return null
        }
        val text=ordered.joinToString("\n")
        val amount=e.parsed.best?.amountMinor ?: return null
        if(read(text)?.paidMinor!=amount)return null
        val shop=kapi.core.llm.ScreenshotBillParser.displayHeading(text,amount) ?: return null
        if(!MerchantConsensus.specific(shop) || names.any { it!="商户全称:$shop" })return null
        return text
    }

    fun read(text: String): Evidence? {
        if (text.length > 8_000 || blocked.any(text::contains) || foreign.containsMatchIn(text) ||
            ReceiptCurrency.unsupportedSettlement(text) || PaymentGate.authenticationPending(text)) return null
        val rows = rows(text)
        val lines = rows.map { it.text }
        if (lines.size !in 8..120) return null
        if (lines.count { it in setOf("账单详情", "交易详情") || it.matches(Regex("账单详情\\s+全部账单")) } != 1) return null
        val statuses = lines.indices.filter { PaymentGate.isSettledStatusLine(lines[it]) }
        if (statuses.size != 1) return null
        val nearby = lines.indices.filter { primary.matches(lines[it]) && kotlin.math.abs(it - statuses.single()) <= 2 }
        // In a compact reversed row, the order's discount may also lie two rows
        // from status. Prefer the explicitly directed header; otherwise require
        // one uniquely closest signed amount, not the first amount in traversal.
        val directed = nearby.filter {lines[it].startsWith("支出")}
        val paidRows = if(directed.isNotEmpty())directed else nearby.filter {i->
            kotlin.math.abs(i-statuses.single())==nearby.minOf {kotlin.math.abs(it-statuses.single())}
        }
        if (paidRows.size != 1) return null
        val paidRow = paidRows.single()
        val paid = Money.parse(primary.matchEntire(lines[paidRow])!!.groupValues[2])?.minor ?: return null
        if (paid <= 0) return null

        val orientation = ScreenFields.orientation(lines)
        val timeRows = lines.indices.filter { i -> timeLabels.any { hasLabel(lines[i], it) } }
        if (timeRows.size != 1) return null
        val timeRow = timeRows.single()
        val timeLabel = timeLabels.single { hasLabel(lines[timeRow], it) }
        if (ScreenFields.valueNear(lines, timeLabel, orientation) { date.matches(it) } == null) return null
        // Labels alone are not evidence: adjacent fields and numeric values do not qualify.
        fun hasValue(label: String): Boolean = ScreenFields.valueNear(lines, label, orientation) {
            ScreenFields.isUsableValue(it) && !money.matches(it) &&
                (orderLabels + timeLabels + listOf("交易成功", "支付成功", "付款成功")).none { name -> hasLabel(it, name) }
        } != null
        if (listOf("付款方式", "支付方式").none(::hasValue) ||
            listOf("收款方全称", "商户全称", "商品说明", "商品").none(::hasValue)) return null

        val orderRows = lines.indices.filter { i -> orderLabels.any { hasLabel(lines[i], it) } }
        if (orderRows.size != 1) return null
        val orderRow = orderRows.single()
        val orderLabel = orderLabels.single { hasLabel(lines[orderRow], it) }
        val originalText = ScreenFields.valueNear(lines, orderLabel, orientation) {
            money.matches(it) && money.matchEntire(it)!!.groupValues[1].isEmpty()
        } ?: return null
        val original = Money.parse(money.matchEntire(originalText)!!.groupValues[2])?.minor ?: return null
        if (original <= paid) return null

        // Only the bounded order-to-payment-time section may explain adjustments.
        val lower = minOf(orderRow, timeRow)
        val upper = maxOf(orderRow, timeRow)
        if (upper - lower !in 3..24) return null
        val region = (lower + 1) until upper
        val negatives = region.filter { i -> money.matchEntire(lines[i])?.groupValues?.get(1) in setOf("-", "−") }
        if (negatives.size !in 1..6) return null
        val components = negatives.map { i -> Money.parse(money.matchEntire(lines[i])!!.groupValues[2])?.minor ?: return null }
        var remaining = original - paid
        for(component in components) {
            if(component <= 0 || component > remaining)return null
            remaining -= component
        }
        if(remaining != 0L)return null

        val usedLabels = mutableSetOf<Int>()
        for (index in negatives) {
            val candidates = listOf(index - 1, index + 1).filter { it in region && labelCandidate(lines[it]) }
            val inline = candidates.filter { rows[it].sources.intersect(rows[index].sources).isNotEmpty() }
            val label = when {
                inline.size == 1 -> inline.single()
                orientation == ScreenFields.Orientation.VALUE_AFTER_LABEL -> (index - 1).takeIf { it in candidates }
                orientation == ScreenFields.Orientation.VALUE_BEFORE_LABEL -> (index + 1).takeIf { it in candidates }
                candidates.size == 1 -> candidates.single()
                else -> null
            } ?: return null
            if (!usedLabels.add(label)) return null
        }
        val consumed = negatives.toSet() + usedLabels
        // A second charge, total, or unexplained row cannot be hidden by arithmetic.
        val unused = region.filterNot { it in consumed }
        val inlineOrder = lines[orderRow] != orderLabel
        if (inlineOrder && unused.isNotEmpty()) return null
        if (!inlineOrder && (unused.size != 1 || lines[unused.single()] != originalText ||
                kotlin.math.abs(unused.single() - orderRow) != 1)) return null
        if (lines.indices.any { i ->
                i != paidRow && i !in negatives &&
                    (primary.matches(lines[i]) || money.matchEntire(lines[i])?.groupValues?.get(1) in setOf("+", "-", "−") ||
                        directional.matches(lines[i]))
            }) return null
        return Evidence(paid, original, components, consumed.flatMap { rows[it].sources }.toSet())
    }
}
