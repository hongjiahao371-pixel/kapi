package kapi.core.investment

import org.junit.Assert.*
import org.junit.Test

class HoldingListLayoutTest {
    private fun line(s:String,x:Int,y:Int,w:Int=100)=HoldingScreenshotParser.Line(s,x,y,x+w,y+20)
    private fun rows(gain:String="-2.00")=listOf(
        line("名称",20,100,40),line("金额/昨日收益",300,100,140),line("持有收益/率",550,100,140),
        line("测试科技主题股",20,200,220),line("票C",20,230,50),
        line("18.57",360,200,70),line("-0.01",360,230,70),line(gain,610,200,70),line("-10%",610,230,70),
        line("测试半导体ETF联…",20,400,240),line("5.23",360,400,70),line("0.00",360,430,70),
        line("+1.00",610,400,70),line("+23%",610,430,70),line("基金市场",20,700,100),
        line("昨日收益50元",300,750,140))
    @Test fun wrappedNamesAndAmountColumnsStaySeparate() {
        val p=HoldingScreenshotParser.parse("基金列表",rows())
        assertEquals(2,p.size);assertEquals("测试科技主题股票C",p[0].name)
        assertEquals(listOf(1857L,523L),p.map {it.marketValueMinor})
        assertEquals(listOf(2057L,423L),p.map {it.costMinor})
        assertEquals(listOf(-200L,100L),p.map {it.holdingProfitMinor})
        assertTrue(p.all {it.code==null && it.quantity==null && it.averageCost==null})
        assertTrue(p[1].warnings.any {it.contains("截断")})
    }
    @Test fun missingOrConflictingGainNeverUsesYesterdayOrPercentAsCost() {
        val lines=rows().filterNot {it.text=="-2.00"}
        assertNull(HoldingScreenshotParser.parse("列表",lines)[0].costMinor)
        val conflicting=rows()+line("+3.00",610,200,70)
        assertNull(HoldingScreenshotParser.parse("列表",conflicting)[0].costMinor)
    }
    @Test fun zeroHoldingGainIsValidAndHeaderDamageDoesNotImportAdverts() {
        assertEquals(1857L,HoldingScreenshotParser.parse("列表",rows("0.00"))[0].costMinor)
        assertTrue(HoldingScreenshotParser.parse("基金市场",rows().filterNot {it.text=="持有收益/率"}).isEmpty())
    }
}
