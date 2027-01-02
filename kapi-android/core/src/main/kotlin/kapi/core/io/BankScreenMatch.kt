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
    // One vocabulary for bank screens, wallet receipts and named ledger accounts.
    // Canonical names agree with BankReceipt. Never fuzzy-match a bank or a digit.
    private val aliases = buildMap<String, String> {
        fun bank(name: String, vararg variants: String) {
            put(name, name)
            variants.forEach { put(it, name) }
        }
        bank("工商银行", "中国工商银行", "工行")
        bank("建设银行", "中国建设银行", "建行")
        bank("农业银行", "中国农业银行", "农行")
        bank("中国银行", "中行")
        bank("交通银行", "交行")
        bank("招商银行", "招行")
        bank("邮储银行", "中国邮政储蓄银行", "邮政储蓄银行", "邮储", "邮政储蓄")
        bank("中信银行", "中信")
        bank("兴业银行", "兴业")
        bank("光大银行", "中国光大银行", "光大")
        bank("平安银行", "平安")
        bank("民生银行", "中国民生银行", "民生")
        bank("浦发银行", "上海浦东发展银行", "浦发")
        bank("广发银行", "广东发展银行", "广发")
        bank("华夏银行", "华夏")
        bank("浙商银行", "浙商")
        bank("渤海银行", "渤海")
        bank("恒丰银行", "恒丰")
    }
    private val fullName = Regex("""[一-鿿]{2,14}银行""")
    private val nameTokens = Regex("""[一-鿿]+""")
    private val cardSuffix = Regex("""(?:借记卡|储蓄卡|信用卡|贷记卡|工资卡|一卡通|一类卡|二类卡|银行卡|卡|尾号)+$""")
    private val tailDigits = Regex("""(?<!\d)\d{4}(?!\d)""")
    private val generic = setOf("商户", "未知商户", "付款", "支出", "消费", "收入", "收款", "交易", "交易对方", "快捷支付", "支付", "转账", "扣款", "退款")
    private val routePrefix = Regex("""^(?:微信|支付宝|财付通|云闪付)(?:快捷)?(?:支付)?""")
    private val punctuation = Regex("""[\s\p{P}\p{S}]""")

    fun knownIssuer(label: String): String? = aliases[label.filterNot(Char::isWhitespace)]

    /** Only an entire bank name is acceptable here. Preserve unlisted full names
     * verbatim, so that two different regional banks never share a generic alias. */
    fun exactIssuer(label: String): String? {
        val name = label.filterNot(Char::isWhitespace)
        return aliases[name] ?: name.takeIf {
            fullName.matches(it) && "银行" !in it.dropLast(2)
        }
    }

    fun issuer(label: String): String? = nameTokens.findAll(label).mapNotNull {
        val token = it.value
        exactIssuer(token) ?: exactIssuer(token.replace(cardSuffix, "")) ?: exactIssuer(token.removeSuffix("卡"))
    }.distinct().singleOrNull()

    private fun credit(label: String) = "信用卡" in label || "贷记卡" in label
    private fun debit(label: String) = "储蓄卡" in label || "借记卡" in label
    fun cardKind(label: String): String? = when {
        credit(label) == debit(label) -> null
        credit(label) -> "CREDIT"
        else -> "DEBIT"
    }
    fun compatibleKind(label: String, kind: String): Boolean = when (kind) {
        "CREDIT" -> !debit(label)
        "DEBIT" -> !credit(label)
        else -> false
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
        val ca = cardKind(aa)
        val cb = cardKind(ab)
        if (ta != null && tb != null && ta != tb || ia != null && ib != null && ia != ib ||
            ca != null && cb != null && ca != cb) return false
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
