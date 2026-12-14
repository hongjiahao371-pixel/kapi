package kapi.core.investment
import org.junit.Test
import org.junit.Assert.*
import java.time.Instant

class PublicQuoteParserTest {
    private val now=Instant.parse("2026-10-13T06:00:00Z").toEpochMilli()
    @Test fun unsortedFundPointsPreserveEightDecimalsAndShanghaiDate() {
        val q=PublicQuoteParser.fund("FUND:017745","var Data_netWorthTrend = [{\"x\":1791806400000,\"y\":1.23456789},{\"x\":1791720000000,\"y\":9}];",now)
        assertEquals("1.23456789",q.price);assertEquals("2026-10-12",q.date)
    }
    @Test fun rejectsFutureAndNonpositiveFundPrices() {
        for(raw in listOf("[{\"x\":1891806400000,\"y\":1}]","[{\"x\":1791806400000,\"y\":0}]")) {
            assertTrue(runCatching {PublicQuoteParser.fund("FUND:017745","var Data_netWorthTrend = $raw;",now)}.isFailure)
        }
    }
    @Test fun retainsOldPriceOnFailureAndOlderResult() {
        val old=Quote("FUND:017745","1.2","2026-10-12","手动报价",1)
        assertEquals(old.price,PublicQuoteParser.retain(old,Quote(old.symbol,error="网络失败"),now).price)
        assertNotNull(PublicQuoteParser.retain(old,old.copy(date="2026-10-11"),now).error)
        assertEquals("1.3",PublicQuoteParser.retain(old,old.copy(price="1.3"),now).price)
    }
    @Test fun freshCacheRequiresValidSuccessfulAutomaticQuote() {
        val q=Quote("FUND:017745","1.2","2026-10-12","天天基金公开净值",now-1000)
        assertTrue(PublicQuoteParser.fresh(q,now));assertFalse(PublicQuoteParser.fresh(q.copy(fetchedAt=now-900000),now))
        assertFalse(PublicQuoteParser.fresh(q.copy(error="失败"),now));assertFalse(PublicQuoteParser.fresh(q.copy(source="手动报价"),now))
    }
    @Test fun stockUsesOnlyCompletedUnadjustedSessions() {
        val raw="""{"code":0,"data":{"sh600519":{"day":[["2026-10-12","1","123.4567"],["2026-10-13","1","999"]],"qfqday":[["2026-10-13","1","666"]]}}}"""
        assertEquals("123.4567",PublicQuoteParser.stock("SH:600519",raw,true,now).price)
        assertEquals("999",PublicQuoteParser.stock("SH:600519",raw,true,now+2*3600000).price)
        assertTrue(runCatching {PublicQuoteParser.stock("SZ:000001",raw,true,now)}.isFailure)
    }
    @Test fun malformedSymbolAndDateFailWithoutUsingFakeZero() {
        assertFalse(PublicQuoteParser.validSymbol("FUND:1/../"))
        assertTrue(runCatching {PublicQuoteParser.validate(Quote("FUND:017745","1.2","2026-02-30"),now)}.isFailure)
    }
}
