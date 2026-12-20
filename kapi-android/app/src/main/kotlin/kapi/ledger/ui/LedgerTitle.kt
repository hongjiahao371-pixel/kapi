package kapi.ledger.ui

import kapi.core.auto.MerchantName
import kapi.ledger.data.TxnEntity

/** Display-only recovery of old captured navigation labels; never rewrites user data. */
internal fun ledgerTransactionTitle(row: TxnEntity, category: String?): String {
    val merchant = row.merchant?.trim()?.takeIf(String::isNotEmpty)
    val captured = row.externalKey?.let { it.startsWith("WECHAT_TXN:") || it.startsWith("ALIPAY_TXN:") } == true ||
        row.source in setOf("A11Y", "OCR", "LOCAL_FALLBACK", "LLM")
    if (captured && MerchantName.isInterfaceLabel(merchant)) {
        return recoveredBranch(row) ?: MerchantName.platformFromNote(row.note) ?: category?.takeIf(String::isNotBlank) ?: "未命名"
    }
    return merchant ?: row.note?.takeIf(String::isNotBlank) ?: category?.takeIf(String::isNotBlank) ?: "未命名"
}

internal fun recoveredBranch(row:TxnEntity):String? {
    if(row.direction!="EXPENSE" || row.toAccountId!=null || row.refundOfId!=null ||
        row.source !in setOf("A11Y","OCR","LOCAL_FALLBACK","LLM") ||
        !MerchantName.isDetailNavigationRow(row.merchant.orEmpty())) return null
    return MerchantName.branchFromNote(row.note)
}
