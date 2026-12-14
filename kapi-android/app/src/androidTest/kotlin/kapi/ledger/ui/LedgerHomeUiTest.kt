package kapi.ledger.ui

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kapi.ledger.KapiApp
import kapi.ledger.container
import kapi.ledger.data.CategoryEntity
import kapi.ledger.data.LedgerEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** Real MainActivity, owned offline verification packages, only synthetic rows. */
@RunWith(AndroidJUnit4::class)
class LedgerHomeUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrument get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrument.targetContext
    private val container get() = context.container
    private val fixtureDevice = "ledger-home-synthetic"
    private val zone = ZoneId.systemDefault()
    private val book = "ledger-home-other-fixture"

    private fun prepare() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ledgerHomeFixtures") == "true")
        check(context.packageName in setOf("kapi.ledger.verify", "kapi.ledger.homeverify"))
        instrument.runOnMainSync { (context.applicationContext as KapiApp).useLocalOnly() }
        runBlocking {
            container.repository.ensureSeeded()
            // If an old test was interrupted, delete only our previously stamped fixtures, refunds first.
            container.db.txnDao().allNotDeleted()
                .filter { it.id.startsWith("ledger-home-fixture-") || it.pendingJson.contains("\"d\":\"$fixtureDevice\"") }
                .sortedBy { it.refundOfId == null }
                .forEach { container.editor.softDelete(it.id, fixtureDevice) }
            container.bookSelection.select("L1")
            container.db.ledgerDao().upsertAll(listOf(LedgerEntity(book, "测试独立账本")))
            container.db.categoryDao().upsertAll(
                listOf(CategoryEntity("ledger-home-category-fixture", ledgerId="L1", name="简餐验证", kind="EXPENSE")),
            )
        }
    }

    private fun seed(): List<String> = runBlocking {
        val date = LocalDate.now()
        fun day(offset: Long) = date.minusDays(offset.coerceAtMost((date.dayOfMonth - 1).toLong()))
            .atStartOfDay(zone).toInstant().toEpochMilli()
        val today = day(0)
        val earlier = date.withDayOfMonth(1).minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val operator = container.editor
        suspend fun entry(amount: Long, direction: String, merchant: String, note: String, at: Long, ledger: String = "L1",
            category: String? = null, toAccount: String? = null) = operator.createTransaction(
            amount, direction, "A1", at, ledger, fixtureDevice, merchant=merchant, note=note, categoryId=category, toAccountId=toAccount,
            id="ledger-home-fixture-" + UUID.randomUUID().toString(),
        )
        val a = entry(5900, "EXPENSE", "周末手冲咖啡", "店内手冲 · 低因豆", day(2) + 9 * 3_600_000L,
            category="ledger-home-category-fixture")
        val b = entry(1350, "EXPENSE", "街角午餐", "清淡少盐", day(1) + 12 * 3_600_000L)
        val income = entry(1000, "INCOME", "午休代买归还", "普通收入", today + 11 * 3_600_000L)
        val refund = operator.registerRefund(a.id, 2000, today + 14 * 3_600_000L, "A1", fixtureDevice)
        val transfer = entry(8700,"EXPENSE","账户划转样本","不计收支",day(2) + 8 * 3_600_000L,toAccount="A2")
        val history = entry(2990, "EXPENSE", "历史图书", "相邻月份查找", earlier + 16 * 3_600_000L)
        val other = entry(91000, "EXPENSE", "其他账本专用词", "不可出现在个人结果", today + 13 * 3_600_000L, book)
        listOf(refund.id, a.id,b.id,income.id,transfer.id,history.id,other.id)
    }

    private fun clean(ids: List<String>) = runBlocking {
        ids.forEach { container.editor.softDelete(it, fixtureDevice) }
    }

    private fun waitForText(text: String, substring: Boolean = false) {
        compose.waitUntil(8_000) { compose.onAllNodesWithText(text, substring=substring).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun shot(name: String) {
        val group=InstrumentationRegistry.getArguments().getString("ledgerShotGroup")?.takeIf { Regex("[a-z0-9-]+").matches(it) } ?: "candidate"
        val folder = File(context.filesDir, "ledger-home-ui").apply { mkdirs() }
        compose.waitForIdle()
        // Semantics can update before the newest SurfaceFlinger buffer is presented.
        // Wait out enter/exit animation and let the native display post the settled frame.
        android.os.SystemClock.sleep(520)
        compose.waitForIdle()
        val bmp = requireNotNull(instrument.uiAutomation.takeScreenshot())
        try {
            File(folder, "$group-$name.png").outputStream().use { assertTrue(bmp.compress(Bitmap.CompressFormat.PNG,100,it)) }
        } finally { bmp.recycle() }
    }

    @Test fun captureActualEmptyAndPopulatedHome() {
        prepare()
        ActivityScenario.launch(MainActivity::class.java).use { waitForText("记一笔"); waitForText("结余", substring=true); shot("empty") }
        val ids=seed()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { waitForText("42.50", substring=true); shot("populated") }
        } finally { clean(ids) }
    }

    @Test fun realMonthlySearchFiltersRefundTotalsAndOriginalDetails() {
        prepare()
        val ids=seed()
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                waitForText("本月结余")
                compose.onNodeWithText("¥\u202f−42.50").assertIsDisplayed()
                compose.onNodeWithText("¥\u202f52.50").assertIsDisplayed()
                compose.onNodeWithText("¥\u202f10.00").assertIsDisplayed()
                val monthReport=compose.onNodeWithTag("ledger-month-report").fetchSemanticsNode().boundsInRoot
                val flowHeading=compose.onNodeWithTag("ledger-entry-count").fetchSemanticsNode().boundsInRoot
                val field=compose.onNodeWithTag("ledger-search-field").fetchSemanticsNode().boundsInRoot
                assertTrue("The overview comes first, then discoverable search, then the ledger rows",
                    monthReport.bottom <= field.top && field.bottom <= flowHeading.top)
                if (LocalDate.now().dayOfMonth >= 3 && context.resources.configuration.fontScale < 1.55f) {
                    compose.onNodeWithTag("ledger-day-${LocalDate.now()}").assertIsDisplayed()
                }
                val viewport=compose.onNodeWithTag("ledger-viewport").fetchSemanticsNode().boundsInRoot
                val dock=compose.onNodeWithTag("ledger-record").fetchSemanticsNode().boundsInRoot
                assertTrue("Ledger content must end above the dock: $viewport $dock",viewport.bottom <= dock.top + 1f)

                val search = compose.onNodeWithTag("ledger-search-field")
                fun query(value: String) {
                    search.performClick()
                    search.performTextClearance()
                    search.performTextInput(value)
                    search.performImeAction()
                }

                query("清淡少盐")
                waitForText("街角午餐")
                compose.onNodeWithText("周末手冲咖啡").assertDoesNotExist()
                compose.onNodeWithText("街角午餐").performClick()
                waitForText("取消")
                compose.onNodeWithText("取消").performClick()
                compose.onNodeWithText("街角午餐").assertIsDisplayed()
                compose.onNodeWithText("匹配流水 · 1 笔").assertIsDisplayed()
                shot("search")

                query("简餐验证")
                waitForText("匹配流水 · 2 笔")
                compose.onNodeWithTag("ledger-filters").performClick()
                compose.onNodeWithText("退款").performClick()
                compose.onNodeWithTag("ledger-apply-filters").performClick()
                waitForText("匹配流水 · 1 笔")
                compose.onNodeWithText("周末手冲咖啡").assertIsDisplayed()
                shot("refund-filter")

                query("其他账本专用词")
                waitForText("没有匹配的账单")
                compose.onNodeWithText("重置搜索和筛选").performClick()
                waitForText("本月流水 · 5 笔")

                query("历史图书")
                waitForText("没有匹配的账单")
                compose.onNodeWithText("搜索历史流水").performClick()
                waitForText("历史流水")
                waitForText("历史图书")
                shot("history")
                compose.onNodeWithContentDescription("清除历史流水搜索").performClick()
                compose.onNodeWithContentDescription("清除历史流水搜索").assertDoesNotExist()
                instrument.runOnMainSync { /* Wait for Compose to settle before pressing system Back. */ }
                instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                waitForText("没有匹配的账单")
                compose.onNodeWithContentDescription("上一月").performClick()
                waitForText("历史图书")
                compose.onNodeWithText("回到本月").performClick()
                waitForText("本月流水 · 5 笔")
            }
        } finally { clean(ids) }
    }
    @Test fun holdSyntheticHomeForNativeScreenCapture() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ledgerFeedbackDemo") == "true")
        prepare()
        val ids = seed()
        val ready = File(context.filesDir, "ledger-feedback-demo-ready")
        val done = File(context.filesDir, "ledger-feedback-demo-done")
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                waitForText("本月流水 · 5 笔")
                compose.waitForIdle()
                done.delete()
                ready.writeText("ready")
                // Allow normal external Android system touch and screenrecord, with no instrumentation input sharing its gesture session.
                val deadline = SystemClock.uptimeMillis() + 38_000
                while (!done.exists() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(60)
                check(done.exists()) { "External native screen recording did not finish" }
                waitForText("匹配流水 · 1 笔")
            }
        } finally {
            done.delete(); ready.delete(); clean(ids)
        }
    }

    @Test fun utilityButtonsOpenHistorySelectAndFilterWithoutWriting() {
        prepare()
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForText("本月没有流水")
            compose.onNodeWithTag("ledger-history-button").assertDoesNotExist()
            compose.onNodeWithTag("ledger-more-actions").assertDoesNotExist()
            compose.onNodeWithTag("ledger-search-field").performClick()
            waitForText("搜索历史流水")
            compose.onNodeWithTag("ledger-history-button").assertIsDisplayed()
        }
        val ids = seed()
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                waitForText("本月流水 · 5 笔")
                fun tap(tag: String) = compose.onNodeWithTag(tag).assertIsDisplayed().performTouchInput { click(center) }
                compose.onNodeWithTag("ledger-history-button").assertDoesNotExist()
                compose.onNodeWithTag("ledger-multiselect-button").assertDoesNotExist()
                compose.onNodeWithTag("ledger-search-field").performClick()
                waitForText("搜索历史流水")
                tap("ledger-history-button")
                waitForText("历史流水")
                instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                waitForText("本月流水 · 5 笔")
                tap("ledger-more-actions")
                waitForText("多选账单")
                tap("ledger-multiselect-button")
                waitForText("已选 0 笔")
                compose.onNodeWithText("街角午餐").performTouchInput { click(center) }
                waitForText("已选 1 笔")
                tap("ledger-cancel-selection")
                waitForText("本月流水 · 5 笔")
                compose.onNodeWithText("街角午餐").performTouchInput { longClick(center) }
                waitForText("已选 1 笔")
                tap("ledger-cancel-selection")
                waitForText("本月流水 · 5 笔")
                tap("ledger-filters")
                waitForText("筛选本月账单")
                compose.onNodeWithText("退款").performTouchInput { click(center) }
                tap("ledger-apply-filters")
                waitForText("匹配流水 · 1 笔")
                tap("ledger-clear-filters")
                waitForText("本月流水 · 5 笔")
                compose.onNodeWithText("¥\u202f−42.50").assertIsDisplayed()
                runBlocking {
                    val kept = container.db.txnDao().allNotDeleted().map { it.id }.toSet()
                    assertTrue("Utility actions must not delete any source row", ids.all { it in kept })
                }
            }
        } finally { clean(ids) }
    }

    @Test fun overviewAndRegistryAreRealViewsOfSameLedger() {
        prepare()
        val ids = seed()
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                waitForText("本月结余")
                compose.onNodeWithTag("ledger-section-switch").assertIsDisplayed()
                compose.onNodeWithText("流水").performTouchInput { click(center) }
                waitForText("本月流水 · 5 笔")
                compose.onNodeWithText("本月结余").assertDoesNotExist()
                compose.onNodeWithTag("ledger-search-field").assertDoesNotExist()
                shot("registry")
                compose.onNodeWithContentDescription("展开搜索").performClick()
                compose.onNodeWithTag("ledger-search-field").assertIsDisplayed()
                compose.onNodeWithText("概览").performTouchInput { click(center) }
                waitForText("本月结余")
                compose.onNodeWithText("¥\u202f−42.50").assertIsDisplayed()
            }
        } finally { clean(ids) }
    }

    @Test fun lastTransactionIsFullyReachableAboveDockAndOpens() {
        prepare()
        val ids = seed()
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                waitForText("本月流水 · 5 笔")
                val viewport = compose.onNodeWithTag("ledger-viewport")
                val last = compose.onNodeWithTag("ledger-row-${ids[4]}")
                // Genuine scroll input instead of list state or a forced semantics scroll-to-index.
                repeat(3) { viewport.performTouchInput { swipeUp(durationMillis = 365L) } }
                compose.waitForIdle()
                last.assertIsDisplayed()
                val row = last.fetchSemanticsNode()
                val bounds = row.boundsInRoot
                val list = viewport.fetchSemanticsNode().boundsInRoot
                val dock = compose.onNodeWithTag("ledger-record").fetchSemanticsNode().boundsInRoot
                assertTrue("Bottom item must be fully laid out, not only partly visible: $bounds / ${row.size}",
                    bounds.height >= row.size.height - 2f && bounds.width >= row.size.width - 2f)
                assertTrue("Bottom item must keep clear of both viewport and dock: $bounds / $list / $dock",
                    bounds.top >= list.top - 1f && bounds.bottom <= list.bottom + 1f && bounds.bottom < dock.top)
                compose.onNodeWithText("账户划转样本").assertIsDisplayed()
                shot("last-row")
                last.performTouchInput { click(center) }
                waitForText("取消")
                compose.onNodeWithText("取消").performClick()
                last.assertIsDisplayed()
            }
        } finally { clean(ids) }
    }

    @Test fun recordDockOpensRealEditorAndCancelReturnsToSameLedger() {
        prepare()
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForText("本月结余")
            compose.onNodeWithTag("ledger-record").performClick()
            waitForText("输入金额后可保存")
            compose.onNodeWithText("保存").assertIsDisplayed()
            compose.onNodeWithContentDescription("关闭").performClick()
            waitForText("本月结余")
            compose.onNodeWithTag("ledger-search-field").assertIsDisplayed()
        }
    }
}
