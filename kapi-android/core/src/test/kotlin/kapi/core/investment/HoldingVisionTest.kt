package kapi.core.investment

import org.junit.Test
import org.junit.Assert.*

class HoldingVisionTest {
    private fun reply(fields:String)="""{"currency":"CNY","holdings":[{"name":"测试基金C",$fields}]}"""
    @Test fun missingCodesAndSharesStayMissingAndLocalArithmeticUsesOnlyHoldingProfit() {
        val p=HoldingVision.parse(reply("\"marketValue\":\"18.57\",\"holdingProfit\":\"4.27\",\"quantity\":null,\"code\":null")).single()
        assertNull(p.code);assertNull(p.quantity);assertEquals(1430L,p.costMinor);assertEquals(427L,p.holdingProfitMinor)
        assertTrue(p.costBasis.contains("估算"));assertTrue(p.warnings.any {it.contains("云端读取")})
    }
    @Test fun todayProfitAndNavCannotInventCostAndTruncatedNamesStayTruncated() {
        val p=HoldingVision.parse(reply("\"marketValue\":\"18.57\",\"yesterdayProfit\":\"4.27\",\"nav\":\"1.2\"")).single()
        assertNull(p.costMinor);assertNull(p.quantity)
        val cut=HoldingVision.parse("""{"currency":"CNY","holdings":[{"name":"国泰半导体ETF联…"}]}""").single()
        assertTrue(cut.name.endsWith("…"));assertNull(cut.code);assertTrue(cut.warnings.any {it.contains("截断")})
    }
    @Test fun explicitCostWinsAndConflictingUnitCostNeedsReview() {
        val p=HoldingVision.parse(reply("\"quantity\":\"1250.125\",\"totalCost\":\"1500.15\",\"unitCost\":\"1.2\",\"code\":\"110022\"")).single()
        assertEquals(150015L,p.costMinor);assertEquals("1.2",p.averageCost)
        assertNull(HoldingVision.parse(reply("\"quantity\":\"100\",\"totalCost\":\"100\",\"unitCost\":\"2\"")).single().costMinor)
    }
    @Test fun malformedForeignCurrencyAndAmbiguousNumericFieldsAreRejectedAtomically() {
        for(raw in listOf(reply("\"quantity\":100"),reply("\"quantity\":\"100份\""),reply("\"code\":\"1100221\""),reply("\"totalCost\":\"1e5\""),reply("\"quantity\":\"100\"").replace("CNY","USD")))
            assertTrue(raw,runCatching {HoldingVision.parse(raw)}.isFailure)
        assertTrue(HoldingVision.parse("""{"currency":"CNY","holdings":[]}""").isEmpty())
    }
    @Test fun fencedJsonAndNegativeGainUseExactDecimalMath() {
        val p=HoldingVision.parse("```json\n"+reply("\"marketValue\":\"582.59\",\"holdingProfit\":\"-74.75\"")+"\n```").single()
        assertEquals(65734L,p.costMinor)
    }
    @Test fun listReadsFullWidthGroupedAmountsAndUnicodeMinusWithoutUsingYesterdayProfit() {
        fun l(s:String,x:Int,y:Int,w:Int=100)=HoldingScreenshotParser.Line(s,x,y,x+w,y+20)
        val lines=listOf(l("金额 / 昨日收益",300,100,140),l("持有收益/率",550,100,140),l("测试混合基金C",20,200,210),l("１,２３４.５６",330,200,110),l("−１２.３４",610,200,100),l("−0.01",330,230),l("−1%",610,230))
        val p=HoldingScreenshotParser.parse("列表",lines).single()
        assertEquals(123456L,p.marketValueMinor);assertEquals(-1234L,p.holdingProfitMinor);assertEquals(124690L,p.costMinor)
    }
    @Test fun exchangeCloudUsesVisibleUnitCostBeforeProfitAndExcludesClosedRows() {
        val p=HoldingVision.parse(reply("\"market\":\"EXCHANGE\",\"quantity\":\"100\",\"unitCost\":\"2.468\",\"currentPrice\":\"2.345\",\"marketValue\":\"234.50\",\"holdingProfit\":\"-12.34\"")).single()
        assertEquals("EXCHANGE",p.market);assertEquals("100",p.quantity);assertEquals(24680L,p.costMinor);assertEquals("2.345",p.currentPrice)
        val closed=HoldingVision.parse(reply("\"market\":\"EXCHANGE\",\"quantity\":\"0\",\"marketValue\":\"0\",\"holdingProfit\":\"-20\"")).single()
        assertFalse(closed.importable);assertNull(closed.costMinor)
        assertFalse(PublicQuoteParser.fresh(Quote("SH:561580","1.2","2026-10-01","截图报价（用户核对）",System.currentTimeMillis())))
    }
}
