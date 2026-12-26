package kapi.core.auto

import kapi.core.llm.Direction
import kapi.core.llm.LocalTextParser

/** Select only a documented wallet field or a store header in a settled receipt.
 * A nearby parsable string can be useful elsewhere but does not prove a merchant. */
internal object WalletMerchantEvidence {
    private val wxNames = listOf("商户全称", "商户名称", "商家名称", "收款方全称")
    private val aliNames = listOf("收款方全称", "商户全称", "商家名称", "商户名称")
    private val header = setOf("账单详情", "交易详情", "支付详情")
    private val paidLine = Regex("""^(?:[-−]|支出\s*)\s*[¥￥]?\s*\d+(?:,\d{3})*(?:\.\d{1,2})?\s*元?$""")
    private val peerTitle = Regex("""^(?:微信)?(?:转账|红包)(?:详情|收款|付款|成功|退款|[-－—].*)$""")
    private val controlLines = setOf("回首页", "完成", "返回", "查看账单", "微信支付", "支付宝")
    data class Choice(val name: String?, val confidence: ReceiptEvidence.Confidence, val label: String? = null) {
        fun fact() = ReceiptEvidence.Fact(name, confidence, label)
    }

    private fun usable(value: String): Boolean =
        value.length in 1..100 && value.any(Char::isLetter) &&
            ScreenFields.isUsableValue(value) && !MerchantName.isInterfaceLabel(value) &&
            !MerchantName.isMetadataRow(value) && !PaymentGate.hasStrongVerb(value) &&
            !PaymentGate.hasAmount(value) && !peerTitle.matches(value)

