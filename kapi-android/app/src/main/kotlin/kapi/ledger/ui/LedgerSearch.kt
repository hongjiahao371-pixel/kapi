package kapi.ledger.ui

import kapi.ledger.data.TxnEntity

/** Shared read-side matching for the monthly ledger and the existing reconciliation page. */
internal object LedgerSearch {
    fun matchesText(row: TxnEntity, prefix: String, category: String?, account: String?): Boolean {
        val query = prefix.trim()
        return query.isEmpty() || listOfNotNull(row.merchant, row.note, category, account)
            .joinToString(" ").contains(query, ignoreCase = true)
    }

    enum class Kind(val title: String) {
        ALL("全部"), EXPENSE("支出"), INCOME("收入"), REFUND("退款"), TRANSFER("划转"), UNCATEGORIZED("未分类");

        fun matches(row: TxnEntity, category: String?): Boolean = when (this) {
            ALL -> true
            EXPENSE -> row.direction == "EXPENSE" && row.toAccountId == null
            INCOME -> row.direction == "INCOME" && row.refundOfId == null && row.toAccountId == null
            REFUND -> row.refundOfId != null
            TRANSFER -> row.toAccountId != null
            UNCATEGORIZED -> category == null && row.toAccountId == null
        }
    }
}
