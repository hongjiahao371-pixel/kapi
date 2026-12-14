package kapi.core.investment
import org.junit.Assert.*
import org.junit.Test

class InvestmentSectionsTest {
    @Test fun codesDistinguishStocksEtfsAndOffExchangeFunds() {
        for(symbol in listOf("SZ:002079","SH:601678","SH:688001","SZ:300001")) assertEquals(InvestmentSection.STOCK,InvestmentSections.kind(symbol))
        for(symbol in listOf("SH:561580","SH:512880","SH:530580","SH:588000","SH:520900","SZ:159915")) assertEquals(InvestmentSection.ETF,InvestmentSections.kind(symbol))
        assertEquals("SH",ExchangeInstrumentMatcher.codeMarket("530580"))
        // FUND means an off-exchange purchase even when the name contains ETF or a stock-like code.
        assertEquals(InvestmentSection.FUND,InvestmentSections.kind("FUND:000001"))
        for(symbol in listOf("SH:501018","SZ:161725","SZ:150001","SH:204001","SZ:131810","SH:002079","invalid")) assertEquals(InvestmentSection.OTHER,InvestmentSections.kind(symbol))
    }
    @Test fun groupSummaryHasNoCrossTypePrincipalAndMissingQuoteIsNotZero() {
        fun opening(code:String,market:String,cost:Long)=InvestmentTrade(code,"a",code,"asset",market,action="OPENING",quantity="10",cashMinor=cost,occurredAt=1)
        val trades=listOf(opening("002079","SZ",1000),opening("561580","SH",2000),opening("110022","FUND",3000))
        val quotes=listOf(Quote("SZ:002079","2"),Quote("SH:561580","3"),Quote("FUND:110022","4")).associateBy {it.symbol}
        val positions=Portfolio.positions(trades,quotes)
        val stocks=InvestmentSections.summary(positions.filter {InvestmentSections.kind(it.symbol)==InvestmentSection.STOCK})
        assertEquals(1000L,stocks.cost);assertEquals(2000L,stocks.value);assertEquals(1000L,stocks.unrealized)
        val etfs=InvestmentSections.summary(positions.filter {InvestmentSections.kind(it.symbol)==InvestmentSection.ETF})
        assertEquals(2000L,etfs.cost);assertEquals(3000L,etfs.value)
        val missing=InvestmentSections.summary(Portfolio.positions(trades,quotes-"SZ:002079"))
        assertNull(missing.value);assertNull(missing.unrealized);assertEquals(1,missing.missing)
        assertEquals(6000L,missing.cost)
    }
}
