package kapi.core.investment
import org.junit.Test
import org.junit.Assert.*
import java.time.*

class InvestmentDividendTest {
    private fun at(s:String)=LocalDateTime.parse(s).atZone(Dividends.zone).toInstant().toEpochMilli()
    private val opening=InvestmentTrade("opening","a","561580","ETF","SH",action="OPENING",quantity="10000",cashMinor=1000000,occurredAt=at("2026-10-01T12:00:00"))
    private val plan=InvestmentDividend("plan","a","561580","ETF","SH","2026-10-16","2026-10-19","2026-10-21","10000",50000,entitlementConfirmed=true)
    private val before=at("2026-10-16T16:00:00");private val ex=at("2026-10-19T16:00:00");private val paidAt=at("2026-10-21T12:00:00")
    private fun quote(price:String,date:String)=mapOf(plan.symbol to Quote(plan.symbol,price,date))
    @Test fun exDateReceivableAndReceiptAreOneReturnNotTwo() {
        val old=Portfolio.positions(listOf(opening),quote("1","2026-10-16"),listOf(plan),before).single()
        assertEquals(0L,old.totalReturnMinor);assertEquals(0L,old.receivableDividendMinor)
        val pending=Portfolio.positions(listOf(opening),quote("0.95","2026-10-19"),listOf(plan),ex).single()
        assertEquals(-50000L,pending.unrealizedMinor);assertEquals(50000L,pending.receivableDividendMinor);assertEquals(0L,pending.totalReturnMinor)
        val paid=plan.copy(actualNetMinor=50000,receivedAt=paidAt)
        val result=Portfolio.positions(listOf(opening),quote("0.95","2026-10-21"),listOf(paid),paidAt).single()
        assertEquals(0L,result.receivableDividendMinor);assertEquals(50000L,result.paidDividendMinor);assertEquals(0L,result.totalReturnMinor);assertEquals(0L,result.cashDeltaMinor)
        assertEquals(0L,InvestmentSections.summary(listOf(result)).totalReturn)
    }
    @Test fun noCashMutationAndCalibrationAvoidsDoubleCredit() {
        val pending=investmentAccountValue(0,opening.occurredAt,listOf(opening),quote("0.95","2026-10-19"),listOf(plan),ex)
        assertEquals(0L,pending.cashMinor);assertEquals(1000000L,pending.totalMinor)
        val paid=plan.copy(actualNetMinor=50000,receivedAt=paidAt)
        val unreconciled=investmentAccountValue(0,opening.occurredAt,listOf(opening),quote("0.95","2026-10-21"),listOf(paid),paidAt)
        assertEquals(0L,unreconciled.cashMinor);assertEquals(50000L,unreconciled.unreconciledDividendMinor);assertNull(unreconciled.totalMinor)
        val calibrated=investmentAccountValue(50000,paidAt,listOf(opening),quote("0.95","2026-10-21"),listOf(paid),paidAt)
        assertEquals(50000L,calibrated.cashMinor);assertEquals(1000000L,calibrated.totalMinor);assertEquals(0L,calibrated.unreconciledDividendMinor)
    }
    @Test fun lockedEntitlementSurvivesLaterSaleAndNetAmountCorrection() {
        val sale=InvestmentTrade("sale","a","561580","ETF","SH",action="SELL",quantity="10000",cashMinor=950000,occurredAt=ex)
        val p=Portfolio.positions(listOf(opening,sale),emptyMap(),listOf(plan),ex).single()
        assertEquals("0",p.quantity);assertEquals(50000L,p.receivableDividendMinor);assertEquals(0L,p.totalReturnMinor)
        val paid=Portfolio.positions(listOf(opening,sale),emptyMap(),listOf(plan.copy(actualNetMinor=48000,receivedAt=paidAt)),paidAt).single()
        assertEquals(-2000L,paid.totalReturnMinor);assertEquals(950000L,paid.cashDeltaMinor)
    }
    @Test fun staleCumDividendQuoteCannotInflateReturnOrAssets() {
        val p=Portfolio.positions(listOf(opening),quote("1","2026-10-16"),listOf(plan),ex).single()
        assertTrue(p.dividendQuotePending);assertNull(p.totalReturnMinor)
        val account=investmentAccountValue(0,opening.occurredAt,listOf(opening),quote("1","2026-10-16"),listOf(plan),ex)
        assertNull(account.totalMinor);assertEquals(1,account.missingQuotes)
    }
    @Test fun unconfirmedPlanAndSnapshotAlreadyIncludedReturnAreNotAdded() {
        val p=Portfolio.positions(listOf(opening),quote("0.95","2026-10-19"),listOf(plan.copy(entitlementConfirmed=false)),ex).single()
        assertEquals(0L,p.receivableDividendMinor);assertEquals(-50000L,p.totalReturnMinor)
        val historical=plan.copy(exDate="2026-09-29",recordDate="2026-09-28",includedInOpening=true,receivedAt=paidAt,actualNetMinor=50000)
        val h=Portfolio.positions(listOf(opening),quote("1","2026-10-21"),listOf(historical),paidAt).single()
        assertEquals(0L,h.totalReturnMinor)
        assertTrue(runCatching {Portfolio.positions(listOf(opening),dividends=listOf(historical.copy(includedInOpening=false)))}.isFailure)
    }
    @Test fun legacyCashDividendAssociationAndDuplicateEventAreSafe() {
        val old=InvestmentTrade("cash","a","561580","ETF","SH",action="DIVIDEND",quantity="0",cashMinor=51000,feeMinor=1000,occurredAt=paidAt)
        val paid=plan.copy(actualNetMinor=50000,receivedAt=paidAt,legacyTradeId=old.id)
        val p=Portfolio.positions(listOf(opening,old),quote("0.95","2026-10-21"),listOf(paid),paidAt).single()
        assertEquals(50000L,p.realizedMinor);assertEquals(50000L,p.paidDividendMinor);assertEquals(0L,p.totalReturnMinor)
        val account=investmentAccountValue(0,opening.occurredAt,listOf(opening,old),quote("0.95","2026-10-21"),listOf(paid),paidAt)
        assertEquals(50000L,account.cashMinor);assertEquals(1000000L,account.totalMinor)
        assertTrue(runCatching {Portfolio.positions(listOf(opening,old),dividends=listOf(paid.copy(legacyTradeId=null)))}.isFailure)
        assertTrue(runCatching {Portfolio.positions(listOf(opening),dividends=listOf(plan,plan.copy(id="second",expectedNetMinor=60000)))}.isFailure)
    }
}
