package kapi.ledger.data

import kapi.core.auto.PaymentId
import kapi.core.io.TransferFingerprint

/** Weak similarities cannot override independent payment identities or account evidence. */
internal object LedgerDedupe {
    private val paymentKinds = setOf(
        PaymentId.Kind.WECHAT_TXN, PaymentId.Kind.ALIPAY_TXN, PaymentId.Kind.PDD_TXN,
    ).mapTo(mutableSetOf()) { it.name }
    private val authoritativeKinds = PaymentId.Kind.entries.filter { it.authoritative }.mapTo(mutableSetOf()) { it.name }
    private fun kind(key:String?):String? = key?.let { value -> value.substringBefore(':').takeIf { it.length + 1 < value.length } }

    fun walletKey(key:String?):String? = key?.takeIf { kind(it) in paymentKinds }

    fun identity(key:String?, raw:String?):String? =
        key?.takeIf { kind(it) == "BANK_TXN" } ?:
        walletKey(key) ?: walletKey(PaymentId.importIdentity(raw.orEmpty())) ?:
        key?.takeIf { kind(it) in authoritativeKinds } ?: PaymentId.importIdentity(raw.orEmpty())

    fun compatibleIdentity(first:String?, second:String?):Boolean =
        first == null || second == null || first == second

    fun compatibleAccount(first:String?, second:String?):Boolean =
        first == null || second == null || first == second ||
            kapi.core.auto.SubWallet.legacyPaymentWallet(first,second) ||
            kapi.core.auto.SubWallet.legacyPaymentWallet(second,first)

    // Retain the legacy default-ledger ID for existing Android/NAS records. Other
    // ledgers can import the same payment independently despite the global row PK.
    fun importRecordId(ledgerId:String, key:String, direction:String):String =
        TransferFingerprint.stableImportId(if (ledgerId == LedgerRepository.DEFAULT_LEDGER_ID) key else scoped(ledgerId,key), direction)

    fun cacheKey(ledgerId:String, key:String):String =
        if (ledgerId == LedgerRepository.DEFAULT_LEDGER_ID) key else scoped(ledgerId,key)

    fun bareCacheKey(key:String):String {
        if (!key.startsWith("ledger/")) return key
        val separator = key.indexOf(':',7)
        if (separator < 0) return key
        val length = key.substring(7,separator).toIntOrNull()?.takeIf { it in 1 until key.length-separator-1 } ?: return key
        val end = separator+1+length
        return if (key[end] == '/') key.substring(end+1) else key
    }

    private fun scoped(ledgerId:String,key:String):String = "ledger/${ledgerId.length}:$ledgerId/$key"
}
