package kapi.ledger.ui

import kapi.core.llm.Money

/** Presentation only. Never use grouped text when parsing or persisting ledger values. */
internal fun ledgerGroupedYuan(minor: Long): String {
    val canonical = Money.toYuanDisplay(minor)
    val digits = canonical.removePrefix("-")
    val whole = digits.substringBefore('.').reversed().chunked(3).joinToString(",").reversed()
    val signed = if (minor < 0) "−" + whole else whole
    return signed + "." + digits.substringAfter('.')
}

internal fun ledgerCurrencyAmount(minor: Long): String = "¥\u202F" + ledgerGroupedYuan(minor)
