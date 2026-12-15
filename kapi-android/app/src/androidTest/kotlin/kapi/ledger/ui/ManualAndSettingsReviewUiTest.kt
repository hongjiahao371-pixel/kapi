package kapi.ledger.ui

import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kapi.ledger.container
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Run on the isolated .verify AVD after completing its normal first-launch consent. */
class ManualAndSettingsReviewUiTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private val ui get()=inst.uiAutomation
    private fun prepare() {
        check(context.packageName=="kapi.ledger.verify")
        ui.serviceInfo=ui.serviceInfo.apply {
            flags=flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
    }
    private fun bounds(n:AccessibilityNodeInfo)=Rect().also(n::getBoundsInScreen)
    private fun find(predicate:(AccessibilityNodeInfo)->Boolean):AccessibilityNodeInfo? {
        ui.clearCache()
        fun visit(n:AccessibilityNodeInfo):AccessibilityNodeInfo? {
            if(n.packageName?.toString()==context.packageName && n.isVisibleToUser && predicate(n))return n
            for(i in 0 until n.childCount)n.getChild(i)?.let {visit(it)?.let {hit->return hit}}
            return null
        }
        return (listOfNotNull(ui.rootInActiveWindow)+ui.windows.mapNotNull {it.root}).firstNotNullOfOrNull(::visit)
    }
    private fun await(name:String,scroll:Boolean=false,test:(AccessibilityNodeInfo)->Boolean):AccessibilityNodeInfo {
        val end=SystemClock.uptimeMillis()+7500
        var scrollAt=SystemClock.uptimeMillis()+500
        while(SystemClock.uptimeMillis()<end) {
            find(test)?.let {return it}
            if(scroll && SystemClock.uptimeMillis()>=scrollAt) {
                find {it.isScrollable && bounds(it).height()>=280}?.let {
                    if(!it.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
                        it.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                }
                scrollAt=SystemClock.uptimeMillis()+360
            }
            SystemClock.sleep(80)
        }
        error("Missing UI control: $name")
    }
    private fun text(value:String,scroll:Boolean=false)=await(value,scroll){it.text?.toString()==value}
    private fun contains(value:String,scroll:Boolean=false)=await(value,scroll){it.text?.toString()?.contains(value)==true}
    private fun tap(n:AccessibilityNodeInfo) {
        val b=bounds(n);check(!b.isEmpty)
        val t=SystemClock.uptimeMillis()
        for(a in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
            val e=MotionEvent.obtain(t,SystemClock.uptimeMillis(),a,b.centerX().toFloat(),b.centerY().toFloat(),0)
            try { e.source=InputDevice.SOURCE_TOUCHSCREEN;check(ui.injectInputEvent(e,true)) } finally {e.recycle()}
        }
        SystemClock.sleep(300)
    }
    private fun back() {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand("input keyevent KEYCODE_BACK")).use{it.readBytes()}
        SystemClock.sleep(500)
    }
    private fun fillFocused(value:String) {
        val field=await("active text entry"){it.isFocused && it.isEditable}
        val args=Bundle().apply {putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value)}
        assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args))
        SystemClock.sleep(220)
    }

    @Test fun manualDailyFlowKeepsTheLedgerAmountAccountAndKeyboardClear()=runBlocking<Unit> {
        prepare()
        val c=context.container
        c.repository.ensureSeeded()
        val original=c.bookSelection.selected.value
        c.bookSelection.select("L1")
        val memo="合成手记-"+UUID.randomUUID().toString().take(8)
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                tap(text("记一笔"))
                text("金额（元）")
                text("记入：我的账本")
                text("输入金额后可保存")
                tap(text("收入"))
                tap(text("全部账户",true))
                text("选择账户")
                tap(text("现金"))
                for(key in listOf("1","2",".","9","9","9"))tap(text(key))
                contains("最多保留两位小数")
                tap(await("数字键盘删除"){it.contentDescription?.toString()=="删除"})
                text("12.99")
                tap(text("补充信息",true))
                val label=await("备注栏",scroll=true) {
                    it.text?.toString()=="备注（可留空）" && bounds(it).height()>24
                }
                val editor=generateSequence(label){it.parent}.firstOrNull {it.isEditable}
                val field=editor ?: label
                field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
                SystemClock.sleep(400)
                val note=await("备注栏"){it.text?.toString()=="备注（可留空）"}
                tap(generateSequence(note){it.parent}.firstOrNull {it.isEditable} ?: note)
                SystemClock.sleep(900)
                val image=ui.takeScreenshot()
                context.openFileOutput("keyboard-review.png",0).use { image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
                image.recycle()
                val deadline=SystemClock.uptimeMillis()+6500
                var imeShown=false
                while(!imeShown && SystemClock.uptimeMillis()<deadline) {
                    it.onActivity { activity->
                        imeShown=activity.window.decorView.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime())==true
                    }
                    if(!imeShown)SystemClock.sleep(120)
                }
                assertTrue("A real text keyboard is visible",imeShown)
                assertNull("Do not show the number pad together with the text keyboard",
                    find {it.contentDescription?.toString()=="删除"})
                fillFocused(memo)
                text("收入 ¥12.99")
                text("入账到：我的账本")
                text("账户：现金")
                text("保存")
                back()
                text("收入 ¥12.99")
                text("入账到：我的账本")
                text("账户：现金")
                assertTrue(c.db.txnDao().allNotDeleted().none {it.note==memo})
                tap(text("保存"))
                val saveEnd=SystemClock.uptimeMillis()+6500
                while(c.db.txnDao().allNotDeleted().none {it.note==memo} && SystemClock.uptimeMillis()<saveEnd)SystemClock.sleep(100)
                val row=c.db.txnDao().allNotDeleted().single {it.note==memo}
                assertEquals(1299L,row.amountMinor)
                assertEquals("L1",row.ledgerId)
                assertEquals("A1",row.accountId)
                assertEquals("INCOME",row.direction)
            }
        } finally {
            c.db.txnDao().allNotDeleted().filter {it.note==memo}.forEach {c.editor.softDelete(it.id,c.tokenStore.deviceId)}
            c.bookSelection.select(original)
        }
    }

    @Test fun settingsTasksAndWebPairInstructionsAreReachableWithoutConnecting()=runBlocking<Unit> {
        prepare()
        val c=context.container
        val before=c.repository.observeSyncState().first()
        ActivityScenario.launch(MainActivity::class.java).use {
            text("设置")
            ui.waitForIdle(250, 3000)
            tap(text("设置"))
            text("常用入口")
            tap(text("待确认账单"))
            text("待确认")
            val returnControl=await("待确认返回") {it.contentDescription?.toString()=="返回"}
            tap(returnControl)
            text("常用入口")
            tap(text("NAS 同步",true))
            tap(text("连接 NAS"))
            contains("NAS 网页面板（/panel/）")
            contains("连接与备份")
            contains("查看配对码")
            contains("家庭邀请码")
            assertNull(find {it.text?.toString()?.contains("容器日志") == true})
            tap(text("取消",true))
            tap(await("返回设置"){it.contentDescription?.toString()=="返回设置"})
            text("常用入口")
            text("账本和账户",true)
            text("同步与隐私",true)
            // A partially visible row during dock immersion can leave the viewport
            // again when the dock returns. Scroll to the footer and re-read both
            // bounds together after settling instead of retaining a stale node.
            for (step in 0..6) {
                // waitForIdle alone can return before the first scroll frame.
                SystemClock.sleep(1250)
                ui.waitForIdle(250, 3000)
                if (find { it.text?.toString()?.startsWith("版本 ")==true } != null) break
                val list=await("设置列表") { it.isScrollable && bounds(it).height()>=280 }
                if (!list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) break
            }
            val dock=await("底部设置页签") {it.text?.toString()=="设置" && bounds(it).top>bounds(ui.rootInActiveWindow).centerY()}
            val end=text("归账 Pro")
            val footer=await("版本号") { it.text?.toString()?.startsWith("版本 ")==true }
            assertTrue("Pro and the footer must both fit above the dock",
                bounds(end).bottom < bounds(footer).top && bounds(footer).bottom < bounds(dock).top)
        }
        assertEquals(before,c.repository.observeSyncState().first())
    }
}
