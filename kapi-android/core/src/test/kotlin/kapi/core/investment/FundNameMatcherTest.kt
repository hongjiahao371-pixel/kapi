package kapi.core.investment

import org.junit.Assert.*
import org.junit.Test

class FundNameMatcherTest {
    private val funds=listOf(
        FundNameMatcher.Entry("000001","样例科技智选混合发起A"),FundNameMatcher.Entry("000002","样例科技智选混合发起C"),
        FundNameMatcher.Entry("000003","样例科技优选混合发起C"),FundNameMatcher.Entry("000004","样例黄金ETF联接C"))
    private val matcher=FundNameMatcher(funds)
    @Test fun onlyFullUniqueNameAutomaticallyFillsMatchingCodeAndClass() {
        assertEquals("000002",matcher.match("样例科技智选混合发起Ｃ").automatic!!.code)
        assertEquals("000004",matcher.match("样例黄金 ETF 联接C").automatic!!.code)
        assertNull(matcher.match("样例科技智选混合C").automatic)
        assertEquals("000002",matcher.match("样例科技智选混合C").choices.first().fund.code)
    }
    @Test fun ocrErrorsNeverAutoSelectAndCannotCrossExplicitShareClass() {
        val r=matcher.match("样例利技智选混合C")
        assertNull(r.automatic);assertEquals("000002",r.choices.first().fund.code)
        assertTrue(r.choices.none {it.fund.code=="000001"})
    }
    @Test fun truncatedNameAndMissingClassShowBothShareClassesWithoutGuessing() {
        val r=matcher.match("样例科技智选混合发起…")
        assertNull(r.automatic);assertEquals(setOf("000001","000002"),r.choices.map {it.fund.code}.toSet())
        assertTrue(r.message.contains("截断"))
    }
    @Test fun sameNameDifferentCodesAndExistingCodeConflictsNeedConfirmation() {
        val ambiguous=FundNameMatcher(funds+FundNameMatcher.Entry("000005",funds[1].name))
        assertNull(ambiguous.match(funds[1].name).automatic)
        val conflict=matcher.match(funds[1].name,"000001")
        assertNull(conflict.automatic);assertTrue(conflict.message.contains("已有代码"))
        assertEquals("000002",conflict.choices.first().fund.code)
    }
    @Test fun shortNoiseNeverMatchesAndQdiiIsNotMistakenForShareClassI() {
        assertTrue(matcher.match("基金").choices.isEmpty())
        val overseas=FundNameMatcher(listOf(FundNameMatcher.Entry("000011","样例海外指数QDIIA"),FundNameMatcher.Entry("000012","样例海外指数QDIIC")))
        assertNull(overseas.match("样例海外指数QDII…").automatic)
        assertEquals(2,overseas.match("样例海外指数QDII…").choices.size)
    }
    @Test fun traditionalCharactersNormalizeButSimilarityIsNeverCalledExact() {
        val m=FundNameMatcher(listOf(FundNameMatcher.Entry("000021","华夏国证指数ETF联接C")))
        assertEquals("000021",m.match("華夏國證指數ETF聯接C").automatic!!.code)
        assertNull(m.match("华夏国证指教ETF联接C").automatic)
    }
}
