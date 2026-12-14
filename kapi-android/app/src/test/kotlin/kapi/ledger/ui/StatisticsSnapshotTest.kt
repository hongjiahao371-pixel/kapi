package kapi.ledger.ui

import kapi.ledger.data.TxnEntity
import kapi.ledger.data.financeEntry
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class StatisticsSnapshotTest {
 private val zone=ZoneId.of("Asia/Shanghai")
 private fun at(date:String)=LocalDate.parse(date).atStartOfDay(zone).toInstant().toEpochMilli()
 @Test fun refundAcrossYearsReducesItsOwnPeriodAndOriginalCategory() {
  val old=TxnEntity("old","L1",1000,"EXPENSE","A1",categoryId="food",occurredAt=at("2025-12-31"))
  val refund=TxnEntity("r","L1",400,"INCOME","A1",occurredAt=at("2026-01-01"),refundOfId="old")
  val next=TxnEntity("new","L1",900,"EXPENSE","A1",categoryId="food",occurredAt=at("2026-01-02"))
  val originals=listOf(old,refund,next).associate {it.id to it.financeEntry()}
  val result=statisticsSnapshot(listOf(refund,next),originals)
  assertEquals(500L,result.totals.expense);assertEquals(0L,result.totals.income)
  assertEquals(listOf("food" to 500L),result.categories)
  assertEquals(listOf(500L)+List(11){0L},yearExpenseTrend(listOf(refund,next),originals,zone))
 }
 @Test fun orphanRefundAndTransfersDoNotInventNegativeExpenseInTrend() {
  val orphan=TxnEntity("r","L1",400,"INCOME","A1",occurredAt=at("2026-02-01"),refundOfId="missing")
  val transfer=TxnEntity("t","L1",999999,"EXPENSE","A1",occurredAt=at("2026-03-01"),toAccountId="A2")
  val rows=listOf(orphan,transfer);val originals=rows.associate {it.id to it.financeEntry()}
  assertEquals(List(12){0L},yearExpenseTrend(rows,originals,zone))
  val result=statisticsSnapshot(rows,originals);assertEquals(400L,result.totals.income)
  assertEquals(0L,result.totals.expense);assertTrue(result.categories.isEmpty())
 }
}
