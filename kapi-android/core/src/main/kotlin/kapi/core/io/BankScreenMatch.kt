package kapi.core.io

import kapi.core.auto.AutoBook
import kapi.core.auto.SubWallet
import kapi.core.llm.CurrencyConversion

/**
 * Evidence for review only. A bank's posting reference is not a wallet payment
 * ID. Never promote a nearby purchase, even on the same card, to an exact match.
 */
object BankScreenMatch {
    const val SOURCE = "BANK_SCREEN"
    // User-chosen classification and bank provenance are independent. A bank receipt
    // without a serial must still be compared with wallet and file evidence after edits.
    const val MANUAL = "BANK_SCREEN_MANUAL"
    fun isSource(source:String?) = source==SOURCE || source==MANUAL
    const val PREFIX = "BANK_TXN:"
    private val aliases = mapOf(
        "工商银行" to "工行", "建设银行" to "建行", "中国银行" to "中行",
        "农业银行" to "农行", "招商银行" to "招行", "交通银行" to "交行",
        "邮储银行" to "邮政储蓄银行", "中信银行" to "中信银行", "兴业银行" to "兴业银行",
        "光大银行" to "光大银行", "平安银行" to "平安银行",
    )
    private val tailDigits = Regex("""(?<!\d)\d{4}(?!\d)""")
    private val generic = setOf("商户", "未知商户", "付款", "支出", "消费", "收入", "收款", "交易", "交易对方", "快捷支付", "支付", "转账", "扣款", "退款")
    private val routePrefix = Regex("""^(?:微信|支付宝|财付通|云闪付)(?:快捷)?(?:支付)?""")
    private val punctuation = Regex("""[\s\p{P}\p{S}]""")

    fun issuer(label: String): String? = aliases.keys.singleOrNull {
        label.contains(it) || label.contains(aliases.getValue(it))
    }
    fun tail(label: String): String? = tailDigits.findAll(label).singleOrNull()?.value
    fun screen(r: TransferRow) = isSource(r.source) || r.externalKey?.startsWith(PREFIX) == true
    private fun statement(r: TransferRow) = r.source == SmartBillParser.SOURCE_BANK_TABLE || r.source == BankPdfTable.SOURCE

    private fun wallet(r: TransferRow): String? = when {
        r.externalKey?.startsWith("WECHAT_TXN:") == true -> "WX"
        r.externalKey?.startsWith("ALIPAY_TXN:") == true -> "ALI"
        r.source == BankBillParser.SOURCE_WECHAT -> "WX"
        r.source == BankBillParser.SOURCE_ALIPAY -> "ALI"
        r.source == "UNIONPAY_SCREEN" -> "UNION"
        screen(r) || statement(r) -> {
            val text = r.note.orEmpty() + " " + r.merchant.orEmpty()
            listOfNotNull(
                "WX".takeIf { "微信" in text || "财付通" in text },
                "ALI".takeIf { "支付宝" in text },
                "UNION".takeIf { "云闪付" in text },
            ).singleOrNull()
        }
        else -> when (SubWallet.platformAccount(r.account)) {
            "A4" -> "WX"
            "A3" -> "ALI"
            else -> null
        }
    }

    private fun shop(r: TransferRow) = r.merchant.orEmpty().lowercase()
        .replace(punctuation, "").replace(routePrefix, "").takeIf { it.length >= 2 && it !in generic }

    // A confirmed ¥ amount can carry an IDENTIFIED CNY receipt even though no
    // exchange took place. Recheck the original amount, rate and stored cents
    // before considering it as weak evidence. Never compare converted FX totals.
    fun isCny(amountMinor: Long, conversionJson: String?): Boolean {
        if (conversionJson == null) return true
        val conversion = CurrencyConversion.decode(conversionJson) ?: return false
        return conversion.currency == "CNY" && runCatching { conversion.validate(amountMinor) }.isSuccess
    }

    fun possible(a: TransferRow, b: TransferRow): Boolean {
        if (!screen(a) && !screen(b)) return false
        if (a.amountMinor <= 0 || a.amountMinor != b.amountMinor || a.direction != b.direction ||
            (a.direction != "EXPENSE" && a.direction != "INCOME") ||
            a.toAccount != null || b.toAccount != null ||
            !isCny(a.amountMinor, a.currencyConversionJson) || !isCny(b.amountMinor, b.currencyConversionJson)) return false
        val ka = a.externalKey
        val kb = b.externalKey
        if (!ka.isNullOrBlank() && !kb.isNullOrBlank()) {
            if (ka == kb && (ka.startsWith(PREFIX) || ka.startsWith("WECHAT_TXN:") || ka.startsWith("ALIPAY_TXN:"))) return true
            if (ka.substringBefore(':') == kb.substringBefore(':') && ka != kb) return false
        }
        if (a.occurredAt <= 0 || b.occurredAt <= 0 ||
            kotlin.math.abs(a.occurredAt - b.occurredAt) > AutoBook.CROSS_SOURCE_WINDOW_MS ||
            a.timeEvidence?.requiresReview == true || b.timeEvidence?.requiresReview == true) return false
        val wa = wallet(a)
        val wb = wallet(b)
        if (wa != null && wb != null && wa != wb) return false
        val aa = a.account.orEmpty()
        val ab = b.account.orEmpty()
        val ta = tail(aa)
        val tb = tail(ab)
        val ia = issuer(aa)
        val ib = issuer(ab)
        if (ta != null && tb != null && ta != tb || ia != null && ib != null && ia != ib) return false
        val sameCard = ta != null && ta == tb && ia != null && ia == ib
        val sameChannel = wa != null && wa == wb
        val sameSecond = a.occurredAt / 1000 == b.occurredAt / 1000 &&
            a.timeEvidence?.precision == "SECOND" && b.timeEvidence?.precision == "SECOND"
        val am = shop(a)
        val bm = shop(b)
        val sameMerchant = am != null && bm != null && (am == bm ||
            minOf(am.length, bm.length) >= 4 && (am.contains(bm) || bm.contains(am)))
        return sameMerchant || sameCard || sameChannel && (sameSecond || ta != null && ta == tb)
    }
}
