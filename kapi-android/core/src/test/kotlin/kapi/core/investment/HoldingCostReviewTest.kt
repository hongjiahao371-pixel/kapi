package kapi.core.investment
import org.junit.Assert.*
import org.junit.Test
class HoldingCostReviewTest {
    private fun result(choice:String,fee:Long=0,base:Long=48650)=HoldingCostReview.resolve(base,40800,-8350,choice,fee,"截图成本价 0.973 × 500")
    @Test fun uncertainDifferenceNeverBecomesFeeWithoutDecision() {
        assertTrue(HoldingCostReview.needsReview(48650,40800,-8350))
        assertTrue(runCatching{result("")}.isFailure)
        assertEquals(48650L,result(HoldingCostReview.KEEP).costMinor)
        assertEquals(49150L,result(HoldingCostReview.BROKER).costMinor)
        assertTrue(result(HoldingCostReview.BROKER).note.contains("不另加手续费"))
    }
    @Test fun explicitFeeIsInOpeningCostOnceNotAnotherCashFlow() {
        val reviewed=result(HoldingCostReview.KEEP,500)
        assertEquals(49150L,reviewed.costMinor)
        repeat(5){assertEquals(reviewed,result(HoldingCostReview.KEEP,500))}
        val trade=InvestmentTrade("o","a","159770","测试","SZ",action="OPENING",quantity="500",cashMinor=reviewed.costMinor,occurredAt=1,costNote=reviewed.note)
        val position=Portfolio.positions(listOf(trade),mapOf("SZ:159770" to Quote("SZ:159770","0.816","2026-10-19","test",1))).single()
        assertEquals(-8350L,position.unrealizedMinor);assertEquals(0L,trade.feeMinor)
        assertTrue(runCatching{Portfolio.positions(listOf(trade,trade.copy(id="another")))}.isFailure)
    }
    @Test fun brokerBasisCannotAlsoAddSameFee() {assertTrue(runCatching{result(HoldingCostReview.BROKER,500)}.isFailure)}
    @Test fun negativeInvalidOrOversizeAmountsNeedCorrection() {
        assertTrue(runCatching{result(HoldingCostReview.KEEP,-1)}.isFailure)
        assertTrue(runCatching{result(HoldingCostReview.KEEP,99_999_999_999)}.isFailure)
        assertNull(HoldingCostReview.impliedCost(100,200))
        assertNull(HoldingCostReview.impliedCost(40800,Long.MIN_VALUE))
        assertTrue(runCatching{HoldingCostReview.resolve(100,100,200,HoldingCostReview.BROKER,basis="")}.isFailure)
    }
    @Test fun feesAlreadyIncludedAndManualCostAreRetained() {
        assertFalse(HoldingCostReview.needsReview(49150,40800,-8350))
        assertEquals(49150L,result(HoldingCostReview.KEEP,base=49150).costMinor)
        assertEquals(49000L,result(HoldingCostReview.KEEP,base=49000).costMinor)
        assertFalse(HoldingCostReview.needsReview(49149,40800,-8350))
        assertEquals(0L,HoldingCostReview.resolve(0,null,null,HoldingCostReview.KEEP,basis="赠与").costMinor)
    }
}
