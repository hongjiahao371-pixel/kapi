package kapi.ledger.ui

import kapi.core.auto.CategoryIntelligence.Decision
import org.junit.Assert.assertSame
import org.junit.Test

class ScreenshotCategoryDecisionTest {
    private val unknown = Decision(null, "UNCLASSIFIED", "用途不足", emptyList())
    private val drinks = Decision("coffee", "BUILTIN", "饮品", emptyList())
    private val cloud = drinks.copy(source = "CLOUD")

    @Test fun editingAnUnrecognizedMerchantCannotCarryOverPreviousSuggestions() {
        for (prior in listOf(drinks, cloud))
            assertSame(unknown, screenshotCategoryDecision(unknown, prior, unchanged = false))
    }

    @Test fun originalCloudSuggestionOnlyFillsAnUndisputedGap() {
        val review = unknown.copy(source = "RULE_CONFLICT", needsReview = true)
        assertSame(cloud, screenshotCategoryDecision(unknown, cloud, unchanged = true))
        assertSame(review, screenshotCategoryDecision(review, cloud, unchanged = true))
        assertSame(drinks, screenshotCategoryDecision(drinks, cloud, unchanged = true))
        assertSame(unknown, screenshotCategoryDecision(unknown, drinks, unchanged = true))
    }
}
