package kapi.ledger.data

import kapi.core.finance.Entry
import kapi.core.finance.Finance

fun TxnEntity.financeEntry() = Entry(id, amountMinor, direction, accountId, occurredAt, categoryId, toAccountId, refundOfId, deleted, excludeFromBudget)
fun List<TxnEntity>.netTotals(all: List<TxnEntity> = this) = Finance.totals(map { it.financeEntry() }, all.associate { it.id to it.financeEntry() })
fun List<TxnEntity>.netByCategory(all: List<TxnEntity> = this) = Finance.byCategory(map { it.financeEntry() }, all.associate { it.id to it.financeEntry() })

fun List<TxnEntity>.budgetEntries(all:List<TxnEntity> = this):List<TxnEntity> {
    val ids=Finance.budgetEntries(map {it.financeEntry()},all.associate {it.id to it.financeEntry()}).map {it.id}.toSet()
    return filter {it.id in ids}
}
