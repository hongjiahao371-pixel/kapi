package kapi.ledger.ui

import android.app.UiAutomation
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kapi.ledger.auto.AutoBookStore
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class WalletCaptureSettingsUiTest {
    private val i=InstrumentationRegistry.getInstrumentation()
    private val ctx get()=i.targetContext
    private val ui get()=i.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private fun nodes(): List<AccessibilityNodeInfo> {
        ui.clearCache()
        val out=mutableListOf<AccessibilityNodeInfo>()
        fun walk(n:AccessibilityNodeInfo) {out+=n;for(index in 0 until n.childCount)n.getChild(index)?.let(::walk)}
        ui.rootInActiveWindow?.let(::walk);return out
    }
    private fun find(label:String)=nodes().firstOrNull {it.isVisibleToUser && (it.text?.toString()==label || it.contentDescription?.toString()==label)}
    private fun await(label:String):AccessibilityNodeInfo {
        val end=SystemClock.uptimeMillis()+7000
        while(SystemClock.uptimeMillis()<end) {find(label)?.let{return it};SystemClock.sleep(80)}
        error("Missing $label: ${nodes().map{it.text}}")
    }
    private fun tap(label:String) {
        var node=await(label)
        while(!node.isClickable && node.parent!=null)node=node.parent
        assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK));SystemClock.sleep(250)
    }
    private fun shot(name:String) {
        val bitmap=ui.takeScreenshot()!!
        try {File(ctx.filesDir,"wallet-capture-settings-$name.png").outputStream().use{bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}} finally {bitmap.recycle()}
    }
    private fun seek(label:String):AccessibilityNodeInfo {
        repeat(11) {
            find(label)?.let{return it}
            val root=ui.rootInActiveWindow ?: error("No synthetic UI root")
            val d=android.graphics.Rect().also(root::getBoundsInScreen)
            android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(
                "input swipe "+d.centerX()+" "+(d.top+d.height()*79/100)+" "+d.centerX()+" "+(d.top+d.height()*40/100)+" 350"
            )).use{it.readBytes()}
            SystemClock.sleep(250)
        }
        return await(label)
    }
    private fun tapReachable(label:String,exactDescription:Boolean=false) {
        // Prefer Switch semantics (avoid selecting the label sibling for this case).
        val found=seek(label)
        val exact=if(exactDescription) nodes().firstOrNull{it.contentDescription?.toString()==label && it.className?.toString()?.contains("Switch")==true} else null
        if(exactDescription) {
            val r=android.graphics.Rect().also((exact ?: found)::getBoundsInScreen)
            val root=android.graphics.Rect().also(checkNotNull(ui.rootInActiveWindow)::getBoundsInScreen)
            val x=if(exact!=null) r.centerX() else root.left+root.width()*85/100
            android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand("input tap "+x+" "+r.centerY())).use{it.readBytes()}
        } else {
            var node=found
            while(!node.isClickable && node.parent!=null) node=node.parent
            assertTrue("Click "+label,node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        }
        SystemClock.sleep(420)
    }
    @Test fun screenModesPersistAndStylesNeverChangeEntryChoice() {
        check(ctx.packageName=="kapi.ledger.verify" && android.os.Build.VERSION.SDK_INT>=30)
        val store=AutoBookStore(ctx)
        val prefs=ctx.getSharedPreferences("kapi_auto",android.content.Context.MODE_PRIVATE)
        val before=prefs.all.toMap()
        val previousConsent=kapi.ledger.privacy.PrivacyAccess.allowed
        val privacy=kapi.ledger.privacy.PrivacyStore(ctx)
        fun present(s:ActivityScenario<MainActivity>,dark:Boolean) {
            s.onActivity { a-> a.setContent { KapiTheme(dark=dark) {
                Column(Modifier.fillMaxSize().background(Paper).systemBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
                    AutoBookSection(store,{})
                }
            }}}
            await("识别方式")
        }
        try {
            privacy.accept()
            store.screenReadMode=AutoBookStore.READ_TEXT_FIRST
            store.autoBookEligibleDrafts=false
            ActivityScenario.launch(MainActivity::class.java).use { s->
                present(s,false)
                tapReachable("截图优先")
                assertEquals(AutoBookStore.READ_IMAGE_FIRST,AutoBookStore(ctx).screenReadMode)
                assertFalse("Recognition changed automatic entry",AutoBookStore(ctx).autoBookEligibleDrafts)
            }
            ActivityScenario.launch(MainActivity::class.java).use {s->
                present(s,true)
                assertEquals(AutoBookStore.READ_IMAGE_FIRST,AutoBookStore(ctx).screenReadMode)
                tapReachable("仅读文字")
                assertEquals(AutoBookStore.READ_TEXT_ONLY,AutoBookStore(ctx).screenReadMode)
                assertFalse(AutoBookStore(ctx).allowAutomaticScreenshot)
                seek("自动截图只在内存中处理，不保存到相册、不上传。相册手动选图不受此设置影响。")
                shot("text-only")
                tapReachable("符合条件时自动入账",true)
                assertTrue(AutoBookStore(ctx).autoBookEligibleDrafts)
                tapReachable("顶部简约提醒")
                assertEquals(AutoBookStore.POPUP_MINIMAL,AutoBookStore(ctx).popupStyle)
                assertTrue(AutoBookStore(ctx).autoBookEligibleDrafts)
                tapReachable("底部详细提醒")
                assertEquals(AutoBookStore.POPUP_DETAILED,AutoBookStore(ctx).popupStyle)
                assertTrue(AutoBookStore(ctx).autoBookEligibleDrafts)
            }
            ActivityScenario.launch(MainActivity::class.java).use {s->
                present(s,false)
                assertEquals(AutoBookStore.READ_TEXT_ONLY,AutoBookStore(ctx).screenReadMode)
                assertTrue(AutoBookStore(ctx).autoBookEligibleDrafts)
                tapReachable("文字优先（推荐）")
                assertTrue(AutoBookStore(ctx).allowAutomaticScreenshot)
                tapReachable("符合条件时自动入账",true)
                assertFalse(AutoBookStore(ctx).autoBookEligibleDrafts)
                tapReachable("顶部简约提醒")
                assertFalse(AutoBookStore(ctx).autoBookEligibleDrafts)
                tapReachable("底部详细提醒")
                assertFalse(AutoBookStore(ctx).autoBookEligibleDrafts)
                tapReachable("不弹窗")
                assertFalse(AutoBookStore(ctx).overlayConfirmEnabled)
                assertFalse(AutoBookStore(ctx).autoBookEligibleDrafts)
                shot("presentation")
            }
        } finally {
            val e=prefs.edit().clear()
            for((k,v) in before) when(v) {
                is Boolean -> e.putBoolean(k,v)
                is Int -> e.putInt(k,v)
                is Long -> e.putLong(k,v)
                is Float -> e.putFloat(k,v)
                is String -> e.putString(k,v)
                is Set<*> -> e.putStringSet(k,v.filterIsInstance<String>().toSet())
            }
            e.commit()
            if(!previousConsent) privacy.useLocalOnly()
        }
    }
}
