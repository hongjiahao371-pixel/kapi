package kapi.core.investment
import org.junit.Test
import org.junit.Assert.*
class PortfolioTest {
    private fun trade(id:String,action:String,q:String,cash:Long,fee:Long=0,at:Long=1)=InvestmentTrade(id,"acct","110022","测试基金","FUND",action=action,quantity=q,cashMinor=cash,feeMinor=fee,occurredAt=at)
    @Test fun exactFractionalUnitsFeesSalesDividendsAndSplits() {
        val ts=listOf(trade("a","BUY","100.29",10000,29),trade("b","BUY","99.71",20000,0,2),trade("c","SELL","50",10000,100,3),trade("d","DIVIDEND","0",100,0,4),trade("e","SPLIT","150",0,0,5))
        val p=Portfolio.positions(ts,mapOf("FUND:110022" to Quote("FUND:110022","2.761","2026-10-08","fixture"))).single()
        assertEquals("300",p.quantity);assertEquals(22522L,p.costMinor);assertEquals(2493L,p.realizedMinor);assertEquals(-20029L,p.cashDeltaMinor)
        assertEquals(82830L,p.valueMinor);assertEquals(60308L,p.unrealizedMinor)
    }
    @Test fun completeSaleRemovesAllCostWithoutRoundingResidue() {
        val p=Portfolio.positions(listOf(trade("a","BUY","3",100,1),trade("b","SELL","1",40,0,2),trade("c","SELL","2",80,0,3))).single()
        assertEquals("0",p.quantity);assertEquals(0L,p.costMinor);assertEquals(19L,p.realizedMinor);assertNull(p.valueMinor)
    }
    @Test fun oversellingAndMalformedSharesAreRejected() {
        assertTrue(runCatching { Portfolio.positions(listOf(trade("a","BUY","1",1),trade("b","SELL","2",2,at=2))) }.isFailure)
        assertTrue(runCatching { Portfolio.quantity("NaN") }.isFailure);assertTrue(runCatching { Portfolio.quantity("1e10") }.isFailure)
    }
    @Test fun noQuoteNeverMeansZeroValue() { assertNull(Portfolio.positions(listOf(trade("a","BUY","1",100))).single().valueMinor) }
    @Test fun openingSnapshotDoesNotDeductCashAndLaterSaleAllocatesCost() {
        val opening=trade("a","OPENING","100",10000)
        val p=Portfolio.positions(listOf(opening,trade("b","SELL","20",3000,at=2))).single()
        assertEquals("80",p.quantity);assertEquals(8000L,p.costMinor)
        assertEquals(1000L,p.realizedMinor);assertEquals(3000L,p.cashDeltaMinor)
        assertEquals(21000L,investmentEquity(5000,0,listOf(opening),mapOf("FUND:110022" to Quote("FUND:110022","1.6"))))
    }
    @Test fun duplicateOpeningOrEarlierTradesAreRejected() {
        assertTrue(runCatching { Portfolio.positions(listOf(trade("a","OPENING","100",10000),trade("b","OPENING","100",10000,at=2))) }.isFailure)
        assertTrue(runCatching { Portfolio.positions(listOf(trade("a","BUY","100",10000),trade("b","OPENING","100",10000,at=2))) }.isFailure)
    }
    @Test fun zeroCostOpeningAndMissingQuotePreserveValueUnknown() {
        val p=Portfolio.positions(listOf(trade("a","OPENING","100",0))).single()
        assertEquals(0L,p.costMinor);assertEquals(0L,p.cashDeltaMinor);assertNull(p.valueMinor)
    }
}
