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
        val utilityHeading: String? = null,
        val productRows: Set<Int> = emptySet(),
        val rechargeMerchant: String? = null,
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
    private val creationLabels = listOf("创建时间", "交易创建时间")
    private val methods = listOf("付款方式", "支付方式")
    private val incompatible = listOf("对方账户", "收款方式", "红包说明", "转账备注", "支付宝红包", "收钱码收款")

    // Utility bills can show a creation clock and no payment clock. Only a
    // settled merchant/debit header plus two populated fields can qualify.
    // This timestamp bounds the discount rows. It never proves payment time.
    private fun utilityHeading(lines: List<String>, paidRow: Int, status: Int): String? {
        if (lines[status] !in setOf("交易成功", "付款成功", "支付成功") ||
            kotlin.math.abs(status - paidRow) != 1 || lines.any { row -> incompatible.any(row::contains) }) return null
        val step = status - paidRow
        val headingIndex = paidRow - step
        val heading = lines.getOrNull(headingIndex) ?: return null
        val order = if (step > 0) ScreenFields.Orientation.VALUE_AFTER_LABEL else ScreenFields.Orientation.VALUE_BEFORE_LABEL
        if (!ScreenFields.isUsableValue(heading) || MerchantName.isInterfaceLabel(heading) ||
            MerchantName.isMetadataRow(heading) || MerchantName.belongsToMetadata(lines, headingIndex, order) ||
            PaymentGate.hasAmount(heading) || PaymentGate.hasStrongVerb(heading) ||
            heading.length !in 2..50 || heading.none(Char::isLetter) || heading in setOf("支付宝", "户号", "缴费户号")) return null
        fun cell(labels: List<String>): String? {
            val i = lines.indices.singleOrNull { i -> labels.any { hasLabel(lines[i], it) } } ?: return null
            val row = lines[i]
            val label = labels.single { hasLabel(row, it) }
            val value = if (row == label) lines.getOrNull(i + step) else row.drop(label.length).trimStart(':', '：', ' ')
            return value?.takeIf { ScreenFields.isUsableValue(it) && !money.matches(it) &&
                it.any(Char::isLetter) && !PaymentGate.isSettledStatusLine(it) &&
                it !in setOf("户号", "缴费户号", "缴费单位", "红包") &&
                ScreenFields.FIELD_LABELS.none { field -> hasLabel(it, field) } }
        }
        if (cell(methods) == null || cell(listOf("缴费说明")) == null) return null
        return heading
    }

    // OCR sometimes splits the last glyph of the navigation title. Repair
    // only the first row, and only after the debit, discounts and timestamp
    // check out independently. Do not turn an arbitrary label into a detail.
    private val splitTitle = Regex("""^[く〈‹<丨| ]*账单详[\u4e00-\u9fff]?[情惰婧清](?:\s+全部账单)?$""")
    // A collapsed Alipay bill may have no original-price section. Require a
    // single complete settlement, independent of the optional logo/contact row.
    // Never turn this into an adjustment, or discard a conflicting row.
    private val contactControl = Regex("""^(?:[(（]?[一-鿿A-Za-z]{1,6}\s+)?[Oo○]?联系商家$""")
    private fun singleDebitHeader(lines: List<String>, text: String): Boolean {
        val at = if (contactControl.matches(lines[1])) 3 else 2
        val debit = primary.matchEntire(lines[at]) ?: return false
        val amount = Money.parse(debit.groupValues[2])?.minor ?: return false
        if (amount <= 0L || lines[at + 1] != "交易成功" ||
            lines.count(PaymentGate::isSettledStatusLine) != 1 ||
            lines.drop(1).any { it.startsWith("账单详") } ||
            blocked.any(text::contains) || foreign.containsMatchIn(text) ||
            ReceiptCurrency.unsupportedSettlement(text) || PaymentGate.authenticationPending(text) ||
            lines.any { row -> incompatible.any(row::contains) || orderLabels.any(row::contains) ||
                additionalAmount.containsMatchIn(row) || otherState.containsMatchIn(row) } ||
            lines.indices.any { i -> i != at && (money.matches(lines[i]) || directional.matches(lines[i]) ||
                PaymentGate.hasAmount(lines[i])) }) return false
        val shop = kapi.core.llm.ScreenshotBillParser.displayHeading(text,amount) ?: return false
        if (!MerchantConsensus.specific(shop) || !ScreenFields.isUsableValue(shop)) return false
        fun cell(labels: List<String>) = lines.indices.singleOrNull { i -> labels.any { hasLabel(lines[i], it) } }
        val paid = cell(timeLabels) ?: return false
        val method = cell(methods) ?: return false
        val payee = cell(listOf("收款方全称")) ?: return false
        val management = cell(listOf("账单管理")) ?: return false
        val category = cell(listOf("账单分类")) ?: return false
        if (paid != at + 2 || method <= paid || payee <= method || management <= payee || category <= management ||
            lines.count { conflictingName.containsMatchIn(it) } != 1 || lines.any { hasLabel(it,"商户全称") }) return false
        // Orientation is known. Never borrow a previous value for a missing field.
        fun value(i: Int, labels: List<String>): String? {
            val key = labels.single { hasLabel(lines[i], it) }
            val raw = if (lines[i] == key) lines.getOrNull(i + 1) ?: return null
                else lines[i].drop(key.length).trimStart(' ', ':', '：')
            return raw.takeIf { ScreenFields.isUsableValue(it) && ScreenFields.FIELD_LABELS.none { key -> hasLabel(it,key) } }
        }
        val account = value(method, methods) ?: return false
        val company = value(payee, listOf("收款方全称")) ?: return false
        if (value(category, listOf("账单分类")) == null) return false
        return MerchantName.isFundingValue(account.trimEnd('>', '›', '〉', ' ')) &&
            MerchantConsensus.specific(company) && !PaymentGate.hasStrongVerb(company) &&
            (company == shop || company.endsWith("公司") || company.endsWith("个体工商户"))
    }

    internal fun recoverDetailHeader(lines: List<String>): List<String> {
        if (lines.size !in 10..120 || lines.first() == "账单详情" || lines.first().length > 18 ||
            !splitTitle.matches(lines.first())) return lines
        if (lines.none { it.startsWith("账单管理") } || lines.none { hasLabel(it, "账单分类") }) return lines
        val repaired = listOf("账单详情") + lines.drop(1)
        val text = repaired.joinToString("\n")
        if (PaymentPageIdentity.isKnownNonDetail(lines.joinToString("\n")) || PaymentGate.hardBoundaryProblem(text) != null) return lines
        val time = TransactionTime.resolve(text, 0)
        if (time.malformed || time.precision != "SECOND") return lines
        if (time.source == "PAYMENT" && singleDebitHeader(repaired, text)) return repaired
        if (!primary.matches(lines[2]) || lines[3] !in setOf("交易成功", "支付成功", "付款成功") ||
            !ScreenFields.isUsableValue(lines[1]) || MerchantName.isInterfaceLabel(lines[1])) return lines
        val detail = read(text) ?: return lines
        // Utility-only creation times remain unverified in ReceiptEvidence.
        if (detail.utilityHeading != null) {
            if (detail.utilityHeading != lines[1] || lines.none { hasLabel(it, "户号") }) return lines
        } else if (time.source != "PAYMENT" || lines.none { hasLabel(it, "收款方全称") }) return lines
        return repaired
    }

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
        val body=MerchantConsensus.withoutReview(e.text).removeSuffix("\n"+ReceiptEvidence.STATUS_REVIEW_TAG)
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

    /** Retain the full transaction, including the utility customer and every discount.
     * Only normalize field wrapping, navigation and the wallet's debit speech form.
     * The caller still scopes this to a ledger, wallet, amount and exact second. */
    fun utilitySection(text: String): String? {
        val shown = read(text)?.utilityHeading ?: return null
        val lines = ScreenFields.collapse(text.lines())
        val at = lines.indices.singleOrNull { lines[it] == shown } ?: return null
        val step = when {
            primary.matches(lines.getOrNull(at + 1).orEmpty()) -> 1
            primary.matches(lines.getOrNull(at - 1).orEmpty()) -> -1
            else -> return null
        }
        val ordered = if (step == 1) lines.drop(at) else lines.take(at + 1).asReversed()
        val end = ordered.indexOfFirst { it.startsWith("支付奖励") || it.startsWith("账单管理") }
        if (end < 5) return null
        val body = ordered.take(end).dropLastWhile { it.trimEnd('、', '>', '›') == "更多" }
        if (body.none { hasLabel(it, "缴费说明") } || body.none { row -> methods.any { hasLabel(row, it) } } ||
            body.none { row -> (timeLabels + creationLabels).any { hasLabel(row, it) } }) return null
        val debit = primary.matchEntire(body[1]) ?: return null
        // Keep field boundaries, including all numbers in the customer field. OCR
        // can wrap one value over multiple rows and join a label to its value.
        val fields = mutableListOf(shown, "-" + debit.groupValues[2], body[2])
        val labels = orderLabels + timeLabels + creationLabels + methods + listOf("缴费说明", "户号", "缴费户号")
        var wrap = false
        for (row in rows(body.drop(3).joinToString("\n")).map { it.text }) {
            val label = labels.firstOrNull { hasLabel(row, it) }
            if (label != null) {
                fields += label
                fields += row.drop(label.length).trimStart(' ', ':', '：')
                wrap = label in setOf("缴费说明", "户号", "缴费户号")
            } else if (wrap || fields.last().isEmpty()) {
                fields[fields.lastIndex] += row
            } else fields += row
        }
        // Only reconcile the company suffix when the same masked name is printed
        // twice and the customer row independently confirms the whole suffix.
        val item = fields.indexOf("缴费说明")
        val account = fields.indexOfFirst { it == "户号" || it == "缴费户号" }
        if (item > 0 && account > item && item + 1 < fields.size && account + 1 < fields.size) {
            val description = fields[item + 1]
            // Accessibility adds a visual separator between a numeric ID and masked name.
            val customer = fields[account + 1].replace(Regex("""(?<=\d) +(?=\*)"""), "")
            fields[account + 1] = customer
            val suffix = customer.substringAfterLast("****", "")
            if ("股份有限公司" in suffix && "****" in description &&
                description.substringAfterLast("****") == suffix.replace("股份有限公司", "服份有限公司")) {
                fields[item + 1] = description.substringBeforeLast("****") + "****" + suffix
            }
        }
        return fields.joinToString("\n")
    }

    // A wallet may show fulfilment below a paid order. Only associate that panel
    // with the receipt when the heading, counterparty, product and panel agree.
    // The accessible root may keep its title first while reversing all children.
    private val denomination = Regex("""^[\p{IsHan}A-Za-z ]{0,18}?(\d{1,6}(?:\.\d{1,2})?)\s*元(话费|流量|充值卡)(?:充值)?$""")
    private val productKind = Regex("""话费|流量|充值卡""")
    private val incompatiblePanel = listOf(
        "退款","转账","还款","提现","余额充值","充值到余额","充值失败","充值中","充值处理中","交易关闭",
        "订单关闭","待支付","未支付","交易记录","交易时间","交易状态","付款状态","支付状态",
    )
    private val additionalAmount = Regex("""^(?:实付|实付款|实际支付|支付金额|扣款金额|付款金额|交易金额|金额|交易支出|总计|另付|实际付款|实际扣款|实收|到账金额|总金额|收款金额|合计|实付金额|买入|卖出)(?:[ :：¥￥+\-−\d]|$)""")
    private val otherState = Regex("""^(?:(?:订单|当前|交易|支付|扣款|付款|充值|收款|服务|消费)(?:状态)?[ :：]*)?(?:已|尚)?(?:失败|撤销|取消|关闭|待处理|待确认|处理中|进行中|未成功|未完成|不成功|未付款|未支付|待付款|待支付)(?:$|[ :：])""")
    private val orderId = Regex("""^(?:支付宝交易号|交易单号|交易号|支付单号|付款单号)""")
    private val conflictingName = Regex("""^(?:收款方全称|商户名称|商家名称|收款商户|收款方)(?:[ :：]|$)""")
    private val extraVerb = Regex("""收到|支付|付款|转入|转出|扣款|消费|到账|收款|支出|收入|扣除|优惠|返现|赠送|实付""")
    internal fun hasOrderPanel(lines: List<String>): Boolean =
        lines.any { it == "账单详情" || it == "账单详情 全部账单" || it == "交易详情" } &&
            ((("账单详情" in lines || "账单详情 全部账单" in lines) &&
                "交易详情" in lines && lines.any { it.contains("充值") }) || hasTopUpFields(lines)) &&
            lines.any { row -> orderLabels.any { hasLabel(row,it) } }

    private fun hasTopUpFields(lines: List<String>): Boolean =
        lines.any { hasLabel(it, "充值号码") } && lines.any { hasLabel(it, "交易对象") } &&
            lines.any { productKind.containsMatchIn(it) }

    private data class Fulfilment(val merchant: String, val productRows: Set<Int>)

    private fun fulfilment(rows: List<Row>, paid: Int, status: Int, order: Int, time: Int, original: Long): Fulfilment? {
        val lines = rows.map { it.text }
        val step = (time - order).compareTo(0)
        if (step == 0 || status != paid + step || (order - status) * step <= 0 ||
            lines[status] !in setOf("交易成功","支付成功","付款成功") ||
            lines.count { orderId.containsMatchIn(it) } > 1 ||
            lines.any { row -> incompatiblePanel.any(row::contains) || incompatible.any(row::contains) ||
                additionalAmount.containsMatchIn(row) || otherState.containsMatchIn(row) ||
                row in setOf("订单状态","充值状态","当前状态","支付明细","交易明细") }) return null
        val slot = lines.getOrNull(paid - step) ?: return null
        val heading = (if (hasLabel(slot, "商户全称")) slot.drop(4).trimStart(' ',':','：') else slot).trimEnd('>', '›', '〉', ' ')
        if (heading.length !in 2..48 || !heading.any(Char::isLetter) || MerchantName.isInterfaceLabel(heading) ||
            MerchantName.isMetadataRow(heading) || PaymentGate.hasAmount(heading) || heading in setOf("支付宝","余额宝","账户余额")) return null
        // Alipay exposes the order title, navigation bar and order body in
        // separate frames. In a legacy draft the only title can be the empty
        // order block in the middle of the accessibility tree.
        val detail = lines.indices.singleOrNull { lines[it] == "交易详情" }
        val bill = lines.indices.singleOrNull { lines[it] in setOf("账单详情","账单详情 全部账单") }
        if (detail == null && "交易详情" in lines) return null
        if (bill == null && (detail == null || !hasTopUpFields(lines))) return null
        val panel = detail?.takeIf { bill != null || (it - time) * step > 0 }
        if (panel == null && !hasTopUpFields(lines)) return null
        val title = bill ?: if (panel == null) detail else null
        val aliases = lines.filter { hasLabel(it,"商户全称") }
        if (aliases.size > 1 || aliases.any { it.drop(4).trimStart(' ',':','：') != heading }) return null
        for ((i, row) in lines.withIndex()) {
            val key = conflictingName.find(row)?.value ?: continue
            val value = row.drop(key.length).trimStart(' ',':','：').ifBlank { lines.getOrNull(i + step) ?: return null }
            if (value != heading) return null
        }
        val fixedTitle = title == 0 || (title == 1 && lines.first() in aliases)
        if (title != null && !fixedTitle && (paid - title) * step <= 0) return null
        var last = time
        fun cell(keys: List<String>): String? {
            val i = lines.indices.singleOrNull { n -> keys.any { hasLabel(lines[n],it) } } ?: return null
            if ((i - last) * step <= 0 || (panel != null && (panel - i) * step <= 0)) return null
            val name = keys.first { hasLabel(lines[i],it) }
            last = i
            return if (lines[i] == name) lines.getOrNull(i + step) else lines[i].drop(name.length).trimStart(' ',':','：')
        }
        cell(methods) ?: return null
        val product = cell(listOf("商品说明","商品")) ?: return null
        val kind = productKind.find(product)?.value ?: return null
        if ("充值" !in product || cell(listOf("交易对象")) != heading) return null
        if (panel == null) return Fulfilment(heading, emptySet())
        // A second independent receipt must never be consumed as an order line.
        val tail = generateSequence(panel + step) { it + step }.takeWhile { it in lines.indices }
            .takeWhile { lines[it] !in setOf("账单管理","账单分类","更多","账单详情") }.take(12).toList()
        // An empty subheading has no amount or status to explain. Accept
        // only a complete main receipt and an explicit end of the block.
        if (tail.isEmpty() && hasTopUpFields(lines) &&
            lines.getOrNull(panel + step) in setOf("更多", "账单管理", "账单分类"))
            return Fulfilment(heading, emptySet())
        val result = tail.singleOrNull { lines[it].endsWith("充值成功") } ?: return null
        val label = lines[result].removeSuffix("充值成功").trimEnd('>','›','〉','丨','|',' ')
        if (label.isEmpty()) {
            if (lines.getOrNull(result - step) != heading) return null
        } else if (label != heading && !(label.endsWith(heading) &&
                label.removeSuffix(heading).matches(Regex("""[0-9丨| ]{1,2}""")))) return null
        val prices = tail.filter { denomination.matches(lines[it]) }
        if (prices.size > 1) return null
        val sources = prices.singleOrNull()?.let { index ->
            val m = denomination.matchEntire(lines[index]) ?: return null
            if ((index - result) * step <= 0 || extraVerb.containsMatchIn(lines[index]) || m.groupValues[2] != kind ||
                Money.parse(m.groupValues[1])?.minor != original) return null
            rows[index].sources
        }.orEmpty()
        return Fulfilment(heading, sources)
    }

    private val fullNumber = Regex("""1\d{10}""")
    private val numberInProduct = Regex("""(?<!\d)1\d{10}(?!\d)""")

    /** Only used in memory for receipt comparison / hashing. Keep all account
     * digits, product, method and discounts. Never match on price and time alone. */
    fun rechargeSection(text: String): String? {
        if ("充值号码" !in text) return null
        val receipt = read(text) ?: return null
        val merchant = receipt.rechargeMerchant ?: return null
        val lines = ScreenFields.collapse(text.lines())
        val step = if (ScreenFields.orientation(lines) == ScreenFields.Orientation.VALUE_BEFORE_LABEL) -1 else 1
        fun value(keys: List<String>): String? {
            val i = lines.indices.singleOrNull { n -> keys.any { hasLabel(lines[n], it) } } ?: return null
            val key = keys.single { hasLabel(lines[i], it) }
            val field = if (lines[i] == key) lines.getOrNull(i + step) else lines[i].drop(key.length).trimStart(' ',':','：')
            return field?.trimEnd('>','›','〉',' ')?.replace(" ", "")?.takeIf { it.isNotEmpty() }
        }
        val number = value(listOf("充值号码"))?.takeIf { fullNumber.matches(it) } ?: return null
        val product = value(listOf("商品说明","商品")) ?: return null
        if (numberInProduct.findAll(product).singleOrNull()?.value != number) return null
        val method = value(methods) ?: return null
        val clock = value(timeLabels) ?: return null
        val discounts = rows(text).filter { r -> r.sources.any { it in receipt.adjustmentRows } }
            .let { if (step < 0) it.asReversed() else it }.map { it.text.trimStart('|','丨',' ') }
        return (listOf("recharge/v1",merchant,number,product,method,clock,receipt.originalMinor.toString(),
            receipt.paidMinor.toString()) + discounts).joinToString("\n")
    }

    // Generic fingerprints intentionally mask long numbers. A verified top-up
    // must retain the recipient distinction without storing the number in keys.
    fun rechargeKey(pkg: String?, text: String): String? {
        if (pkg != AlipayPaymentResult.PACKAGE || "充值号码" !in text) return null
        val section = rechargeSection(text) ?: return null
        return java.security.MessageDigest.getInstance("SHA-256").digest(section.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    /** OCR can include an arrow on the name and confuse 成 with 戌. Never
     * infer completion from a product status alone, or change digits. */
    internal fun repairOrderHeader(lines: List<String>): List<String> {
        if (lines.size !in 10..120 || lines.first() != "账单详情" || !primary.matches(lines[2]) ||
            lines[3] !in setOf("交易戌功","交易成功","付款成功","支付成功") || "交易详情" !in lines ||
            (lines[3] != "交易戌功" && lines[1].lastOrNull() !in listOf('>','›','〉'))) return lines
        val fixed = lines.toMutableList()
        if (fixed[3] == "交易戌功") fixed[3] = "交易成功"
        val text = fixed.joinToString("\n")
        if (PaymentGate.hardBoundaryProblem(text) != null) return lines
        fixed[1] = read(text)?.rechargeMerchant ?: return lines
        return fixed
    }

    fun read(text: String): Evidence? {
        if (text.length > 8_000 || blocked.any(text::contains) || foreign.containsMatchIn(text) ||
            ReceiptCurrency.unsupportedSettlement(text) || PaymentGate.authenticationPending(text)) return null
        val rows = rows(text)
        val lines = rows.map { it.text }
        if (lines.size !in 8..120) return null
        val titles = lines.count { it in setOf("账单详情", "交易详情") || it.matches(Regex("账单详情\\s+全部账单")) }
        if (titles !in 1..2) return null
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
        val utility = if (lines.any { hasLabel(it, "缴费说明") }) utilityHeading(lines, paidRow, statuses.single()) else null
        val labels = if (utility != null && lines.none { row -> timeLabels.any { hasLabel(row, it) } })
            creationLabels else timeLabels
        val timeRow = lines.indices.singleOrNull { i -> labels.any { hasLabel(lines[i], it) } } ?: return null
        val timeLabel = labels.single { hasLabel(lines[timeRow], it) }
        if (labels == creationLabels && TransactionTime.resolve(text, 0).let {
                it.source != "CREATION" || it.malformed || it.precision != "SECOND"
            }) return null
        if (ScreenFields.valueNear(lines, timeLabel, orientation) { date.matches(it) } == null) return null
        // Labels alone are not evidence: adjacent fields and numeric values do not qualify.
        fun hasValue(label: String): Boolean = ScreenFields.valueNear(lines, label, orientation) {
            ScreenFields.isUsableValue(it) && !money.matches(it) &&
                (orderLabels + timeLabels + listOf("交易成功", "支付成功", "付款成功")).none { name -> hasLabel(it, name) }
        } != null
        if (utility == null && (methods.none(::hasValue) ||
            listOf("收款方全称", "商户全称", "商品说明", "商品").none(::hasValue))) return null

        val orderRows = lines.indices.filter { i -> orderLabels.any { hasLabel(lines[i], it) } }
        if (orderRows.size != 1) return null
        val orderRow = orderRows.single()
        val orderLabel = orderLabels.single { hasLabel(lines[orderRow], it) }
        val originalText = ScreenFields.valueNear(lines, orderLabel, orientation) {
            money.matches(it) && money.matchEntire(it)!!.groupValues[1].isEmpty()
        } ?: return null
        val original = Money.parse(money.matchEntire(originalText)!!.groupValues[2])?.minor ?: return null
        val panel = if (titles == 2 || hasTopUpFields(lines)) {
            fulfilment(rows, paidRow, statuses.single(), orderRow, timeRow, original) ?: return null
        } else null
        if (original < paid || (original == paid && panel == null)) return null

        // Only the bounded order-to-timestamp section may explain adjustments.
        val lower = minOf(orderRow, timeRow)
        val upper = maxOf(orderRow, timeRow)
        val discounted = original > paid
        if (upper - lower !in 1..24 || (discounted && upper - lower < 3)) return null
        val region = (lower + 1) until upper
        val negatives = region.filter { i -> money.matchEntire(lines[i])?.groupValues?.get(1) in setOf("-", "−") }
        if (negatives.size > 6 || discounted != negatives.isNotEmpty()) return null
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
        return Evidence(paid, original, components, consumed.flatMap { rows[it].sources }.toSet(), utility,
            panel?.productRows.orEmpty(), panel?.merchant)
    }
}
