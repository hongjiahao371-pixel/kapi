package kapi.ledger.auto

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kapi.core.auto.AutoBook
import kapi.core.auto.WechatPaymentResult
import kapi.core.llm.CurrencyConversion
import kapi.ledger.container
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.UUID

/** Actual service window: currency choice -> conversion -> amount correction -> one ledger write. */
class CurrencyOverlayAcceptanceTest {
    @Test fun yenOverlayKeepsOriginalMoneyAndSavesActualCnyOnlyOnce()=runBlocking<Unit> {
        val inst=InstrumentationRegistry.getInstrumentation();val ctx=inst.targetContext
        check(ctx.packageName=="kapi.ledger.verify")
        val c=ctx.container;check(!c.tokenStore.isPaired) {"This acceptance must not connect to any NAS"}
        c.repository.ensureSeeded();val oldA11y=c.autoBookStore.accessibilityEnabled;val oldWatch=c.autoBookStore.watchedPackages
        c.autoBookStore.accessibilityEnabled=true;c.autoBookStore.watchedPackages=oldWatch+WechatPaymentResult.PACKAGE
        val oldStyle=c.autoBookStore.popupStyle;c.autoBookStore.popupStyle=AutoBookStore.POPUP_DETAILED
        val ui=inst.uiAutomation;ui.serviceInfo=ui.serviceInfo.apply {flags=flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS}
        val name="星巴克外币验收"+UUID.randomUUID().toString().take(6)
        val now=System.currentTimeMillis()/1000*1000
        val day=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").format(Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()))
        val raw="交易详情\n商户全称 $name\n¥1,000\n当前状态 支付成功\n支付时间 $day\n商品说明 星巴克拿铁\n支付方式 零钱"
        val input=AutoCapturePipeline.CaptureInput(AutoBook.CaptureChannel.A11Y,WechatPaymentResult.PACKAGE,raw,now)
        val outcome=c.autoCapture.capture(input)
        check(outcome is AutoCapturePipeline.Outcome.Drafted) {outcome.toString()}
        val result=outcome
        val accounts=c.db.accountDao().allForPush();var savedID:String?=null
        val scenario=ActivityScenario.launch(kapi.ledger.ui.MainActivity::class.java)
        fun find(label:String):AccessibilityNodeInfo {
            val end=SystemClock.uptimeMillis()+7000
            while(SystemClock.uptimeMillis()<end) {
                ui.clearCache();val roots=listOfNotNull(ui.rootInActiveWindow)+ui.windows.mapNotNull {it.root}
                var scroll:AccessibilityNodeInfo?=null
                fun visit(n:AccessibilityNodeInfo):AccessibilityNodeInfo? {
                    if(n.packageName?.toString()==ctx.packageName) {
                        if(n.text?.toString()==label || n.contentDescription?.toString()==label)return n
                        if(n.isScrollable)scroll=n
                    }
                    for(i in 0 until n.childCount)n.getChild(i)?.let {visit(it)?.let {return it}}
                    return null
                }
                roots.firstNotNullOfOrNull(::visit)?.let {return it}
                scroll?.let {if(!it.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))it.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)}
                SystemClock.sleep(100)
            };error("Missing currency overlay field $label")
        }
        fun click(label:String){var n=find(label);while(!n.isClickable && n.parent!=null)n=n.parent;assertTrue(label,n.performAction(AccessibilityNodeInfo.ACTION_CLICK));SystemClock.sleep(180)}
        fun change(label:String,value:String) {assertTrue(find(label).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply {putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value)}));SystemClock.sleep(120)}
        try {
            assertEquals(0L,c.db.autoDraftDao().byId(result.draftId)!!.amountMinor)
            inst.runOnMainSync {BillOverlayService.show(ctx,result.draftId)}
            find("核对币种与金额");assertFalse(find("使用币种换算").isEnabled)
            click("选择币种 JPY");change("外币换算汇率","0.05");click("使用币种换算")
            find("识别到一笔账单")
            val converted=c.db.autoDraftDao().byId(result.draftId)!!
            assertEquals(5000L,converted.amountMinor);assertEquals("JPY",CurrencyConversion.decode(converted.currencyConversionJson)?.currency)
            change("编辑金额","49.00")
            ui.takeScreenshot()?.let {bitmap->ctx.openFileOutput("currency-overlay-before-confirm.png",0).use {bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()}
            click("确认入账")
            val end=SystemClock.uptimeMillis()+7000
            while(c.db.autoDraftDao().byId(result.draftId)!=null && SystemClock.uptimeMillis()<end)SystemClock.sleep(100)
            val saved=c.db.txnDao().allNotDeleted().single {it.merchant==name};savedID=saved.id
            val fx=CurrencyConversion.decode(saved.currencyConversionJson)!!
            assertEquals(4900L,saved.amountMinor);assertEquals("SETTLED",fx.kind);assertEquals("1000",fx.originalAmount)
            repeat(5){assertTrue(c.autoCapture.capture(input) is AutoCapturePipeline.Outcome.Ignored)}
            assertEquals(1,c.db.txnDao().allNotDeleted().count {it.merchant==name})
            assertEquals(accounts,c.db.accountDao().allForPush())
        } finally {
            ctx.stopService(Intent(ctx,BillOverlayService::class.java));c.autoBookStore.popupStyle=oldStyle;c.autoBookStore.accessibilityEnabled=oldA11y;c.autoBookStore.watchedPackages=oldWatch
            c.db.autoDraftDao().delete(result.draftId)
            // Delete only this test-owned record, never another verification row.
            c.db.txnDao().allNotDeleted().filter {it.merchant==name}.forEach {c.db.openHelper.writableDatabase.execSQL("DELETE FROM txn WHERE id=?",arrayOf(it.id))}
            scenario.close()
        }
    }
}
