package kapi.ledger.ui

import android.graphics.Bitmap
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.activity.compose.setContent
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kapi.core.finance.Totals
import android.os.SystemClock
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasText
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
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kapi.core.investment.InvestmentTrade
import kapi.core.investment.Quote
import kapi.core.investment.ReverseRepo
import kapi.ledger.data.SyncDocumentEntity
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
        val b = entry(1350, "EXPENSE", "街角午餐", "清淡少盐 · Cafe", day(1) + 12 * 3_600_000L)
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
    private fun waitForHomeEntries() {
        compose.waitUntil(8_000) {
            compose.onAllNodesWithTag("ledger-select-visible").fetchSemanticsNodes().size == 1 &&
                compose.onAllNodesWithTag("ledger-entry-count").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("本月流水", substring = true).assertDoesNotExist()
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

    @Test fun annualChartAndTableUseSamePeriodAndUnits() {
        prepare()
        val months = List(12) { n ->
            Totals(income=if(n==1) 0 else 670000, expense=when(n) {
                1 -> 1234567L
                4 -> -12100L
                else -> 265000L+n*28000
            }, refunded=0L)
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { a -> a.setContent {
                KapiTheme { KapiMotionPolicy { KapiPageSurface {
                    Column(Modifier.statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
                        FinancePanel(spacing=12.dp) { AnnualBreakdown(2026,months) }
                    }
                } } }
            } }
            waitForText("2026 年收支趋势")
            compose.onNodeWithContentDescription("2026 年每月净支出").assertIsDisplayed()
            waitForText("−12,345.67",substring=true)
            shot("pro-expense")
            compose.onAllNodesWithText("结余")[0].performClick()
            compose.waitForIdle()
            compose.onNodeWithContentDescription("2026 年每月结余").assertIsDisplayed()
            compose.onNodeWithContentDescription("2026 年每月净支出").assertDoesNotExist()
            shot("pro-balance")
        }
    }

    @Test fun largeAmountsKeepCentsAndStayAlignedDuringSelection() {
        prepare()
        val minor = 123456789012L
        val merchant = "测试长商户名 · 年度设备和场地费用"
        val txn = runBlocking {
            container.editor.createTransaction(minor, "EXPENSE", "A1", System.currentTimeMillis(),
                "L1", fixtureDevice, merchant = merchant, id = "ledger-home-fixture-" + UUID.randomUUID())
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                waitForHomeEntries()
                val line = compose.onNodeWithText("−1234567890.12", useUnmergedTree = true)
                fun checkAmount(value: String) {
                    val results = mutableListOf<TextLayoutResult>()
                    compose.onNodeWithText(value, useUnmergedTree = true).assertIsDisplayed().performSemanticsAction(
                        SemanticsActions.GetTextLayoutResult) { it(results) }
                    assertTrue("$value ${results.map { it.layoutInput.text.text to it.size }}", results.single().let { !it.hasVisualOverflow && it.lineCount == 1 })
                }
                checkAmount("¥\u202f−1234567890.12")
                checkAmount("¥\u202f1234567890.12")
                checkAmount("净支出 ¥\u202f1234567890.12")
                line.performScrollTo()
                checkAmount("−1234567890.12")
                compose.onNodeWithText(merchant).assertIsDisplayed()
                shot("large")
                val before = line.fetchSemanticsNode().boundsInRoot
                compose.onNodeWithTag("ledger-select-visible").performClick()
                compose.onNodeWithTag("ledger-row-${txn.id}").performClick()
                waitForText("已选 1 笔")
                line.performScrollTo().assertIsDisplayed()
                shot("selected")
                val after = line.fetchSemanticsNode().boundsInRoot
                assertTrue("Amount must not jump sideways: $before to $after",
                    before.left == after.left && before.right == after.right)
                compose.onNodeWithTag("ledger-cancel-selection").performClick()
                waitForHomeEntries()
                compose.onNodeWithTag("ledger-row-${txn.id}").performClick()
                waitForText("保存修改")
                shot("large-edit")
                compose.onNodeWithText("取消").performClick()
                waitForHomeEntries()
                assertTrue(runBlocking { container.db.txnDao().byId(txn.id) } == txn)
            }
        } finally { clean(listOf(txn.id)) }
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
                waitForHomeEntries()
                val flowHeading=compose.onNodeWithTag("ledger-day-${LocalDate.now()}").fetchSemanticsNode().boundsInRoot
                val select=compose.onNodeWithTag("ledger-select-visible").fetchSemanticsNode().boundsInRoot
                assertTrue("Multi-select belongs to first date row", select.center.y in flowHeading.top..flowHeading.bottom)
                compose.onNodeWithTag("ledger-pending").assertDoesNotExist()
                compose.onNodeWithTag("ledger-search-field").assertDoesNotExist()
                compose.onNodeWithTag("ledger-open-search").assertIsDisplayed()
                assertTrue("Overview above entries", monthReport.bottom <= flowHeading.top)
                if (LocalDate.now().dayOfMonth >= 3 && context.resources.configuration.fontScale < 1.55f) {
                    compose.onNodeWithTag("ledger-day-${LocalDate.now()}").assertIsDisplayed()
                }
                val viewport=compose.onNodeWithTag("ledger-viewport").fetchSemanticsNode().boundsInRoot
                val dock=compose.onNodeWithTag("ledger-record").fetchSemanticsNode().boundsInRoot
                assertTrue("Ledger content must end above the dock: $viewport $dock",viewport.bottom <= dock.top + 1f)

                compose.onNodeWithTag("ledger-open-search").performClick()
                waitForText("搜索历史流水")
                val search = compose.onNodeWithTag("ledger-search-field")
                search.assertIsFocused()
                compose.onNodeWithTag("ledger-record").assertDoesNotExist()
                fun query(value: String) {
                    search.performClick()
                    search.performTextClearance()
                    search.performTextInput(value)
                    search.performImeAction()
                }

                query("清淡少盐")
                waitForText("匹配流水 · 1 笔")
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
                waitForText("共 5 笔")

                query("历史图书")
                waitForText("没有匹配的账单")
                compose.onNodeWithText("搜索历史流水").performClick()
                waitForText("历史流水")
                waitForText("相邻月份查找")
                shot("history")
                compose.onNodeWithContentDescription("清除历史流水搜索").performClick()
                compose.onNodeWithContentDescription("清除历史流水搜索").assertDoesNotExist()
                instrument.runOnMainSync { /* Wait for Compose to settle before pressing system Back. */ }
                instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                waitForText("没有匹配的账单")
                compose.onNodeWithContentDescription("上一月").performClick()
                waitForText("匹配流水 · 1 笔")
                compose.onNodeWithText("回到本月").performClick()
                waitForText("没有匹配的账单")
                compose.onNodeWithContentDescription("上一月").performClick()
                waitForText("匹配流水 · 1 笔")
                compose.onNodeWithContentDescription("退出搜索").performClick()
                waitForHomeEntries()
                compose.onNodeWithTag("ledger-record").assertIsDisplayed()
                compose.onNodeWithTag("ledger-open-search").performClick()
                waitForText("搜索历史流水")
                compose.onNodeWithContentDescription("清除搜索").assertDoesNotExist()
            }
        } finally { clean(ids) }
    }
    /** Explicit opt-in, private emulator fixtures, no purchase, import or network required. */
    @Test fun financeNavigationPreservesData() {
        prepare()
        check(context.packageName == "kapi.ledger.verify")
        val ledger = container.db.txnDao()
        val docs = container.db.syncDocumentDao()
        val before = runBlocking { ledger.allNotDeleted().associateBy { it.id } }
        val ids = seed()
        val account = runBlocking {
            container.db.accountDao().observeForLedger("L1").first().first { !it.deleted && it.kind == "INVESTMENT" }.id
        }
        val stamp = System.currentTimeMillis()
        val today = LocalDate.now()
        val rows = mutableListOf<SyncDocumentEntity>()
        fun holding(market:String, code:String, name:String, qty:String, cost:Long, price:String) {
            val t = InvestmentTrade("ui-holding-$code", account, code, name, market, action="OPENING",
                quantity=qty, cashMinor=cost, occurredAt=stamp-172800000L)
            val q = Quote("$market:$code", price, today.toString(), "模拟行情", stamp)
            rows.add(SyncDocumentEntity("investment_trade", t.id, Json.encodeToString(t)))
            rows.add(SyncDocumentEntity("investment_quote", q.symbol, Json.encodeToString(q)))
        }
        holding("SZ", "002079", "示例科技", "600", 503317, "7.830")
        holding("SH", "600001", "示例制造", "1200", 720000, "6.520")
        holding("SH", "510300", "宽基 ETF", "80000", 10184000, "1.271")
        holding("FUND", "000001", "示例混合基金", "6000.63", 612345, "1.2263")
        val repo = ReverseRepo("ui-repo", account, "SH", 1, today.minusDays(1).toString(),
            today.toString(), principalMinor=104000000, ratePercent="1.010", expectedInterestMinor=1838)
        rows.add(SyncDocumentEntity("investment_repo", repo.id, Json.encodeToString(repo)))
        val originals = runBlocking { rows.map { docs.byId(it.entity, it.entityId) } }
        val snapshot = runBlocking { ledger.allNotDeleted().associateBy { it.id } }
        try {
            check(originals.none { it != null && !it.deleted }) { "Unexpected pre-existing investment data" }
            runBlocking { rows.forEach { docs.put(it) } }
            ActivityScenario.launch(MainActivity::class.java).use {
                waitForHomeEntries()
                if (InstrumentationRegistry.getArguments().getString("financeDemo") == "true") {
                    val ready = File(context.filesDir, "finance-demo-ready")
                    val done = File(context.filesDir, "finance-demo-done")
                    try {
                        done.delete()
                        ready.writeText("ready")
                        val deadline = SystemClock.uptimeMillis() + 80_000
                        while (!done.exists() && SystemClock.uptimeMillis() < deadline) {
                            compose.waitForIdle()
                            SystemClock.sleep(45)
                        }
                        check(done.exists())
                        waitForText("股票汇总")
                    } finally { done.delete(); ready.delete() }
                    return@use
                }
                fun tap(label:String) { waitForText(label); compose.onNodeWithText(label).performClick();compose.waitForIdle() }
                tap("统计")
                waitForText("支出构成")
                shot("monthly")
                // At 360 dp with enlarged type the legend sits below the donut.
                compose.onAllNodesWithText("简餐验证")[0].performScrollTo().assertIsDisplayed()
                    .performTouchInput { click(center) }
                waitForText("简餐验证明细")
                waitForText("周末手冲咖啡")
                shot("detail")
                compose.onNodeWithContentDescription("返回").performClick()
                compose.onNodeWithText("年").performScrollTo()
                tap("年")
                waitForText("每月净支出趋势")
                shot("annual")
                tap("1")
                waitForText("1 月   ¥ ",substring=true)
                tap("周")
                shot("weekly")
                tap("设置")
                waitForText("常用入口")
                shot("settings")
                compose.onNodeWithText("投资持仓").performScrollTo().performClick()
                waitForText("股票汇总")
                waitForText("12,522.00", substring=true)
                shot("stock")
                tap("收益明细")
                waitForText("应收分红")
                shot("more")
                tap("收益明细")
                tap("ETF")
                waitForText("ETF汇总")
                waitForText("101,680.00",substring=true)
                shot("etf")
                tap("场外基金")
                waitForText("场外基金汇总")
                shot("fund")
                tap("逆回购")
                waitForText("已确认到账收益")
                waitForText("1,040,000.00",substring=true)
                shot("repo")
                compose.onNodeWithTag("reverseRepos").performScrollToNode(hasText("删除"))
                compose.onNodeWithText("删除").performScrollTo().performClick()
                waitForText("删除逆回购记录？")
                shot("repoCancel")
                tap("取消")
                waitForText("确认到期到账")
                tap("股票")
                waitForText("股票汇总")
                compose.onNodeWithTag("positions").performScrollToNode(hasText("记录交易"))
                tap("记录交易")
                waitForText("记录投资交易")
                shot("trade")
                instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                waitForText("股票汇总")
                compose.onNodeWithTag("positions").performScrollToNode(hasText("截图识别持仓"))
                tap("截图识别持仓")
                waitForText("核对后保存")
                shot("import")
            }
            runBlocking {
                org.junit.Assert.assertEquals(snapshot, ledger.allNotDeleted().associateBy { it.id })
                rows.forEach { org.junit.Assert.assertEquals(it, docs.byId(it.entity, it.entityId)) }
            }
        } finally {
            runBlocking {
                rows.forEachIndexed { i, r ->
                    if (docs.byId(r.entity,r.entityId)?.payload == r.payload)
                        docs.put(originals[i] ?: r.copy(deleted = true))
                }
            }
            clean(ids)
        }
        runBlocking { org.junit.Assert.assertEquals(before, ledger.allNotDeleted().associateBy { it.id }) }
    }

    @Test fun holdSyntheticHomeForNativeScreenCapture() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ledgerFeedbackDemo") == "true")
        prepare()
        val ids = seed()
        val ready = File(context.filesDir, "ledger-feedback-demo-ready")
        val done = File(context.filesDir, "ledger-feedback-demo-done")
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                waitForHomeEntries()
                compose.waitForIdle()
                done.delete()
                ready.writeText("ready")
                // Allow normal external Android system touch and screenrecord, with no instrumentation input sharing its gesture session.
                val deadline = SystemClock.uptimeMillis() + 38_000
                while (!done.exists() && SystemClock.uptimeMillis() < deadline) {
                    compose.waitForIdle()
                    SystemClock.sleep(45)
                }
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
            compose.onNodeWithTag("ledger-open-search").performClick()
            waitForText("搜索历史流水")
            compose.onNodeWithTag("ledger-history-button").assertIsDisplayed()
        }
        val ids = seed()
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                waitForHomeEntries()
                fun tap(tag: String) = compose.onNodeWithTag(tag).assertIsDisplayed().performTouchInput { click(center) }
                compose.onNodeWithTag("ledger-history-button").assertDoesNotExist()
                compose.onNodeWithTag("ledger-multiselect-button").assertDoesNotExist()
                compose.onNodeWithTag("ledger-open-search").performClick()
                waitForText("搜索历史流水")
                tap("ledger-history-button")
                waitForText("历史流水")
                instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                waitForText("共 5 笔")
                compose.onNodeWithContentDescription("退出搜索").performClick()
                waitForText("本月结余")
                tap("ledger-select-visible")
                waitForText("已选 0 笔")
                compose.onNodeWithText("街角午餐").performTouchInput { click(center) }
                waitForText("已选 1 笔")
                tap("ledger-cancel-selection")
                waitForHomeEntries()
                compose.onNodeWithText("街角午餐").performTouchInput { longClick(center) }
                waitForText("已选 1 笔")
                tap("ledger-cancel-selection")
                waitForHomeEntries()
                tap("ledger-filters")
                waitForText("筛选本月账单")
                compose.onNodeWithText("退款").performTouchInput { click(center) }
                tap("ledger-apply-filters")
                waitForText("匹配流水 · 1 笔")
                tap("ledger-clear-filters")
                waitForHomeEntries()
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
                compose.onNodeWithContentDescription("只看流水").performTouchInput { click(center) }
                waitForHomeEntries()
                compose.onNodeWithText("本月结余").assertDoesNotExist()
                compose.onNodeWithTag("ledger-search-field").assertDoesNotExist()
                compose.onNodeWithTag("ledger-record").assertIsDisplayed()
                shot("registry")
                compose.onNodeWithContentDescription("展开搜索").performClick()
                compose.onNodeWithTag("ledger-search-field").assertIsDisplayed()
                compose.onNodeWithContentDescription("退出搜索").performClick()
                compose.waitForIdle()
                compose.onNodeWithContentDescription("显示概览").performTouchInput { click(center) }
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
                waitForHomeEntries()
                val viewport = compose.onNodeWithTag("ledger-viewport")
                val last = compose.onNodeWithTag("ledger-row-${ids[4]}")
                // Genuine scroll input instead of list state or a forced semantics scroll-to-index.
                repeat(3) { viewport.performTouchInput { swipeUp(durationMillis = 365L) } }
                compose.waitForIdle()
                compose.waitUntil(3500) { compose.onAllNodesWithText("记一笔").fetchSemanticsNodes().isNotEmpty() }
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
            compose.onNodeWithTag("ledger-open-search").assertIsDisplayed()
        }
    }
}
