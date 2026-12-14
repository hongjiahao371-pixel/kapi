package kapi.core.investment

import org.junit.Assert.*
import org.junit.Test

class HoldingBatchTest {
    private fun holding(code:String?="600001",name:String="测试科技",q:String="100",cost:Long=10000,market:String="SH")=
        HoldingScreenshotParser.Candidate(name,code,q,cost,"截图成本",12000,emptyList(),2000,market,"1.2","100")
    @Test fun overlapKeepsOneSnapshotAndDoesNotSum() {
        val a=holding();val b=holding("600002","另一科技")
        val g=HoldingBatch.groups(listOf(HoldingBatch.Source(1,listOf(a,b)),HoldingBatch.Source(2,listOf(a.copy(quantity="100.0")))))
        assertEquals(2,g.size);assertFalse(g.first().requiresChoice)
        val rows=HoldingBatch.resolve(g,emptyMap());assertEquals(2,rows.size)
        assertEquals("100",rows.first().quantity);assertEquals(10000L,rows.first().costMinor)
        assertTrue(rows.first().warnings.any {it.contains("截图1、2")})
    }
    @Test fun conflictingCodeCannotPassWithoutChoice() {
        val g=HoldingBatch.groups(listOf(HoldingBatch.Source(1,listOf(holding())),HoldingBatch.Source(2,listOf(holding(q="200",cost=20000)))))
        assertTrue(g.single().requiresChoice)
        assertTrue(runCatching {HoldingBatch.resolve(g,emptyMap())}.isFailure)
        assertTrue(runCatching {HoldingBatch.resolve(g,mapOf(0 to -1))}.isFailure)
        assertEquals("200",HoldingBatch.resolve(g,mapOf(0 to 1)).single().quantity)
    }
    @Test fun uncertainNamesNeedConfirmationAndCanBeDifferentAssets() {
        val a=holding(code=null,market="EXCHANGE")
        val g=HoldingBatch.groups(listOf(HoldingBatch.Source(1,listOf(a)),HoldingBatch.Source(2,listOf(a))))
        assertTrue(g.single().requiresChoice);assertTrue(g.single().nameOnly)
        assertEquals(1,HoldingBatch.resolve(g,mapOf(0 to 0)).size)
        assertEquals(2,HoldingBatch.resolve(g,mapOf(0 to -1)).size)
    }
    @Test fun distinctCodesAndMarketsAreNotMergedByName() {
        val g=HoldingBatch.groups(listOf(HoldingBatch.Source(1,listOf(holding(),holding("600002"),holding("600001",market="FUND")))))
        assertEquals(3,g.size)
    }
    @Test fun missingCodeCanJoinUniqueNameButMustBeConfirmed() {
        val g=HoldingBatch.groups(listOf(HoldingBatch.Source(1,listOf(holding())),HoldingBatch.Source(2,listOf(holding(code=null,market="EXCHANGE")))))
        assertEquals(1,g.size);assertTrue(g.single().requiresChoice)
    }
    @Test fun priceChangeAndTooManyImagesAreNotSilentlyIgnored() {
        val a=holding();val g=HoldingBatch.groups(listOf(HoldingBatch.Source(1,listOf(a)),HoldingBatch.Source(2,listOf(a.copy(currentPrice="1.3")))))
        assertTrue(g.single().requiresChoice)
        assertTrue(runCatching {HoldingBatch.groups((1..11).map {HoldingBatch.Source(it,listOf(a))})}.isFailure)
    }
}
