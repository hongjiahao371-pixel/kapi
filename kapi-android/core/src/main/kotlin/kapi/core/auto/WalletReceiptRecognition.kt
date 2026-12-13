package kapi.core.auto

/** Narrow read-side guard for settled merchant receipts from the two known wallet apps. */
object WalletReceiptRecognition {
    private const val WECHAT = "com.tencent.mm"
    private const val ALIPAY = "com.eg.android.AlipayGphone"
    private const val MAX_TEXT = 4_000

    enum class State(val blockReason: String? = null) {
        UNKNOWN, SETTLED,
        PENDING("钱包账单仍待支付，不生成草稿"),
        FAILED("钱包账单已失败或关闭，不生成草稿"),
        REFUNDED("钱包显示已退款，不按普通付款生成草稿"),
    }

    class Result internal constructor(
        val state: State,
        val merchant: String? = null,
        val ambiguousMerchant: Boolean = false,
        internal val metadataValues: Set<String> = emptySet(),
    ) {
        fun preferMerchant(fallback: String?): String? = when {
            ambiguousMerchant -> null
            merchant != null -> merchant
            fallback?.trim() in metadataValues -> null
            else -> fallback
        }
    }

    private val statusLabels = listOf("当前交易状态", "当前状态", "交易状态", "支付状态", "状态")
    private val failed = setOf("支付失败", "付款失败", "交易失败", "交易关闭", "交易已关闭", "订单已关闭", "已关闭", "已取消", "订单取消", "超时关闭")
    private val pending = setOf("未支付", "尚未支付", "待付款", "等待付款", "等待支付", "支付中", "交易处理中", "处理中", "确认付款", "确认支付")
    private val refunded = setOf("退款成功", "已退款", "全额退款", "已全额退款", "部分退款")
    private val settled = setOf("支付成功", "付款成功", "交易成功", "已支付", "支付完成")
    private val wechatMerchantLabels = listOf("商户全称", "商户名称", "商家名称", "收款商户", "商户")
    private val alipayMerchantLabels = listOf("收款方全称", "商户全称", "商家名称", "商户名称", "收款方")
    private val metadataLabels = listOf(
        "商品说明", "商品名称", "商品描述", "交易说明", "说明", "备注", "付款方式", "支付方式",
        "付款账户", "收款账户", "收单机构", "商户单号", "交易单号", "交易号", "交易时间", "支付时间",
        "支付金额", "付款金额", "实付", "订单金额", "优惠", "退款状态", "退款金额",
    )
    private val chrome = setOf("账单详情", "交易详情", "支付详情", "付款详情", "微信支付", "支付宝", "交易记录", "更多", "返回", "完成")
    private val allLabels = (statusLabels + wechatMerchantLabels + alipayMerchantLabels + metadataLabels).toSet()
    private val signedAmount = Regex("""^[+\-−－]?\s*[¥￥]?\s*\d[\d,.]*(?:\s*元)?$""")

    fun inspect(originPackage: String?, raw: String): Result {
        if ((originPackage != WECHAT && originPackage != ALIPAY) || raw.isEmpty() || raw.length > MAX_TEXT) {
            return Result(State.UNKNOWN)
        }
        val lines = raw.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        val states = linkedSetOf<State>()
        for (i in lines.indices) {
            val field = fieldAt(lines, i, statusLabels)
            // Memo values and unrelated status prose are not payment-status rows.
            val prevIsLabel = i > 0 && lines[i - 1].trimEnd(':', '：').trim() in allLabels
            val headline = lines[i].takeIf { i <= 2 && !prevIsLabel }
            val value = (field ?: headline)?.trim()?.trimEnd('。', '！', '!', '.')?.let { rawStatus ->
                val amountStart = rawStatus.indexOfFirst { it == '¥' || it == '￥' }
                if (amountStart > 0 && signedAmount.matches(rawStatus.substring(amountStart))) {
                    rawStatus.substring(0, amountStart).trim()
                } else rawStatus
            }
            when (value) {
                in failed -> states += State.FAILED
                in pending -> states += State.PENDING
                in refunded -> states += State.REFUNDED
                in settled -> states += State.SETTLED
            }
        }
        for (blocking in listOf(State.FAILED, State.REFUNDED, State.PENDING)) {
            if (blocking in states) return Result(blocking)
        }
        if (State.SETTLED !in states) return Result(State.UNKNOWN)

        val badValues = values(lines, metadataLabels).toSet()
        val labels = if (originPackage == WECHAT) wechatMerchantLabels else alipayMerchantLabels
        val explicit = values(lines, labels).filter(::isMerchant).distinct()
        if (explicit.size > 1) return Result(State.SETTLED, ambiguousMerchant = true, metadataValues = badValues)
        if (explicit.size == 1) return Result(State.SETTLED, explicit.single(), metadataValues = badValues)

        // WeChat detail pages may put a merchant title immediately above the first amount.
        // Require a settled read plus actual detail fields; Alipay never uses this WeChat fallback.
        val title = if (originPackage == WECHAT && fieldCount(lines, statusLabels + metadataLabels) >= 2) {
            val amountIndex = lines.indices.firstOrNull { i ->
                val money = lines[i]
                i in 1..5 && signedAmount.matches(money) &&
                    (money.contains('¥') || money.contains('￥') || money.contains('.') || money.startsWith('-') || money.startsWith('−'))
            }
            amountIndex?.let { i ->
                val beforeTitle = if (i >= 2) lines[i - 2].trimEnd(':', '：').trim() else ""
                lines[i - 1].takeIf { beforeTitle !in allLabels && it !in badValues && isMerchant(it) }
            }
        } else null
        return Result(State.SETTLED, title, metadataValues = badValues)
    }

    private fun fieldAt(lines: List<String>, i: Int, labels: List<String>): String? {
        val line = lines[i]
        for (label in labels) {
            if (!line.startsWith(label)) continue
            if (line == label) {
                return lines.getOrNull(i + 1)?.takeUnless { it.trimEnd(':', '：').trim() in allLabels }
            }
            val rest = line.drop(label.length)
            if (rest.firstOrNull()?.let { it == ':' || it == '：' || it.isWhitespace() } != true) continue
            val value = rest.trimStart(':', '：', ' ', '\t').trim()
            return value.takeIf(String::isNotEmpty)
                ?: lines.getOrNull(i + 1)?.takeUnless { it.trimEnd(':', '：').trim() in allLabels }
        }
        return null
    }

    private fun values(lines: List<String>, labels: List<String>): List<String> =
        lines.indices.mapNotNull { fieldAt(lines, it, labels) }

    private fun fieldCount(lines: List<String>, labels: List<String>): Int =
        lines.indices.count { fieldAt(lines, it, labels) != null }

    private fun isMerchant(value: String): Boolean =
        value.length in 2..56 && value.any(Char::isLetter) && value !in chrome &&
            value !in allLabels && value !in failed && value !in pending &&
            value !in settled && value !in refunded && !signedAmount.matches(value) &&
            value.none { it == ':' || it == '：' || it == '¥' || it == '￥' }
}
