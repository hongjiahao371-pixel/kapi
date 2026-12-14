package kapi.ledger.auto

import android.app.NotificationManager
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kapi.ledger.container
import kapi.ledger.data.AutoDraftEntity
import kapi.ledger.data.LedgerRepository
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ReceiptInlineReviewTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private suspend fun exercise(test:suspend (AutoDraftEntity,ReceiptInlineReview.Preview)->Unit) {
        check(context.packageName in setOf("kapi.ledger.verify","kapi.ledger.stockverify"))
        val c = context.container; c.repository.ensureSeeded()
        val now = System.currentTimeMillis()
        val d = AutoDraftEntity(UUID.randomUUID().toString(),LedgerRepository.DEFAULT_LEDGER_ID,1094,"EXPENSE",1791629330000,
            merchant="瑞幸咖啡核对测试"+UUID.randomUUID().toString().take(8).map { ('甲'.code+it.digitToInt(16)).toChar() }.joinToString(""),accountId="A1",source="A11Y",confidence=.95,
            fingerprint=UUID.randomUUID().toString(),createdAt=now,
            rawText="支付成功\n实付款 10.94\n商户 瑞幸咖啡\n支付时间 2026-10-10 18:48:50")
        c.db.autoDraftDao().upsert(d)
        val preview = ReceiptInlineReview.preview(context,d)
        assertNull(preview.warning)
        assertTrue("Verification notification permission must be granted",ReceiptLiveNotification.pending(context,d,preview.category,preview.account,preview=preview))
        val manager=context.getSystemService(NotificationManager::class.java)
        repeat(100) {
            if(manager.activeNotifications.none {it.id==ReceiptLiveNotification.ID}) delay(25)
        }
        try { test(d,preview) } finally {
            context.stopService(Intent(context,BillOverlayService::class.java)); ReceiptLiveNotification.cancel(context)
            c.db.autoDraftDao().delete(d.id)
            c.db.txnDao().allNotDeleted().filter { it.merchant == d.merchant }.forEach { c.db.txnDao().update(it.copy(deleted=true)) }
        }
    }
    @Test fun notificationModifyAndConfirmActionsReachEditorAndCommitOnlyOnce()=runBlocking<Unit> {
        exercise {d,p ->
            val manager=context.getSystemService(NotificationManager::class.java)
            val n=manager.activeNotifications.single{it.id==ReceiptLiveNotification.ID}.notification
            n.actions.single{it.title.toString()=="修改"}.actionIntent.send()
            val service=BillOverlayService::class.java.getDeclaredField("instance").apply{isAccessible=true}
            val root=BillOverlayService::class.java.getDeclaredField("root").apply{isAccessible=true}
            val end=android.os.SystemClock.uptimeMillis()+5000
            fun shown()=service.get(null)?.let{root.get(it) as? android.view.View}?.let{it.isAttachedToWindow && it.alpha>.99f}==true
            while(!shown() && android.os.SystemClock.uptimeMillis()<end) delay(40)
            assertTrue("Modify action must attach the real editor",shown())
            assertNotNull(context.container.db.autoDraftDao().byId(d.id))
            // Opening the editor cancels the old system card. Stale actions must
            // not commit behind an editing user. Re-present a fresh reviewed card.
            n.actions.single{it.title.toString()=="确认入账"}.actionIntent.send();delay(200)
            assertNotNull(context.container.db.autoDraftDao().byId(d.id))
            val fresh=ReceiptInlineReview.preview(context,requireNotNull(context.container.db.autoDraftDao().byId(d.id)))
            assertTrue(ReceiptLiveNotification.pending(context,d,fresh.category,fresh.account,preview=fresh))
            val confirm=ReceiptLiveNotification.confirmation(context,d.id,fresh.token)
            confirm.send()
            val deadline=android.os.SystemClock.uptimeMillis()+5000
            while(context.container.db.autoDraftDao().byId(d.id)!=null && android.os.SystemClock.uptimeMillis()<deadline) delay(50)
            assertNull(context.container.db.autoDraftDao().byId(d.id))
            confirm.send();delay(300)
            val stored=context.container.db.txnDao().allNotDeleted().filter{it.merchant==d.merchant}
            assertEquals(1,stored.size);assertEquals(d.amountMinor,stored.single().amountMinor)
        }
    }

    @Test fun deletedReceiptCardConfirmsOriginalIdentityExactlyOnce() = runBlocking<Unit> {
        exercise { original,_ ->
            val c=context.container
            val key="WECHAT_TXN:"+System.currentTimeMillis()+"0000000000"
            val text=original.rawText+"\n交易单号\n"+key.substringAfter(":")
            val old=c.editor.createTransaction(original.amountMinor,original.direction,requireNotNull(original.accountId),
                original.occurredAt,original.ledgerId,c.tokenStore.deviceId,merchant=original.merchant,externalKey=key,
                tags=listOf("保留标签"))
            c.editor.softDelete(old.id,c.tokenStore.deviceId)
            val draft=original.copy(rawText=text,restoreTxnId=old.id)
            c.db.autoDraftDao().upsert(draft)
            val preview=ReceiptInlineReview.preview(context,draft)
            assertNull(preview.warning)
            assertTrue(ReceiptLiveNotification.pending(context,draft,preview.category,preview.account,preview=preview))
            val result=ReceiptInlineReview.confirm(context,draft.id,preview.token)
            assertTrue(result is ReceiptInlineReview.Result.Saved)
            assertEquals(old.id,(result as ReceiptInlineReview.Result.Saved).txnId)
            val restored=requireNotNull(c.db.txnDao().byId(old.id))
            assertFalse(restored.deleted);assertEquals(old.tagsJson,restored.tagsJson)
            assertEquals(old.id,c.db.txnDao().byExternalKey(original.ledgerId,key,original.direction)?.id)
            assertEquals(ReceiptInlineReview.Result.Unchanged,ReceiptInlineReview.confirm(context,draft.id,preview.token))
            assertNull(c.db.autoDraftDao().byId(draft.id))
        }
    }

    @Test fun accountRestrictedToAnotherBookRequiresEditing() = runBlocking<Unit> {
        exercise { draft,_ ->
            val c=context.container
            val accountID="scoped-"+UUID.randomUUID()
            c.editor.saveAccount(kapi.ledger.data.AccountEntity(accountID,"L1","另一个账本的卡","DEBIT",ledgerScopeJson="[\"B2\"]"),"review")
            val blocked=draft.copy(accountId=accountID)
            c.db.autoDraftDao().upsert(blocked)
            val preview=ReceiptInlineReview.preview(context,blocked)
            assertEquals("付款账户需要核对",preview.warning)
            ReceiptLiveNotification.pending(context,blocked,preview.category,preview.account,preview=preview)
            assertTrue(ReceiptInlineReview.confirm(context,blocked.id,preview.token) is ReceiptInlineReview.Result.NeedsReview)
            assertNotNull(c.db.autoDraftDao().byId(blocked.id))
            assertTrue(c.db.txnDao().allNotDeleted().none {it.merchant==blocked.merchant})
        }
    }
    @Test fun alipayCardCanAcceptTheLabeledCreationTimeOnlyOnce() = runBlocking<Unit> {
        exercise { original, _ ->
            val c = context.container
            val capturedAt = System.currentTimeMillis()
            val timestamp = java.time.Instant.ofEpochMilli(capturedAt - 60000)
                .atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
            val raw = listOf("账单详情", original.merchant.orEmpty(), "支出10.94元", "交易成功",
                "创建时间", timestamp, "付款方式", "余额", "商品说明", "瑞幸咖啡").joinToString("\n")
            val at = requireNotNull(kapi.core.auto.TransactionTime.timestamp(timestamp))
            val draft = original.copy(originPackage = kapi.core.auto.AlipayPaymentResult.PACKAGE,
                rawText = raw, occurredAt = at, createdAt = capturedAt)
            for ((case, uncertain) in listOf(
                "unreadable payment time" to draft.copy(rawText = raw + "\n支付时间\n日期未读清"),
                "conflicting creation times" to draft.copy(rawText = raw + "\n创建时间\n2026-11-06 12:00:01"),
                "order time" to draft.copy(rawText = raw.replace("创建时间", "下单时间")),
                "draft time changed" to draft.copy(occurredAt = at + 60000),
            )) {
                assertNull(case, ReceiptFieldReview.forManualConfirmation(uncertain).creationTime)
                assertNotNull(case, ReceiptInlineReview.preview(context, uncertain).warning)
            }
            c.db.autoDraftDao().upsert(draft)
            assertTrue(ReceiptFieldReview.needsReview(draft))
            val preview = ReceiptInlineReview.preview(context, draft)
            assertNull("creation reference not accepted", preview.warning)
            assertEquals("创建时间（参考）", preview.timeLabel)
            assertTrue(ReceiptLiveNotification.pending(context, draft, preview.category, preview.account, preview = preview))
            val card = context.getSystemService(NotificationManager::class.java)
                .activeNotifications.single { it.id == ReceiptLiveNotification.ID }.notification
            assertTrue(card.actions.any { it.title.toString() == "按创建时间入账" })
            val result = ReceiptInlineReview.confirm(context, draft.id, preview.token)
            assertTrue(result is ReceiptInlineReview.Result.Saved)
            val saved = c.db.txnDao().allNotDeleted().single { it.merchant == draft.merchant }
            assertEquals(at, saved.occurredAt)
            assertEquals("CREATION", kapi.core.auto.TransactionTime.decode(saved.timeEvidenceJson)?.source)
            assertEquals(ReceiptInlineReview.Result.Unchanged, ReceiptInlineReview.confirm(context, draft.id, preview.token))
            assertNull(c.db.autoDraftDao().byId(draft.id))
        }
    }

    @Test fun doubleConfirmationCommitsExactlyOnce() = runBlocking<Unit> {
        exercise { d,p ->
            val results = coroutineScope { listOf(async(Dispatchers.IO) { ReceiptInlineReview.confirm(context,d.id,p.token) },
                async(Dispatchers.IO) { ReceiptInlineReview.confirm(context,d.id,p.token) }).awaitAll() }
            assertEquals(1,results.count { it is ReceiptInlineReview.Result.Saved })
            assertEquals(1,results.count { it == ReceiptInlineReview.Result.Unchanged })
            assertNull(context.container.db.autoDraftDao().byId(d.id))
            assertEquals(1,context.container.db.txnDao().allNotDeleted().count { it.merchant == d.merchant })
        }
    }
    @Test fun changedFieldsCannotBeSavedUsingOldCard() = runBlocking<Unit> {
        exercise { d,p ->
            val before = context.container.db.txnDao().allNotDeleted().map { it.id }.toSet()
            context.container.db.autoDraftDao().upsert(d.copy(amountMinor=2094))
            assertTrue(ReceiptInlineReview.confirm(context,d.id,p.token) is ReceiptInlineReview.Result.NeedsReview)
            assertNotNull(context.container.db.autoDraftDao().byId(d.id))
            assertEquals(before,context.container.db.txnDao().allNotDeleted().map { it.id }.toSet())
        }
    }
    @Test fun obsoleteCardCannotConfirmAfterNextReceiptArrives() = runBlocking<Unit> {
        exercise { d,p ->
            val next=d.copy(id=UUID.randomUUID().toString())
            ReceiptLiveNotification.pending(context,next,p.category,p.account)
            assertEquals(ReceiptInlineReview.Result.Unchanged,ReceiptInlineReview.confirm(context,d.id,p.token))
            assertNotNull(context.container.db.autoDraftDao().byId(d.id))
        }
    }
    @Test fun uncertainAccountTimeAndDuplicateRequireEditingWithoutImplicitSave() = runBlocking<Unit> {
        exercise { d,p ->
            for (uncertain in listOf(d.copy(accountId=null),d.copy(rawText="支付成功 10.94"),d.copy(likelyDuplicateOf="other"))) {
                val preview=ReceiptInlineReview.preview(context,uncertain)
                assertNotNull(preview.warning)
                context.container.db.autoDraftDao().upsert(uncertain)
                ReceiptLiveNotification.pending(context,uncertain,preview.category,preview.account,preview=preview)
                val n=context.getSystemService(NotificationManager::class.java).activeNotifications.single { it.id==ReceiptLiveNotification.ID }.notification
                assertTrue(n.actions.any { it.title.toString()=="确认入账" })
                assertFalse(n.actions.any { it.title.toString()=="稍后" })
                assertTrue(n.actions.any { it.title.toString()=="修改" })
                assertTrue(ReceiptInlineReview.confirm(context,d.id,p.token) is ReceiptInlineReview.Result.NeedsReview)
            }
            assertTrue(context.container.db.txnDao().allNotDeleted().none { it.merchant==d.merchant })
        }
    }
    @Test fun unclassifiedSuccessPageShowsCaptureClockAndConfirmsExactlyOnce() = runBlocking<Unit> {
        exercise { original,_ ->
            val now=System.currentTimeMillis()
            val d=original.copy(occurredAt=now/1000*1000,createdAt=now,merchant="Ann"+UUID.randomUUID(),
                rawText="支付成功\nAnn\n￥0.10\n完成",amountMinor=10)
            context.container.db.autoDraftDao().upsert(d)
            val p=ReceiptInlineReview.preview(context,d)
            assertNull(p.category);assertNull(p.warning);assertEquals("识别时间",p.timeLabel)
            ReceiptLiveNotification.pending(context,d,p.category,p.account,preview=p)
            val nm=context.getSystemService(NotificationManager::class.java)
            val end=android.os.SystemClock.uptimeMillis()+5000
            while(android.os.SystemClock.uptimeMillis()<end && nm.activeNotifications.firstOrNull { it.id==ReceiptLiveNotification.ID }
                    ?.notification?.extras?.getCharSequence("android.title")?.toString()?.contains(d.merchant.orEmpty())!=true)
                android.os.SystemClock.sleep(40)
            val n=nm.activeNotifications.single { it.id==ReceiptLiveNotification.ID }.notification
            assertTrue(n.extras.getCharSequence("android.title").toString().contains(d.merchant.orEmpty()))
            assertEquals(listOf("修改","确认入账"),n.actions.map { it.title.toString() })
            assertTrue(n.extras.getCharSequence("android.bigText").toString().contains("识别时间"))
            try {
                val result=ReceiptInlineReview.confirm(context,d.id,p.token)
                assertTrue(result is ReceiptInlineReview.Result.Saved)
                val txn=context.container.db.txnDao().allNotDeleted().single { it.merchant==d.merchant }
                assertNull(txn.categoryId);assertEquals(d.occurredAt,txn.occurredAt);assertEquals(10L,txn.amountMinor)
                assertEquals(ReceiptInlineReview.Result.Unchanged,ReceiptInlineReview.confirm(context,d.id,p.token))
            } finally {
                context.container.db.txnDao().allNotDeleted().filter { it.merchant==d.merchant }.forEach {
                    context.container.db.txnDao().update(it.copy(deleted=true))
                }
            }
        }
    }
    @Test fun malformedDateCannotBeAcceptedAsCaptureClock() = runBlocking<Unit> {
        exercise { d,_ ->
            val now=System.currentTimeMillis()
            val malformed=d.copy(occurredAt=now/1000*1000,createdAt=now,rawText="支付成功\n支付时间：2026年99月99日 12:00:00\n￥10.94")
            assertNotNull(ReceiptInlineReview.preview(context,malformed).warning)
        }
    }

    @Test fun essentialMissingFieldConfirmOpensEditorWithoutSaving() = runBlocking<Unit> {
        exercise { original,_ ->
            val d=original.copy(accountId=null)
            val c=context.container;val before=c.db.txnDao().allNotDeleted().map { it.id }.toSet()
            c.db.autoDraftDao().upsert(d)
            val p=ReceiptInlineReview.preview(context,d);assertNotNull(p.warning)
            ReceiptLiveNotification.pending(context,d,p.category,p.account,preview=p)
            ReceiptLiveNotification.confirmation(context,d.id,p.token).send()
            val service=BillOverlayService::class.java.getDeclaredField("instance").apply { isAccessible=true }
            val root=BillOverlayService::class.java.getDeclaredField("root").apply { isAccessible=true }
            val end=android.os.SystemClock.uptimeMillis()+5000
            fun shown()=service.get(null)?.let { root.get(it) as? android.view.View }
                ?.let { it.isAttachedToWindow && it.alpha>.99f }==true
            while(!shown() && android.os.SystemClock.uptimeMillis()<end) android.os.SystemClock.sleep(40)
            assertTrue("Missing account confirmation must open the editor",shown())
            assertNotNull(c.db.autoDraftDao().byId(d.id))
            assertEquals(before,c.db.txnDao().allNotDeleted().map { it.id }.toSet())
        }
    }

    @Test fun categoryPathIsVisibleAndParentRenameInvalidatesOldCard()=runBlocking<Unit> {
        exercise { d,p ->
            assertEquals("餐饮 / 咖啡茶饮",p.category)
            val n=context.getSystemService(NotificationManager::class.java).activeNotifications.single {it.id==ReceiptLiveNotification.ID}.notification
            assertTrue(n.extras.getCharSequence("android.bigText").toString().contains("分类：餐饮 / 咖啡茶饮"))
            val c=context.container
            val category=c.db.categoryDao().byId(p.categoryId!!)!!
            val parent=c.db.categoryDao().byId(category.parentId!!)!!
            val ruleId="path-review-"+UUID.randomUUID()
            c.db.categoryRuleDao().upsert(kapi.ledger.data.CategoryRuleEntity(ruleId,d.ledgerId,"MERCHANT_EXACT",d.merchant!!,category.id,0))
            try {
                c.db.categoryDao().upsertAll(listOf(parent.copy(name="餐食")))
                assertEquals("餐食 / 咖啡茶饮",ReceiptInlineReview.preview(context,d).category)
                assertTrue(ReceiptInlineReview.confirm(context,d.id,p.token) is ReceiptInlineReview.Result.NeedsReview)
            } finally {c.db.categoryDao().upsertAll(listOf(parent));c.db.categoryRuleDao().delete(ruleId)}
        }
    }
    @Test fun missingMerchantCannotConfirmBlindlyInsideCard()=runBlocking<Unit> {
        exercise { original,_ ->
            val d=original.copy(merchant=null)
            val c=context.container;c.db.autoDraftDao().upsert(d)
            val p=ReceiptInlineReview.preview(context,d)
            assertEquals("商户名称需要核对",p.warning)
            ReceiptLiveNotification.pending(context,d,p.category,p.account,preview=p)
            assertTrue(ReceiptInlineReview.confirm(context,d.id,p.token) is ReceiptInlineReview.Result.NeedsReview)
            assertNotNull(c.db.autoDraftDao().byId(d.id))
        }
    }
}
