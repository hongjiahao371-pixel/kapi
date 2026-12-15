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
import kotlinx.coroutines.flow.first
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
    @Test fun categoryBadgesHaveColourAndWhiteInkAtNotificationSize() {
        check(ctx.packageName == "kapi.ledger.verify")
        val art = kapi.ledger.ui.CategoryArt
        val names = art.supportedNames.distinctBy { art.resource(it) }
        val samples = listOf("餐饮 / 买菜","正餐","交通","购物","红包","工资",null,"未知") +
            names.filterNot { it in setOf("买菜","正餐","交通","购物","红包","工资") }
        val sheet = android.graphics.Bitmap.createBitmap(8*84, ((samples.size+7)/8)*84,android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(sheet)
        canvas.drawColor(0xff18191e.toInt())
        samples.forEachIndexed { index, name ->
            val bitmap = ReceiptLiveNotification.badge(ctx, name, saved = index == 7)
            val size = bitmap.width
            val pixels = IntArray(size*size)
            bitmap.getPixels(pixels,0,size,0,0,size,size)
            val bg = bitmap.getPixel(size/2,size/10)
            assertEquals(0,bitmap.getPixel(0,0))
            assertTrue(name,bg != android.graphics.Color.BLACK && bg != android.graphics.Color.WHITE)
            assertTrue(name,pixels.count { it == bg } > pixels.size/3)
            assertTrue(name,pixels.count { it == android.graphics.Color.WHITE } > pixels.size/40)
            assertFalse(name,pixels.contains(android.graphics.Color.BLACK))
            val x = index%8*84+10
            val y = index/8*84+10
            canvas.drawBitmap(bitmap,null,android.graphics.Rect(x,y,x+64,y+64),android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            bitmap.recycle()
        }
        ctx.openFileOutput("badge-grid.png",0).use { sheet.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        sheet.recycle()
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
    @Test fun recordedDetailReopensAndOnlyExplicitDoubleTapAddsOneCopy() {
        check(ctx.packageName == "kapi.ledger.verify")
        kapi.ledger.privacy.PrivacyStore(ctx).accept()
        val c = ctx.container
        val store = c.autoBookStore
        val ledger = runBlocking { c.repository.ensureSeeded() }
        val previous = store.popupStyle
        val enabled = store.overlayConfirmEnabled
        val pkg = "com.tencent.mm"
        val id = UUID.randomUUID().toString()
        val provider = "450000000020260905" + (10000000000000L + System.nanoTime()%90000000000000L)
        val detail = "扫二维码付款-给示例生鲜\n-6.50\n当前状态 支付成功\n收款方备注 二维码收款\n支付方式 零钱\n支付时间 2026年09月05日 10:30:12\n交易单号 $provider\n账单服务"
        val now = System.currentTimeMillis()
        val evidence = kapi.core.auto.ReceiptEvidence.evaluate(pkg,detail,now)
        assertTrue(evidence.reason.name, evidence.detail && evidence.canPrompt)
        val original = kapi.ledger.data.TxnEntity(id, ledger, 650, "EXPENSE", "A1",
            occurredAt = requireNotNull(evidence.time).selectedAt, merchant = "已核对生鲜", categoryId = "cat-0",
            externalKey = requireNotNull(kapi.core.auto.PaymentId.importIdentity(detail)))
        val before = runBlocking { c.db.txnDao().aliveIds().toSet() }
        val drafts = runBlocking { c.db.autoDraftDao().observeAll().first().map { it.id }.toSet() }
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        fun open() {
            ReceiptLiveDismissals.beginPage(ctx, UUID.randomUUID().toString())
            val outcome = runBlocking { c.autoCapture.capture(AutoCapturePipeline.CaptureInput(
                kapi.core.auto.AutoBook.CaptureChannel.A11Y, pkg, detail, now)) }
            assertTrue(outcome.toString(),outcome is AutoCapturePipeline.Outcome.Ignored && outcome.duplicate && outcome.duplicateOf == id)
            assertTrue(store.claimRecordedDetail(id,evidence,now))
            BillOverlayService.showRecorded(ctx,detail,now,pkg,txnId=id)
            when (store.popupStyle) {
                AutoBookStore.POPUP_CAPSULE -> {
                    waitFor("missing recorded notification") { notification()?.actions?.lastOrNull()?.title == "再记一次" }
                    val card = checkNotNull(notification())
                    assertNull(ReceiptLiveNotification.currentDraftId(ctx))
                    assertEquals(listOf("关闭","再记一次"),card.actions.map { it.title.toString() })
                    val title = card.extras.getCharSequence(android.app.Notification.EXTRA_TITLE).toString()
                    assertEquals("¥6.50 · 已核对生鲜",title)
                    assertEquals("已记录",card.extras.getCharSequence(android.app.Notification.EXTRA_SUB_TEXT).toString())
                    assertNotNull(card.getLargeIcon())
                    val category = runBlocking { checkNotNull(c.db.categoryDao().byId("cat-0")).name }
                    assertTrue(card.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString().contains(category))
                    val redacted=checkNotNull(card.publicVersion)
                    assertFalse(redacted.extras.toString().contains("已核对生鲜"))
                    assertFalse(redacted.extras.toString().contains("6.50"))
                    if (ReceiptLiveCompatibility.promotionAllowed(ctx))
                        assertTrue(card.extras.getBoolean("android.requestPromotedOngoing") || ReceiptLiveNotification.promoted(ctx))
                    SystemClock.sleep(650)
                    inst.runOnMainSync { assertFalse(labels(overlay()).contains("再记一次")) }
                }
                AutoBookStore.POPUP_MINIMAL -> waitFor("missing compact recorded reminder") {
                    notification()==null && labels(overlay()).contains("已记录  ¥6.50") && !labels(overlay()).contains("再记一次")
                }
                else -> waitFor("recorded dialog absent") { labels(overlay()).contains("再记一次") && labels(overlay()).contains("已核对生鲜") && notification()==null }
            }
            assertFalse(store.claimRecordedDetail(id,evidence,now+5000))
        }
        fun controls(v: View):List<View> = if (v is ViewGroup)
            (0 until v.childCount).flatMap { controls(v.getChildAt(it)) } else listOf(v)
        fun action(label:String) = controls(checkNotNull(overlay())).filterIsInstance<TextView>().single { it.text == label }
        try {
            store.overlayConfirmEnabled = true
            store.popupStyle = AutoBookStore.POPUP_CAPSULE
            runBlocking { c.db.txnDao().upsertAll(listOf(original)) }
            store.anchorDupSession(listOf("draft"),now)
            store.retagDraftToTxn("draft",id)
            assertFalse(store.claimRecordedDetail(id,evidence,now+1))
            store.clearDupSession()
            assertFalse(store.claimRecordedDetail(id,kapi.core.auto.ReceiptEvidence.evaluate(pkg,"账单\n全部\n收入\n支出",now),now))
            assertFalse(store.claimRecordedDetail(id,kapi.core.auto.ReceiptEvidence.evaluate(pkg,"支付成功\n示例咖啡店\n12.50元\n付款方式 零钱\n完成",now),now))
            store.overlayConfirmEnabled=false
            assertFalse(store.claimRecordedDetail(id,evidence,now))
            store.overlayConfirmEnabled=true
            val wrong = original.copy(merchant = "示例生折")
            assertEquals("示例生鲜",ReceiptFieldReview.merchantDifference(wrong,evidence))
            for (mismatch in listOf(wrong.copy(amountMinor=651),wrong.copy(occurredAt=wrong.occurredAt+1000),
                wrong.copy(externalKey=wrong.externalKey+"0"), wrong.copy(externalKey=null),wrong.copy(deleted=true),
                wrong.copy(direction="INCOME"),original)) assertNull(ReceiptFieldReview.merchantDifference(mismatch,evidence))
            runBlocking { c.db.txnDao().upsertAll(listOf(wrong)) }
            fun compare() {
                ReceiptLiveDismissals.beginPage(ctx, UUID.randomUUID().toString())
                BillOverlayService.showRecorded(ctx,detail,now,pkg,txnId=id)
                waitFor("missing merchant review") { notification()?.actions?.any {it.title=="核对商户"} == true }
                val notice = checkNotNull(notification())
                assertEquals("再记一次", notice.actions.last().title)
                assertFalse(notice.publicVersion.extras.toString().contains("示例"))
                notice.actions.single { it.title == "核对商户" }.actionIntent.send()
                waitFor("missing merchant confirmation") { labels(overlay()).contains("确认更正") }
                assertEquals(wrong,runBlocking { c.db.txnDao().byId(id) })
            }
            compare()
            inst.runOnMainSync { action("保留原账").performClick() }
            waitFor("keep original") { overlay()==null }
            assertEquals(wrong,runBlocking { c.db.txnDao().byId(id) })
            ReceiptLiveDismissals.leavePage(ctx)
            compare()
            inst.runOnMainSync { val button = action("确认更正");repeat(2){button.performClick()} }
            waitFor("merchant corrected") { overlay()==null }
            val edited=runBlocking { checkNotNull(c.db.txnDao().byId(id)) }
            assertEquals("示例生鲜",edited.merchant)
            assertEquals(original.categoryId,edited.categoryId)
            assertEquals(original.amountMinor,edited.amountMinor)
            assertEquals(original.occurredAt,edited.occurredAt)
            assertEquals(original.accountId,edited.accountId)
            assertEquals(original.externalKey,edited.externalKey)
            assertEquals(before+id,runBlocking { c.db.txnDao().aliveIds().toSet() })
            assertEquals(drafts,runBlocking { c.db.autoDraftDao().observeAll().first().map { it.id }.toSet() })
            runBlocking { c.db.txnDao().upsertAll(listOf(original)) }
            ReceiptLiveDismissals.leavePage(ctx)
            open()
            shot("repeat")
            val first = checkNotNull(notification())
            first.contentIntent.send()
            first.actions.first().actionIntent.send()
            waitFor("close") { overlay()==null && notification()==null }
            assertEquals(before+id,runBlocking { c.db.txnDao().aliveIds().toSet() })
            store.clearDupSession()
            ReceiptLiveDismissals.leavePage(ctx)
            open()
            val second = checkNotNull(notification())
            val token = ReceiptLiveNotification.currentPresentationToken(ctx)
            first.actions.forEach { it.actionIntent.send() }
            SystemClock.sleep(450)
            assertEquals(token, ReceiptLiveNotification.currentPresentationToken(ctx))
            assertNotNull(notification())
            inst.runOnMainSync { assertFalse(labels(overlay()).contains("再记一次")) }
            ReceiptLiveDismissals.leavePage(ctx)
            waitFor("stale recorded prompt survived leave") { overlay()==null && notification()==null }
            second.actions.last().actionIntent.send()
            SystemClock.sleep(400)
            assertNull(overlay())
            assertEquals(before+id,runBlocking { c.db.txnDao().aliveIds().toSet() })
            assertFalse(store.claimRecordedDetail(id,evidence,now+10000))
            store.clearDupSession()
            ReceiptLiveDismissals.leavePage(ctx)
            store.popupStyle = AutoBookStore.POPUP_MINIMAL
            open()
            inst.runOnMainSync { action("×").performClick() }
            waitFor("close compact") { overlay()==null }
            store.clearDupSession()
            ReceiptLiveDismissals.leavePage(ctx)
            store.popupStyle = AutoBookStore.POPUP_DETAILED
            open()
            inst.runOnMainSync { action("关闭").performClick() }
            waitFor("close detailed") { overlay()==null }
            store.clearDupSession()
            ReceiptLiveDismissals.leavePage(ctx)
            store.popupStyle = AutoBookStore.POPUP_CAPSULE
            open()
            val repeat = checkNotNull(notification()).actions.last().actionIntent
            repeat.send()
            repeat.send()
            waitFor("repeat requires manual review") { notification()==null && labels(overlay()).contains("当前账单已记录") }
            assertEquals(before+id,runBlocking { c.db.txnDao().aliveIds().toSet() })
            inst.runOnMainSync {
                val amount=controls(checkNotNull(overlay())).single {it.contentDescription=="编辑金额"} as android.widget.EditText
                amount.setText("")
                action("再记一次").performClick()
                assertTrue(labels(overlay()).contains("请填写有效金额"))
                amount.setText("5.20")
                val button=action("再记一次")
                button.performClick()
                button.performClick()
            }
            waitFor("explicit save did not close") { overlay()==null }
            repeat.send()
            SystemClock.sleep(450)
            assertNull(overlay())
            assertNull(notification())
            runBlocking {
                val added=c.db.txnDao().allNotDeleted().filter { it.id !in before && it.id!=id }.single()
                assertEquals(520L,added.amountMinor)
                assertEquals("cat-0",added.categoryId)
                assertEquals("A1",added.accountId)
                assertNull(added.externalKey)
                assertEquals(original,c.db.txnDao().byId(id))
                assertEquals(drafts,c.db.autoDraftDao().observeAll().first().map { it.id }.toSet())
                assertFalse(store.claimRecordedDetail(id,evidence,now+15000))
            }
        } finally {
            ctx.stopService(Intent(ctx,BillOverlayService::class.java))
            inst.waitForIdleSync()
            runBlocking {
                val testRows = c.db.txnDao().allNotDeleted().filter { it.id !in before && it.merchant == original.merchant }
                c.db.txnDao().upsertAll(testRows.map { it.copy(deleted=true) })
            }
            store.clearDupSession()
            ReceiptLiveNotification.cancel(ctx)
            store.popupStyle=previous
            store.overlayConfirmEnabled=enabled
            scenario.close()
        }
    }
}