    fun choose(
        pkg: String?, lines: List<String>, pageOrder: ScreenFields.Orientation?, settled: Boolean, detail: Boolean,
        parsed: LocalTextParser.LocalParseResult?, completed: WalletPaymentCompletion.Receipt?,
        peer: PeerPaymentReceipt.Receipt?, refund: WalletRefundReceipt.Receipt?,
    ): Choice {
        val missing = Choice(null, ReceiptEvidence.Confidence.MISSING)
        val conflict = Choice(null, ReceiptEvidence.Confidence.CONFLICT)
        fun verified(name: String, label: String) = Choice(name, ReceiptEvidence.Confidence.VERIFIED, label)
        if (pkg !in WalletPaymentCompletion.packages) {
            val name = parsed?.merchant?.takeUnless(MerchantName::isInterfaceLabel)
            return name?.let { verified(it, "到账凭证") } ?: missing
        }
        if (!settled) return missing

        // Preserve existing canonical transaction labels (not arbitrary scraped aliases).
        val canonical = completed?.canonicalText
        val knownPeer = peer?.merchant
            ?: parsed?.merchant?.takeIf { completed != null && completed.kind != WalletPaymentCompletion.Kind.MERCHANT_OR_SCAN }
        if (refund != null || knownPeer != null) {
            return Choice(null, ReceiptEvidence.Confidence.MISSING, "个人交易")
        }

        val nonMerchantPage = lines.any { it in setOf("转账详情", "红包详情", "收款详情", "个人转账") ||
            peerTitle.matches(it) }
        if (nonMerchantPage || parsed?.direction == Direction.INCOME && "退款详情" !in lines) {
            return Choice(null, ReceiptEvidence.Confidence.MISSING, "个人交易")
        }
        if (pkg == WechatPaymentResult.PACKAGE && lines.any(WechatQrCounterparty::isLabel)) {
            val text=lines.joinToString("\n")
            if (WechatQrCounterparty.hasConflictingRecipients(text)) return conflict
            WechatQrCounterparty.read(text)?.takeIf(::usable)?.let { return verified(it, "微信二维码收款方") }
            if (WechatQrCounterparty.hasPeerHeading(text)) return missing
        }

        // Respect direction inferred from independent metadata controls. When both
        // immediate neighbours are plausible and order is unknown, do not guess.
        val orientation = pageOrder ?: run {
            val order = lines.indices.filter { lines[it] in setOf("支付方式","付款方式") }.mapNotNull { i ->
                val before = lines.getOrNull(i-1)?.let(MerchantName::isFundingValue) == true
                val after = lines.getOrNull(i+1)?.let(MerchantName::isFundingValue) == true
                when {
                    before && !after -> ScreenFields.Orientation.VALUE_BEFORE_LABEL
                    after && !before -> ScreenFields.Orientation.VALUE_AFTER_LABEL
                    else -> null
                }
            }.distinct()
            order.singleOrNull()
        }
        fun evidence(labels: List<String>): Pair<List<String>, String?> {
            val names = linkedSetOf<String>()
            var labelUsed: String? = null
            for ((i, row) in lines.withIndex()) {
                for (label in labels) {
                    val value = if (row == label) {
                        val indices = when (orientation) {
                            ScreenFields.Orientation.VALUE_AFTER_LABEL -> listOf(i + 1)
                            ScreenFields.Orientation.VALUE_BEFORE_LABEL -> listOf(i - 1)
                            null -> listOf(i - 1, i + 1)
                        }
                        for (j in indices) {
                            val item = lines.getOrNull(j) ?: continue
                            if (usable(item) && !MerchantName.belongsToMetadata(lines, j, orientation)) {
                                names += item
                                labelUsed = label
                            }
                        }
                        null
                    } else if (row.startsWith(label) && row.length > label.length && row[label.length] in " :：")
                        row.substring(label.length + 1).trim()
                    else null
                    if (value != null && usable(value)) {
                        names += value
                        labelUsed = label
                    }
                }
            }
            return names.toList() to labelUsed
        }

        val priorityLabels = if (pkg == WechatPaymentResult.PACKAGE) wxNames else aliNames
        if (detail || canonical != null) {
            val (named, label) = evidence(priorityLabels)
            if (named.size > 1) return conflict
            if (named.size == 1) return verified(named.single(), label!!)
            // Generic payee applies only to Alipay debit receipts and only with
            // independent order/receipt fields, never a standalone chat nickname.
            if (pkg == AlipayPaymentResult.PACKAGE && detail && parsed?.direction == Direction.EXPENSE &&
                lines.any { it.startsWith("商品说明") || it.startsWith("商品名称") || it.startsWith("商家订单号") }) {
                val (payee, tag) = evidence(listOf("收款方"))
                if (payee.size > 1) return conflict
                if (payee.size == 1) return verified(payee.single(), tag!!)
            }
        }
        if (canonical != null && completed.kind == WalletPaymentCompletion.Kind.MERCHANT_OR_SCAN) {
            val name = if (pkg == WechatPaymentResult.PACKAGE) WechatMerchantPaymentResult.read(canonical)?.merchant
            else ScreenFields.valueNear(canonical.lines(), "收款方", ScreenFields.Orientation.VALUE_BEFORE_LABEL, ::usable)
            if (name != null && usable(name)) return verified(name, "支付完成页")
        }
        // A merchant mini-program can put a long profile before its receipt tab.
        // Only trust the platform in the tab's price slot, never promotional copy
        // or the merchant order number. A split status label is not its owner.
        if (pkg == WechatPaymentResult.PACKAGE && detail && parsed?.direction == Direction.EXPENSE &&
            orientation != ScreenFields.Orientation.VALUE_BEFORE_LABEL) {
            val at=lines.indices.singleOrNull { paidLine.matches(lines[it]) }
            if (at!=null && lines.getOrNull(at-1)=="交易详情") {
                val title=lines.getOrNull(at+1)
                if (title!=null && MerchantName.platform(title)!=null &&
                    lines.getOrNull(at+2)?.substringBefore(' ')?.substringBefore(':')?.substringBefore('：')=="当前状态" &&
                    ScreenFields.valueNear(lines,"当前状态",ScreenFields.Orientation.VALUE_AFTER_LABEL)
                        ?.let(PaymentGate::isSettledStatusLine)==true) return verified(title,"平台交易标题")
            }
        }
        // A settled WeChat header may put its unsigned price between the status
        // and store. Require both status rows, the exact price slot and funding evidence.
        if (pkg == WechatPaymentResult.PACKAGE && detail && parsed?.direction == Direction.EXPENSE &&
            lines.firstOrNull() in header && lines.getOrNull(1) in setOf("支付成功","付款成功") &&
            Regex("""[¥￥]\s*\d+\.\d{2}""").matches(lines.getOrNull(2).orEmpty()) &&
            lines.getOrNull(4)?.replace("：",":") in setOf("当前状态:支付成功","当前状态:付款成功") &&
            lines.any { it.startsWith("付款方式") || it.startsWith("支付方式") }) {
            val store=lines[3]
            if (store==parsed.merchant && usable(store) && store !in controlLines &&
                !MerchantName.belongsToMetadata(lines,3,orientation)) return verified(store,"账单标题")
        }
        // Two signed rows are normal on a utility bill. Bind the merchant
        // to the settled debit only after the complete discount reconciles.
        if (pkg == AlipayPaymentResult.PACKAGE && detail && parsed?.direction == Direction.EXPENSE &&
            lines.any { it.startsWith("缴费说明") }) {
            val breakdown = ReceiptAmountBreakdown.read(lines.joinToString("\n"))
            val store = breakdown?.utilityHeading
            if (store != null && breakdown.paidMinor == parsed.best?.amountMinor && usable(store) && store !in controlLines)
                return verified(store, "账单标题")
        }
        // Reversed discount detail: the discount is also signed. Only the
        // explicit debit row after settlement can identify the terminal store.
        if (pkg == AlipayPaymentResult.PACKAGE && detail && parsed?.direction == Direction.EXPENSE &&
            lines.firstOrNull() in header && lines.size >= 5 && lines[lines.size-3]=="交易成功" &&
            lines.count { it.startsWith("支出") && paidLine.matches(it) } == 1 &&
            lines[lines.size-2].let {it.startsWith("支出") && paidLine.matches(it)} &&
            "付款方式" in lines && "支付时间" in lines && lines.last().let {usable(it) && it !in controlLines} &&
            !MerchantName.belongsToMetadata(lines,lines.lastIndex,orientation)) return verified(lines.last(),"账单标题")
        // Match the provider's structured header slot, not ±2 arbitrary rows.
        // Use a compact signed amount only, and require transaction status to
        // have been settled separately by the wallet reader.
        if (detail && lines.firstOrNull() in header && parsed?.direction == Direction.EXPENSE) {
            val amountAt = lines.take(4).indexOfFirst(paidLine::matches)
            val titleAt = when (amountAt) { 2 -> 1; 1 -> 2; else -> -1 }
            val title = lines.getOrNull(titleAt)
            if (title != null && usable(title) && title !in controlLines &&
                !MerchantName.belongsToMetadata(lines, titleAt, orientation)) return verified(title, "账单标题")
        }
        // Some wallet detail tabs put the title ahead of navigation or beneath
        // the signed amount. A parser name is admissible only in the unique
        // amount-adjacent slot that is not a metadata value.
        if (detail && parsed?.direction == Direction.EXPENSE) {
            val proposed=parsed.merchant
            val amountIndices=lines.indices.filter { paidLine.matches(lines[it]) }
            if (proposed != null && usable(proposed) && amountIndices.size == 1) {
                val near = amountIndices.single()
                val index = listOf(near - 1, near + 1).singleOrNull { lines.getOrNull(it) == proposed }
                if (index != null && !MerchantName.belongsToMetadata(lines,index,orientation)) {
                    return verified(proposed, "账单标题")
                }
            }
        }
        return missing
    }
}
