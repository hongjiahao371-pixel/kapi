package kapi.ledger.auto

import android.app.NotificationManager
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kapi.ledger.container
import kapi.ledger.data.AutoDraftEntity
import kapi.ledger.data.LedgerRepository
import kapi.ledger.ui.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ReceiptSwitchTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext
    private val field = BillOverlayService::class.java.getDeclaredField("root").apply { isAccessible = true }
    private val instance = BillOverlayService::class.java.getDeclaredField("instance").apply { isAccessible = true }
    private val raw = "交易详情\n示例停车场\n-5.00\n当前状态 支付成功\n支付时间 2026年11月04日 13:20:21\n商品 停车费\n支付方式 零钱\n交易单号 4500000000202611040000000001"
    private fun overlay() = instance.get(null)?.let { field.get(it) as? View }
    private fun labels(v: View?): String = when(v) {
        is TextView -> v.text.toString()
        is ViewGroup -> (0 until v.childCount).joinToString { labels(v.getChildAt(it)) }
        else -> ""
    }
    private fun waitFor(message:String, check:()->Boolean) {
        val end = SystemClock.uptimeMillis()+7500
        while(SystemClock.uptimeMillis()<end) {
            var ok=false
            inst.runOnMainSync { ok=check() }
            if(ok)return
            SystemClock.sleep(35)
        }
        fail(message)
    }
    private fun notification()=ctx.getSystemService(NotificationManager::class.java).activeNotifications
        .firstOrNull { it.id==ReceiptLiveNotification.ID }?.notification
    private fun shot(name:String){
        SystemClock.sleep(450)
        val bitmap=checkNotNull(inst.uiAutomation.takeScreenshot())
        try { ctx.openFileOutput("visit-$name.png",0).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) } }
        finally { bitmap.recycle() }
    }
    private fun exercise(save:Boolean=false, checks:(AutoDraftEntity)->Unit) {
        check(ctx.packageName=="kapi.ledger.verify")
        kapi.ledger.privacy.PrivacyStore(ctx).accept()
        val c=ctx.container
        runBlocking { c.repository.ensureSeeded() }
        val now=System.currentTimeMillis()
        val draft=AutoDraftEntity(UUID.randomUUID().toString(),LedgerRepository.DEFAULT_LEDGER_ID,
            1250,"EXPENSE",now,merchant="示例咖啡店",accountId="A1",source="A11Y",confidence=.95,
            fingerprint=UUID.randomUUID().toString(),createdAt=now,originPackage="com.tencent.mm",
            rawText="支付成功\n示例咖啡店\n12.50元\n付款方式 零钱\n完成")
        val original=runBlocking { c.db.txnDao().allNotDeleted().map { it.id }.toSet() }
        val prior=c.autoBookStore.popupStyle
        c.autoBookStore.popupStyle=AutoBookStore.POPUP_CAPSULE
        val scenario=ActivityScenario.launch(MainActivity::class.java)
        try {
            ReceiptLiveNotification.cancel(ctx)
            runBlocking {c.db.autoDraftDao().upsert(draft)}
            ReceiptLiveDismissals.beginPage(ctx,"visit-"+draft.id)
            BillOverlayService.show(ctx,draft.id)
            waitFor("pending receipt missing") { notification()!=null && ReceiptLiveNotification.currentDraftId(ctx)==draft.id }
            checks(draft)
            runBlocking {
                if(save) assertNull(c.db.autoDraftDao().byId(draft.id)) else assertNotNull(c.db.autoDraftDao().byId(draft.id))
                val added=c.db.txnDao().allNotDeleted().filter { it.id !in original }
                assertEquals(if(save) 1 else 0,added.size)
                if(save) {
                    assertEquals(1350L,added.single().amountMinor)
                    assertEquals(draft.merchant,added.single().merchant)
                    c.db.txnDao().update(added.single().copy(deleted=true))
                }
            }
        } finally {
            ctx.stopService(Intent(ctx,BillOverlayService::class.java))
            inst.waitForIdleSync()
            ReceiptLiveNotification.cancel(ctx)
            runBlocking {c.db.autoDraftDao().delete(draft.id)}
            c.autoBookStore.popupStyle=prior
            scenario.close()
        }
    }
    @Test fun recordedReplacesPendingWithoutDeletingDraft()=exercise {
        shot("pending")
        ReceiptLiveDismissals.beginPage(ctx,"visit-b")
        BillOverlayService.showRecorded(ctx,raw,System.currentTimeMillis(),"com.tencent.mm")
        waitFor("recorded prompt missing") { labels(overlay()).contains("当前账单已记录") }
        shot("recorded")
        assertNull("previous pending notification survived",notification())
        assertNull(ReceiptLiveNotification.currentDraftId(ctx))
    }
    @Test fun oldActionDoesNotOpenOnAnotherReceipt()=exercise {
        val edit=checkNotNull(notification()).actions.first().actionIntent
        ReceiptLiveDismissals.beginPage(ctx,"visit-b")
        BillOverlayService.showRecorded(ctx,raw,System.currentTimeMillis(),"com.tencent.mm")
        waitFor("recorded prompt missing") { labels(overlay()).contains("当前账单已记录") }
        runCatching { edit.send() }
        SystemClock.sleep(850)
        inst.runOnMainSync { assertTrue("obsolete edit action displayed another receipt",labels(overlay()).contains("当前账单已记录")) }
    }
    @Test fun oldNotificationCannotControlNewVisitToSameDraft()=exercise { draft->
        val old=checkNotNull(notification())
        val token=ReceiptLiveNotification.currentPresentationToken(ctx)
        ReceiptLiveDismissals.leavePage(ctx)
        waitFor("left") { notification()==null && overlay()==null }
        ReceiptLiveDismissals.beginPage(ctx,"second")
        BillOverlayService.show(ctx,draft.id)
        waitFor("new visit") { notification()!=null && ReceiptLiveNotification.currentPresentationToken(ctx)!=token }
        val current=checkNotNull(ReceiptLiveNotification.currentPresentationToken(ctx))
        old.actions.forEach {runCatching {it.actionIntent.send()}}
        SystemClock.sleep(850)
        assertEquals(current,ReceiptLiveNotification.currentPresentationToken(ctx))
        assertNotNull(notification())
    }
    @Test fun editAmountSavesOnceInTheSameWindow()=exercise(save=true) {
        checkNotNull(notification()).actions.first().actionIntent.send()
        waitFor("editor"){labels(overlay()).contains("识别到一笔账单")}
        val attached=checkNotNull(overlay())
        fun controls(v: View):List<View> = if (v is ViewGroup)
            (0 until v.childCount).flatMap { controls(v.getChildAt(it)) } else listOf(v)
        inst.runOnMainSync {
            val fields=controls(attached)
            (fields.single { it.contentDescription=="编辑金额" } as android.widget.EditText).setText("13.50")
            fields.filterIsInstance<android.widget.CheckBox>().firstOrNull { it.contentDescription=="确认交易时间" }?.isChecked=true
            val button=fields.filterIsInstance<TextView>().single { it.text=="确认入账" }
            button.performClick()
            button.performClick()
        }
        waitFor("saved in same editor") { overlay()===attached && labels(attached).contains("已入账  ¥13.50") }
        shot("saved")
        waitFor("success message must close") { overlay()==null && notification()==null }
    }

    @Test fun leavingUntouchedDetailRemovesWindowAndRetainsDraft()=exercise { draft ->
        ReceiptLiveNotification.cancel(ctx)
        ctx.container.autoBookStore.popupStyle=AutoBookStore.POPUP_DETAILED
        BillOverlayService.show(ctx,draft.id)
        waitFor("untouched detail") { labels(overlay()).contains("识别到一笔账单") }
        shot("detail")
        ReceiptLiveDismissals.leavePage(ctx)
        waitFor("untouched detail still visible") { overlay()==null && notification()==null }
    }

    @Test fun activeEditSurvivesPageChange()=exercise {
        checkNotNull(notification()).actions.first().actionIntent.send()
        waitFor("editor"){labels(overlay()).contains("识别到一笔账单")}
        ReceiptLiveDismissals.beginPage(ctx,"another")
        BillOverlayService.showRecorded(ctx,raw,System.currentTimeMillis(),"com.tencent.mm")
        SystemClock.sleep(850)
        inst.runOnMainSync {assertTrue(labels(overlay()).contains("识别到一笔账单"))}
    }
}
