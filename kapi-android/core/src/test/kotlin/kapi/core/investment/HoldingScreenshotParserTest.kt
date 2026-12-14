package kapi.core.investment

import org.junit.Test
import org.junit.Assert.*

class HoldingScreenshotParserTest {
    private fun parse(fields:String)=HoldingScreenshotParser.parse("测试混合基金A (110022)\n$fields").single()
    @Test fun exactCostAndFractionalSharesGiveAverageCost() {
        val p=parse("持有份额 1,250.125\n持仓成本 ￥1,500.15\n最新净值 1.9999")
        assertEquals("110022",p.code);assertEquals("1250.125",p.quantity);assertEquals(150015L,p.costMinor)
        assertEquals("1.2",p.averageCost);assertEquals("截图持仓成本",p.costBasis)
    }
    @Test fun costPriceMultipliesSharesWithoutFloatingPoint() {
        val p=parse("持有份额\n100.29份\n成本净值\n1.0029")
        assertEquals(10058L,p.costMinor);assertTrue(p.costBasis.contains("单价"))
    }
    @Test fun negativeFloatingProfitIncreasesCostButIsExplicitlyAnEstimate() {
        val p=parse("持仓份额 1000\n持仓市值 900.00\n持仓盈亏 -100.00")
        assertEquals(100000L,p.costMinor);assertEquals("1",p.averageCost)
        assertTrue(p.costBasis.startsWith("估算"));assertTrue(p.warnings.any { it.contains("分红") })
    }
    @Test fun cumulativeProfitTodayProfitAndLatestNavNeverInventPurchaseCost() {
        val p=parse("持仓份额 1000\n持有金额 900\n累计收益 200\n今日收益 +10\n收益率 10%\n最新净值 0.9")
        assertNull(p.costMinor);assertNull(p.averageCost)
    }
    @Test fun multipleFundsKeepFieldsSeparate() {
        val p=HoldingScreenshotParser.parse("我的基金\n测试债券基金A (110022)\n持有份额 100\n持仓成本 120\n测试指数基金C (005827)\n持有份额 200\n成本单价 1.5")
        assertEquals(2,p.size);assertEquals(listOf("110022","005827"),p.map { it.code })
        assertEquals(listOf(12000L,30000L),p.map { it.costMinor })
    }
    @Test fun summaryAmountIsNotSharesAndMissingCodeIsNotGuessed() {
        val p=HoldingScreenshotParser.parse("测试混合基金A\n持有金额 1234.56\n累计收益 456.78").single()
        assertNull(p.code);assertNull(p.quantity);assertNull(p.costMinor)
    }
    @Test fun conflictingCostsAreNotSilentlyChosen() {
        val p=parse("持有份额 100\n持仓成本 100\n成本净值 2.0")
        assertNull(p.costMinor);assertTrue(p.warnings.any {it.contains("不一致")})
    }
    @Test fun invalidGroupingAndCurrencyAndZeroUnitsNeedCorrection() {
        assertNull(parse("持仓份额 0\n持仓成本 1,23").quantity)
        assertTrue(runCatching { parse("持仓份额 100\n持仓成本 USD100") }.isFailure)
        assertNull(parse("持仓份额 100\n持仓成本 -1").costMinor)
    }
    @Test fun splitLabelValuesFullWidthDigitsAndTenThousandsAreSupported() {
        val p=parse("持有份额：１.５万份\n成本金额\n￥18,000.00")
        assertEquals("15000",p.quantity);assertEquals(1800000L,p.costMinor)
    }
    @Test fun inconsistentOrAmbiguousColumnRowsStayMissing() {
        assertNull(parse("持有份额 成本金额\n100 120").quantity)
        assertNull(parse("持有份额 100\n持有份额 120\n持仓成本 100").quantity)
    }
    @Test fun foreignCurrencyAndExcessFundsAreRejectedRatherThanSilentlyTruncated() {
        assertTrue(runCatching {parse("币种 USD\n持仓份额 100\n持仓成本 100")}.isFailure)
        val many=(1..21).joinToString("\n") {"测试基金$it (110022)\n持有份额 100\n持仓成本 120"}
        assertTrue(runCatching {HoldingScreenshotParser.parse(many)}.isFailure)
    }
    @Test fun actualOcrTraditionalShareGlyphAndTightlyJoinedNumbersAreAccepted() {
        val p=HoldingScreenshotParser.parse("测试混台基金A(110022)\n持有份額1,250.125\n持仓成本 1,500.15\n持仓市值1,875.19\n持仓盈亏+375.04\n最新净值1.5000").single()
        assertEquals("1250.125",p.quantity);assertEquals(150015L,p.costMinor);assertEquals("1.2",p.averageCost)
    }
}
