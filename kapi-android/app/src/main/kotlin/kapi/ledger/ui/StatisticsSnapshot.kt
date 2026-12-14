package kapi.ledger.ui

import kapi.core.finance.Entry
import kapi.core.finance.Finance
import kapi.core.finance.Totals
import kapi.ledger.data.TxnEntity
import kapi.ledger.data.financeEntry
import java.time.Instant
import java.time.ZoneId

internal data class StatisticsSnapshot(val totals: Totals, val categories: List<Pair<String?, Long>>)

/** Reuse one original-entry index and calculate only the visible period. */
internal fun statisticsSnapshot(rows: List<TxnEntity>, originals: Map<String, Entry>): StatisticsSnapshot {
    val entries = rows.map { it.financeEntry() }
    return StatisticsSnapshot(Finance.totals(entries, originals),
        Finance.byCategory(entries, originals).filterValues { it > 0 }.toList().sortedByDescending { it.second })
}

internal fun yearExpenseTrend(rows: List<TxnEntity>, originals: Map<String, Entry>, zone: ZoneId): List<Long> {
    val months = rows.groupBy { Instant.ofEpochMilli(it.occurredAt).atZone(zone).monthValue }
    return (1..12).map { month -> Finance.totals(months[month].orEmpty().map { it.financeEntry() }, originals).expense }
}
