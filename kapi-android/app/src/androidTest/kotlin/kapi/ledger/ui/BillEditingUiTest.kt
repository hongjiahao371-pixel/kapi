package kapi.ledger.ui

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kapi.ledger.container
import kapi.ledger.auto.BillOverlayService
import kapi.ledger.data.AutoDraftEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.time.*
import java.time.format.DateTimeFormatter

/** Operates actual editable views and save buttons, on the isolated device ledger only. */
class BillEditingUiTest {
    @Test fun calculatorAndForeignCurrencyUseOneExistingRecord()=runBlocking<Unit> {
        check(ctx.packageName=="kapi.ledger.verify")
        ui.serviceInfo=ui.serviceInfo.apply {flags=flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS}
        val c=ctx.container;c.repository.ensureSeeded()
        val name="计算换汇验收"+UUID.randomUUID().toString().take(5)
        val row=c.editor.createTransaction(1094,"EXPENSE","A1",System.currentTimeMillis(),"L1",c.tokenStore.deviceId,merchant=name,externalKey="fx-ui-"+UUID.randomUUID())
        val scenario=ActivityScenario.launch(MainActivity::class.java)
        fun fill(description:String,value:String) {
            val labeled=await {it.contentDescription?.toString()?.contains(description)==true}
            var n=labeled
            while(n.actionList.none {it.id==AccessibilityNodeInfo.ACTION_SET_TEXT} && n.parent!=null)n=n.parent
            check(n.actionList.any {it.id==AccessibilityNodeInfo.ACTION_SET_TEXT}) {"Labeled field has no set-text action: $description"}
            check(n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply {putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value)}))
            SystemClock.sleep(250)
        }
        try {
            click(name);click("计算");click("清空")
            for(key in listOf("(","1","2","+","3",")","×","2"))click(key)
            capture("calculator-expression");click("使用金额")
            assertNotNull(await {it.isEditable && it.text?.toString()=="30.00"})
            click("外币换算");click("美元 USD")
            fill("外币原币金额","12.34");fill("外币换算汇率","6.6667")
            capture("foreign-currency-preview");click("使用并返回核对")
            assertNotNull(await {it.isEditable && it.text?.toString()=="82.27"})
            click("保存修改")
            val end=SystemClock.uptimeMillis()+6000
            while(SystemClock.uptimeMillis()<end && c.db.txnDao().byId(row.id)?.amountMinor!=8227L)SystemClock.sleep(80)
            val saved=requireNotNull(c.db.txnDao().byId(row.id))
            assertEquals(8227L,saved.amountMinor)
            val fx=requireNotNull(kapi.core.llm.CurrencyConversion.decode(saved.currencyConversionJson)).validate(saved.amountMinor)
            assertEquals("USD",fx.currency);assertEquals("12.34",fx.originalAmount)
            assertEquals(row.id,saved.id);assertEquals(row.externalKey,saved.externalKey)
            assertEquals(1,c.db.txnDao().allNotDeleted().count {it.externalKey==row.externalKey})
            click(name);capture("foreign-currency-reopened")
            click("USD 12.34 · 参考换算");click("已有人民币实际扣款")
            fill("人民币实际扣款","81.50")
            capture("foreign-currency-actual-preview");click("使用并返回核对")
            assertNotNull(await {it.isEditable && it.text?.toString()=="81.50"})
            click("取消")
            assertEquals(saved,c.db.txnDao().byId(row.id))
        } finally {scenario.close();c.editor.softDelete(row.id,c.tokenStore.deviceId)}
    }
    private val i=InstrumentationRegistry.getInstrumentation()
    private val ctx get()=i.targetContext
    private val ui get()=i.uiAutomation
    private fun find(test:(AccessibilityNodeInfo)->Boolean):AccessibilityNodeInfo? {
        ui.clearCache()
        fun visit(n:AccessibilityNodeInfo):AccessibilityNodeInfo? {
            if(n.packageName?.toString()==ctx.packageName && test(n))return n
            for(c in 0 until n.childCount)n.getChild(c)?.let {visit(it)?.let {return it}}
            return null
        }
        return (listOfNotNull(ui.rootInActiveWindow)+ui.windows.mapNotNull {it.root}).firstNotNullOfOrNull(::visit)
    }
    private fun await(test:(AccessibilityNodeInfo)->Boolean):AccessibilityNodeInfo {
        val end=SystemClock.uptimeMillis()+7000
        while(SystemClock.uptimeMillis()<end) {
            find(test)?.let {return it}
            val scroll=find {it.isScrollable}
            if(scroll!=null) {
                if(!scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                SystemClock.sleep(180)
            } else SystemClock.sleep(80)
        }
        val details=StringBuilder()
        fun dump(n:AccessibilityNodeInfo,depth:Int=0) {
            details.append(" ".repeat(depth)).append(n.className).append(" text=").append(n.text).append(" desc=").append(n.contentDescription).append(" editable=").append(n.isEditable).append('\n')
            for(c in 0 until n.childCount)n.getChild(c)?.let {dump(it,depth+1)}
        }
        ui.windows.mapNotNull {it.root}.forEach {dump(it)}
        ctx.openFileOutput("amount-ui-failure.txt",0).use {it.write(details.toString().toByteArray())}
        capture("amount-ui-failure")
        error("Missing editable UI")
    }
    private fun click(label:String) {
        var n=await {it.text?.toString()==label}
        while(!n.isClickable && n.parent!=null)n=n.parent
        check(n.performAction(AccessibilityNodeInfo.ACTION_CLICK));SystemClock.sleep(350)
    }
    private fun change(before:String,after:String) {
        val n=await {it.isEditable && it.text?.toString()==before}
        check(n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,Bundle().apply {putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,after)}))
        SystemClock.sleep(150)
    }
    private fun capture(name:String) {SystemClock.sleep(400);ui.takeScreenshot()?.let {bmp->ctx.openFileOutput(name+".png",0).use {bmp.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};bmp.recycle()}}

    @Test fun fullLedgerEditorSavesSameRecordAndCanCancelOrRejectBadAmount()=runBlocking<Unit> {
        check(ctx.packageName=="kapi.ledger.verify")
        ui.serviceInfo=ui.serviceInfo.apply {flags=flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS}
        val c=ctx.container;c.repository.ensureSeeded()
        val name="编辑验收"+UUID.randomUUID().toString().take(5);val at=System.currentTimeMillis()/1000*1000
        val fmt=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        fun date(v:Long)=fmt.format(Instant.ofEpochMilli(v).atZone(ZoneId.systemDefault()))
        val row=c.editor.createTransaction(1094,"EXPENSE","A1",at,"L1",c.tokenStore.deviceId,merchant=name,note="原备注",externalKey="fixture-$name")
        val scenario=ActivityScenario.launch(MainActivity::class.java)
        try {
            click(name);await {it.text?.toString()=="编辑账单"};capture("transaction-edit-overview")
            change("10.94","0");click("保存修改")
            assertEquals(row,c.db.txnDao().byId(row.id));assertNotNull(find {it.text?.toString()=="编辑账单"})
            click("取消");click(name);change("10.94","14.20");click("取消")
            assertEquals(row,c.db.txnDao().byId(row.id))
            click(name);change("10.94","12.99");change(name,name+"更正");change(date(at),date(at+60000));change("原备注","用户修正备注")
            capture("transaction-edit-before-save");click("保存修改")
            val end=SystemClock.uptimeMillis()+6000
            while(SystemClock.uptimeMillis()<end && c.db.txnDao().byId(row.id)?.amountMinor!=1299L)SystemClock.sleep(80)
            val saved=requireNotNull(c.db.txnDao().byId(row.id))
            assertEquals(1299L,saved.amountMinor);assertEquals(name+"更正",saved.merchant);assertEquals(at+60000,saved.occurredAt)
            assertEquals("用户修正备注",saved.note);assertEquals(row.externalKey,saved.externalKey);assertTrue(saved.hasPending)
            assertEquals(1,c.db.txnDao().allNotDeleted().count {it.externalKey==row.externalKey})
            click(name+"更正");capture("transaction-edit-reopened");assertNotNull(find {it.isEditable && it.text?.toString()=="12.99"});click("取消")
        } finally {scenario.close();c.editor.softDelete(row.id,c.tokenStore.deviceId)}
    }

    @Test fun categoryRoundTripPreservesUnsavedAmountAndCancellation()=runBlocking<Unit> {
        check(ctx.packageName=="kapi.ledger.verify")
        ui.serviceInfo=ui.serviceInfo.apply {flags=flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS}
        val c=ctx.container;c.repository.ensureSeeded()
        val name="分类往返"+UUID.randomUUID().toString().take(5)
        val row=c.editor.createTransaction(1825,"EXPENSE","A1",System.currentTimeMillis(),"L1",c.tokenStore.deviceId,merchant=name)
        val scenario=ActivityScenario.launch(MainActivity::class.java)
        try {
            click(name);change("18.25","18.50");click("分类");click("餐饮");click("正餐")
            await {it.text?.toString()=="编辑账单"};assertNotNull(find {it.isEditable&&it.text?.toString()=="18.50"})
            capture("transaction-edit-category-return");click("取消");assertEquals(row,c.db.txnDao().byId(row.id))
        } finally {scenario.close();c.editor.softDelete(row.id,c.tokenStore.deviceId)}
    }

    @Test fun overlayEditsAmountMerchantAndTimeBeforeOneConfirmation()=runBlocking<Unit> {
        check(ctx.packageName=="kapi.ledger.verify")
        ui.serviceInfo=ui.serviceInfo.apply {flags=flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS}
        val c=ctx.container;c.repository.ensureSeeded();val name="悬浮编辑"+UUID.randomUUID().toString().take(5)
        val id=UUID.randomUUID().toString();val at=System.currentTimeMillis()/1000*1000
        val fmt=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        fun date(v:Long)=fmt.format(Instant.ofEpochMilli(v).atZone(ZoneId.systemDefault()))
        val oldStyle=c.autoBookStore.popupStyle;c.autoBookStore.popupStyle="detailed"
        c.db.autoDraftDao().upsert(AutoDraftEntity(id,"L1",1094,"EXPENSE",at,merchant=name,accountId="A1",note="午餐",source="A11Y",confidence=.95,fingerprint=id,createdAt=at,rawText="账单详情\n商户全称 $name\n-10.94\n交易成功\n支付时间 ${date(at)}\n商品说明 午餐"))
        val scenario=ActivityScenario.launch(MainActivity::class.java)
        try {
            kapi.ledger.privacy.PrivacyStore(ctx).accept()
            check(kapi.ledger.privacy.PrivacyAccess.allowed)
            check(android.provider.Settings.canDrawOverlays(ctx))
            kapi.ledger.auto.ReceiptLiveDismissals.beginPage(ctx,"edit-"+id)
            i.runOnMainSync {BillOverlayService.show(ctx,id)}
            await {it.text?.toString()=="识别到一笔账单"};SystemClock.sleep(500)
            fun bounds(node:AccessibilityNodeInfo) = android.graphics.Rect().also(node::getBoundsInScreen)
            fun amount(value:String) = await {
                it.isVisibleToUser && it.contentDescription?.toString()=="编辑金额" && it.text?.toString()==value
            }
            val initialAmountHeight=bounds(amount("10.94")).height()
            val initialSignHeight=bounds(await {it.isVisibleToUser && it.text?.toString()=="-"}).height()
            val invalidAmount="请填写大于 0 的有效金额"
            change("10.94","");click("确认入账")
            assertNotNull(await {it.isVisibleToUser && it.text?.toString()==invalidAmount})
            assertNotNull(c.db.autoDraftDao().byId(id))
            click("计算金额");click("清空")
            assertNotNull(await {it.text?.toString()=="确认入账" && !it.isEnabled})
            assertNotNull(c.db.autoDraftDao().byId(id))
            for(key in listOf("1","2",".","9","9"))click(key)
            capture("overlay-calculator");click("使用金额")
            assertNotNull(amount("12.99"))
            assertNull("A valid calculation must clear only the old amount error",
                find {it.isVisibleToUser && it.text?.toString()==invalidAmount})
            change(name,name+"更正");change(date(at),date(at+60000))
            val editedTime=await {it.isVisibleToUser && it.contentDescription?.toString()=="编辑交易时间"}
            val timeLabel=await {it.isVisibleToUser && it.text?.toString()=="支付时间"}
            val config=ctx.resources.configuration
            if(config.fontScale>=1.25f || config.screenWidthDp<=350) {
                assertTrue("The large-text time label fits above its full-width field",
                    bounds(timeLabel).bottom<=bounds(editedTime).top+1)
            }
            assertEquals("The amount remains completely visible after editing the fields below",
                initialAmountHeight,bounds(amount("12.99")).height())
            assertEquals("The debit sign must not be cropped",initialSignHeight,
                bounds(await {it.isVisibleToUser && it.text?.toString()=="-"}).height())
            assertNull(find {it.isVisibleToUser && it.text?.toString()==invalidAmount})
            assertNotNull(c.db.autoDraftDao().byId(id))
            capture("overlay-edit-before-save");click("确认入账")
            val end=SystemClock.uptimeMillis()+6000
            while(SystemClock.uptimeMillis()<end && c.db.autoDraftDao().byId(id)!=null)SystemClock.sleep(80)
            val saved=c.db.txnDao().allNotDeleted().single {it.merchant==name+"更正"}
            assertEquals(1299L,saved.amountMinor);assertEquals(at+60000,saved.occurredAt);assertNull(c.db.autoDraftDao().byId(id))
            c.editor.softDelete(saved.id,c.tokenStore.deviceId)
        } finally {ctx.stopService(Intent(ctx,BillOverlayService::class.java));c.autoBookStore.popupStyle=oldStyle;c.db.autoDraftDao().delete(id);scenario.close()}
    }
}
