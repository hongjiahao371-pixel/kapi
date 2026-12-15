package kapi.ledger.ui

import android.app.UiAutomation
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kapi.core.sync.DELETED_FIELD
import kapi.ledger.container
import kapi.ledger.data.TxnEntity
import kapi.ledger.data.LedgerEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.YearMonth
import java.time.ZoneId

/** 真实触摸、几何位置及软删除范围回归；严格禁止运行在正式包。 */
@RunWith(AndroidJUnit4::class)
class MonthlyDeletionUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val ui get() = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val context get() = instrumentation.targetContext
    private val container get() = context.container
    private var scenario: ActivityScenario<MainActivity>? = null
    private val month = YearMonth.now()
    private val ids = (1..6).map { "monthly-delete-fixture-$it" }
    private var protectedRows = emptyList<TxnEntity>()

    @Before fun setup() = runBlocking<Unit> {
        check(context.packageName == "kapi.ledger.verify") { "只能在并存验证包运行" }
        container.db.clearAllTables()
        container.repository.ensureSeeded()
        container.repository.bookSelection!!.select("L1")
        container.db.ledgerDao().upsertAll(listOf(LedgerEntity("test-other-book", "其他测试账本")))
        val start = month.atDay(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val end = month.plusMonths(1).atDay(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val current = System.currentTimeMillis()
        container.db.txnDao().upsertAll(ids.mapIndexed { i, id ->
            TxnEntity(id, if(i == 5) "test-other-book" else "L1", (i+1)*100L,
                if(i == 1) "INCOME" else "EXPENSE", "A1",
                occurredAt = when(i) {3 -> start-1; 4 -> end; else -> current-i*1000},
                merchant = "月删验证${i+1}", source = "MANUAL",
                toAccountId = if(i == 2) "A2" else null)
        })
        container.repository.setTxnTags(ids[0], listOf("只选"))
        // 与启动时相同的历史字段补齐先完成，避免把同步元数据升级误判成越界删除。
        container.repository.ensureSeeded()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitText("月删验证1")
        SystemClock.sleep(400)
        protectedRows = ids.drop(3).map { container.db.txnDao().byId(it)!! }
    }

    @After fun cleanup() {
        scenario?.close()
        if (context.packageName == "kapi.ledger.verify") runBlocking {
            ids.forEach { id ->
                if (container.db.txnDao().byId(id)?.deleted == false) container.editor.softDelete(id, "monthly-fixture-cleanup")
            }
        }
    }

    @Test fun toolbarKeepsBillAndMonthPositionsAcrossLongPressAndCancel() {
        val rowBefore = bounds("月删验证1")
        val monthBefore = bounds("${month.year}年${month.monthValue}月")
        capture("before-selection")
        repeat(3) {
            tap("月删验证1", longPress = true)
            awaitText("已选 1 笔")
            SystemClock.sleep(300)
            assertEquals("长按不能把账单往下挤", rowBefore, bounds("月删验证1"))
            assertEquals("月份不能移动", monthBefore, bounds("${month.year}年${month.monthValue}月"))
            capture("in-selection")
            tap("取消")
            awaitText("多选")
            SystemClock.sleep(300)
            assertEquals(rowBefore, bounds("月删验证1"))
        }
    }

    @Test fun selectWholeMonthCancelThenDeleteOnlyCurrentBookAndMonth() = runBlocking {
        openMultiSelect(); awaitText("已选 0 笔")
        tap("全选本月"); awaitText("已选 3 笔")
        tap("删除"); awaitText("删除选中的 3 笔？")
        tap("取消"); awaitText("已选 3 笔")
        assertTrue(ids.all { container.db.txnDao().byId(it)?.deleted == false })
        tap("删除"); awaitText("删除选中的 3 笔？"); tap("删除")
        awaitCondition { ids.take(3).all { container.db.txnDao().byId(it)?.deleted == true } }
        awaitText("本月没有流水")
        ids.take(3).forEach { id ->
            val row = container.db.txnDao().byId(id)!!
            assertTrue(row.hasPending)
            assertTrue(row.pendingJson.contains(DELETED_FIELD))
        }
        assertEquals(protectedRows, ids.drop(3).map { container.db.txnDao().byId(it)!! })
        assertEquals(0L, container.repository.observeSummary(month).first().expenseMinor)
        assertEquals(0L, container.repository.observeSummary(month).first().incomeMinor)
    }

    @Test fun monthSwitchClearsOldSelectionAndSelectAllUsesNewMonth() = runBlocking {
        tap("月删验证1", longPress = true); awaitText("已选 1 笔")
        tap("上一月"); awaitText("月删验证4"); awaitText("多选")
        openMultiSelect(); tap("全选本月"); awaitText("已选 1 笔")
        tap("删除"); awaitText("删除选中的 1 笔？"); tap("删除")
        awaitCondition { container.db.txnDao().byId(ids[3])?.deleted == true }
        assertTrue(ids.filter { it != ids[3] }.all { container.db.txnDao().byId(it)?.deleted == false })
    }

    @Test fun filteredSelectAllNeverDeletesHiddenBillsAndCanUnselectAll() = runBlocking {
        tap("筛选流水"); tap("#只选"); tap("应用筛选"); openMultiSelect(); awaitText("全选结果")
        tap("全选结果"); awaitText("已选 1 笔")
        tap("全不选"); awaitText("已选 0 笔")
        tap("全选结果"); tap("删除"); awaitText("删除选中的 1 笔？"); tap("删除")
        awaitCondition { container.db.txnDao().byId(ids[0])?.deleted == true }
        assertTrue(ids.drop(1).all { container.db.txnDao().byId(it)?.deleted == false })
    }

    private fun openMultiSelect() { tap("多选") }

    private fun bounds(label: String) = Rect().also { awaitText(label).getBoundsInScreen(it) }
    private fun capture(name: String) {
        val dir = File(context.filesDir, "monthly-delete-ui").apply { mkdirs() }
        val bitmap = ui.takeScreenshot()!!
        File(dir, "$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        bitmap.recycle()
    }

    private fun findText(text: String): AccessibilityNodeInfo? {
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if ((node.text?.toString() == text || node.contentDescription?.toString() == text) && node.isVisibleToUser) return node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                find(child)?.let { return it }
            }
            return null
        }
        ui.clearCache()
        return ui.rootInActiveWindow?.let(::find)
    }

    private fun awaitText(text: String): AccessibilityNodeInfo {
        val until = SystemClock.uptimeMillis() + 5000
        while (SystemClock.uptimeMillis() < until) {
            findText(text)?.let { return it }
            SystemClock.sleep(100)
        }
        fail("屏幕未出现：$text")
        error("unreachable")
    }

    private fun tap(text: String, longPress: Boolean = false) {
        val bounds = Rect().also { awaitText(text).getBoundsInScreen(it) }
        val down = SystemClock.uptimeMillis()
        fun event(action: Int) {
            MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                bounds.exactCenterX(), bounds.exactCenterY(), 0).also {
                it.source = InputDevice.SOURCE_TOUCHSCREEN
                check(ui.injectInputEvent(it, true))
                it.recycle()
            }
        }
        event(MotionEvent.ACTION_DOWN)
        SystemClock.sleep(if (longPress) 800 else 60)
        event(MotionEvent.ACTION_UP)
    }

    private suspend fun awaitCondition(condition: suspend () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 5000
        while (SystemClock.uptimeMillis() < until) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        fail("删除未写入数据库")
    }
}
