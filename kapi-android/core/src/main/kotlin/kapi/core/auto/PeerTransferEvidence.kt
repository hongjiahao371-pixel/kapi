package kapi.core.auto

import java.security.MessageDigest

/** Evidence for re-reading one transfer, never a payment gate or a provider ID.
 * Only whole-tree reversal is equivalent. Keep numbers, notes and field order. */
object PeerTransferEvidence {
    private val orderNumber = Regex("[0-9]{16,64}")
    private val settled = Regex("""(?:当前状态[ :：]+)?交易成功""")
    private val second = Regex("""\d{4}[-/.年]\d{1,2}[-/.月]\d{1,2}日?\s+\d{1,2}:\d{2}:\d{2}""")

    // The general short-term fingerprint masks long numbers. For incomplete
    // transfer pages the entire body (including the order) must still differ.
    // This key is never used to establish a durable match or settle a payment.
    fun screenDigest(pkg: String?, text: String): String? {
        if (pkg == AlipayPaymentResult.PACKAGE && "对方账户" in text && "订单号" in text &&
            ("账单详情" in text || "交易详情" in text)) {
            return hashRows(detailRows(text))
        }
        return digest(pkg, text)
    }

    private fun detailRows(text: String): List<String> {
        val rows = ScreenFields.collapse(text.lines())
        // Ignore only an edge banner, never an inline memo or a split field value.
        return rows.filterIndexed { i, line ->
            line != "网络连接较慢" || (i != 0 && i != rows.lastIndex) ||
                rows.getOrNull(if (i == 0) 1 else i - 1) in ScreenFields.FIELD_LABELS
        }
    }

    fun digest(pkg: String?, text: String): String? {
        val wechat = when (pkg) {
            WechatPaymentResult.PACKAGE -> {
                if ("转账时间" !in text || ("转账-转给" !in text && "转账-来自" !in text)) return null
                true
            }
            AlipayPaymentResult.PACKAGE -> {
                if ("对方账户" !in text || "转账备注" !in text || "订单号" !in text) return null
                false
            }
            else -> return null
        }
        if (text.length > 4000) return null
        val rows = detailRows(text)
        if (rows.size !in 5..80) return null
        // Always read split fields from the label's own value side. If an
        // order or payee is missing, never borrow the preceding field.
        val ordered = if (rows.last() in setOf("账单详情","交易详情","转账详情","收款详情") ||
            ScreenFields.orientation(rows) == ScreenFields.Orientation.VALUE_BEFORE_LABEL) rows.asReversed() else rows
        fun hasLabel(line: String, label: String) =
            line == label || (line.startsWith(label) && line[label.length] in " :：")
        fun single(label: String, valid: (String) -> Boolean): Boolean {
            val i = ordered.indices.singleOrNull { hasLabel(ordered[it], label) } ?: return false
            val line = ordered[i]
            val value = if (line == label) ordered.getOrNull(i + 1) ?: return false else line.drop(label.length + 1).trim()
            // A following row may itself be a complete inline field, e.g. "对方账户 张三".
            return value.isNotBlank() && ScreenFields.FIELD_LABELS.none { hasLabel(value, it) } && valid(value)
        }
        if (wechat) {
            if (!single("转账时间", second::matches) ||
                rows.count { it.startsWith("转账-转给") || it.startsWith("转账-来自") } != 1) return null
            val peer = PeerPaymentReceipt.read(text) ?: return null
            if (peer.kind != PeerPaymentReceipt.Kind.TRANSFER || peer.merchant.isNullOrBlank()) return null
        } else {
            if (rows.count { it == "账单详情" || it == "交易详情" } != 1 ||
                rows.count(settled::matches) != 1 ||
                !single("创建时间", second::matches) || !single("付款方式", ScreenFields::isUsableValue) ||
                !single("对方账户", ScreenFields::isUsableValue) || !single("转账备注", ScreenFields::isUsableValue) ||
                !single("订单号", orderNumber::matches)) return null
        }
        return hashRows(rows)
    }

    private fun hashRows(rows: List<String>): String {
        val forward = rows.joinToString("\n")
        val reverse = rows.asReversed().joinToString("\n")
        return MessageDigest.getInstance("SHA-256").digest(minOf(forward, reverse).toByteArray())
            .joinToString("") { "%02x".format(it) }
    }
}
