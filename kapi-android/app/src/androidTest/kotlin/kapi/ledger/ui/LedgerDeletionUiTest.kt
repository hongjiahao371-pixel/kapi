package kapi.ledger.ui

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
import kapi.ledger.data.LedgerRepository
import kapi.ledger.data.TxnEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.YearMonth

/** 真正注入触摸事件，能发现被列表遮挡的按钮；只允许在并存验证包运行。 */
@RunWith(AndroidJUnit4::class)
class LedgerDeletionUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val container get() = context.container
    private var scenario: ActivityScenario<MainActivity>? = null
    private var otherExpenseMinor = 0L
    private var otherRows = emptyList<TxnEntity>()
    private val ids = (1..3).map { "delete-ui-fixture-$it" }

    @Before fun setup() = runBlocking<Unit> {
        check(context.packageName == "kapi.ledger.verify") {
            "删除回归测试只能运行在 kapi.ledger.verify，禁止使用用户账本"
        }
        container.repository.ensureSeeded()
        // 其他 UI 用例可能留有自己的记录，验证删除只影响本用例的选择。
        otherRows = container.db.txnDao().allIncludingDeleted().filter { it.id !in ids }
        ids.forEach { container.db.txnDao().byId(it)?.let { row ->
            container.db.txnDao().update(row.copy(deleted = true))
        } }
        otherExpenseMinor = container.repository.observeSummary(YearMonth.now()).first().expenseMinor
        val now = System.currentTimeMillis()
        container.db.txnDao().upsertAll(ids.mapIndexed { i, id ->
            TxnEntity(id, LedgerRepository.DEFAULT_LEDGER_ID, (i + 1) * 100L,
                "EXPENSE", "A1", occurredAt = now - i * 1000,
                merchant = "删除验证${i + 1}", source = "MANUAL")
        })
        scenario = ActivityScenario.launch(MainActivity::class.java)
        awaitText("删除验证1")
    }

    @After fun cleanup() {
        scenario?.close()
        if (context.packageName != "kapi.ledger.verify") return
        runBlocking {
            // 只清理测试自己创建的记录，不清空数据库。
            ids.forEach { container.db.txnDao().byId(it)?.let { row ->
                container.db.txnDao().update(row.copy(deleted = true))
            } }
        }
    }

    @Test fun batchDeletionCanBeCancelledThenConfirmedAndOnlyDeletesSelection() = runBlocking {
        tap("删除验证1", longPress = true)
        awaitText("已选 1 笔")
        tap("删除验证2")
        awaitText("已选 2 笔")
        tap("删除")
        awaitText("删除选中的 2 笔？")
        tap("取消")
        awaitText("已选 2 笔")
        assertTrue(ids.all { container.db.txnDao().byId(it)?.deleted == false })

        tap("删除")
        awaitText("删除选中的 2 笔？")
        tap("删除")
        awaitCondition { ids.take(2).all { container.db.txnDao().byId(it)?.deleted == true } }
        awaitText("删除验证3")
        assertFalse(container.db.txnDao().byId(ids[2])!!.deleted)
        ids.take(2).forEach { id ->
            val row = container.db.txnDao().byId(id)!!
            assertTrue("删除必须保留 NAS 待同步标记", row.hasPending)
            assertTrue(row.pendingJson.contains(DELETED_FIELD))
        }
        assertEquals(otherExpenseMinor + 300L, container.repository.observeSummary(YearMonth.now()).first().expenseMinor)
        assertEquals(otherRows, container.db.txnDao().allIncludingDeleted().filter { it.id !in ids })
        assertNull(findText("删除验证1"))
        assertNull(findText("已选 2 笔"))
    }

    @Test fun singleDeletionStillWorksThroughEditDialog() = runBlocking {
        tap("删除验证1")
        awaitText("删除这笔账单")
        tap("删除这笔账单")
        awaitText("删除这笔？")
        tap("删除")
        awaitCondition { container.db.txnDao().byId(ids[0])?.deleted == true }
        assertFalse(container.db.txnDao().byId(ids[1])!!.deleted)
        assertFalse(container.db.txnDao().byId(ids[2])!!.deleted)
        assertEquals(otherExpenseMinor + 500L, container.repository.observeSummary(YearMonth.now()).first().expenseMinor)
        assertEquals(otherRows, container.db.txnDao().allIncludingDeleted().filter { it.id !in ids })
    }

    private fun findText(text: String): AccessibilityNodeInfo? {
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.text?.toString() == text && node.isVisibleToUser) return node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                find(child)?.let { return it }
            }
            return null
        }
        return instrumentation.uiAutomation.rootInActiveWindow?.let(::find)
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
                check(instrumentation.uiAutomation.injectInputEvent(it, true))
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
