package kapi.core.investment
import org.junit.Test
import org.junit.Assert.*
class InvestmentAccountValueTest {
    private fun opening(account:String="a",code:String="110022")=InvestmentTrade("opening-$account-$code",account,code,"基金","FUND",action="OPENING",quantity="10",cashMinor=1000,occurredAt=1)
    private val quote=mapOf("FUND:110022" to Quote("FUND:110022","1.2345","2026-10-12"))
    @Test fun unknownCashShowsHoldingsWithoutFabricatingTotal() {
        val v=investmentAccountValue(null,null,listOf(opening()),quote)
        assertEquals(1235L,v.knownHoldingsMinor);assertNull(v.cashMinor);assertNull(v.totalMinor);assertEquals(0,v.missingQuotes)
    }
    @Test fun calibratedZeroCashIncludesHoldingsExactlyOnce() {
        val v=investmentAccountValue(0,10,listOf(opening()),quote)
        assertEquals(1235L,v.totalMinor);assertEquals(0L,v.cashMinor)
        assertEquals(1335L,investmentAccountValue(100,10,listOf(opening()),quote).totalMinor)
    }
    @Test fun partialQuotesRemainPartialAndClosedPositionsNeedNoQuote() {
        val v=investmentAccountValue(100,10,listOf(opening(),opening(code="000001")),quote)
        assertEquals(1235L,v.knownHoldingsMinor);assertEquals(1,v.missingQuotes);assertNull(v.totalMinor)
        val sell=InvestmentTrade("sell","a","110022","基金","FUND",action="SELL",quantity="10",cashMinor=1200,occurredAt=2)
        val closed=investmentAccountValue(100,10,listOf(opening(),sell),emptyMap())
        assertEquals(100L,closed.totalMinor);assertEquals(0,closed.missingQuotes)
    }
    @Test fun cashFlowsOnlyAfterCalibrationWithoutAddingPurchaseCostToValue() {
        val buy=InvestmentTrade("buy","a","110022","基金","FUND",action="BUY",quantity="2",cashMinor=200,feeMinor=5,occurredAt=20)
        val dividend=InvestmentTrade("div","a","110022","基金","FUND",action="DIVIDEND",quantity="0",cashMinor=50,occurredAt=30)
        val v=investmentAccountValue(1000,10,listOf(opening(),buy,dividend),quote)
        assertEquals(845L,v.cashMinor);assertEquals(1481L,v.knownHoldingsMinor);assertEquals(2326L,v.totalMinor)
        assertEquals(1000L,investmentAccountValue(1000,40,listOf(opening(),buy,dividend),quote).cashMinor)
    }
}
