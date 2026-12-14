package kapi.ledger.auto

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kapi.ledger.data.KapiDatabase
import kapi.ledger.data.LedgerRepository
import kapi.ledger.sync.LocalEditWriter
import kapi.core.auto.AutoBook
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*

class AppEntryPolicyTest {
    @Test fun offBlocksLegacyAndKeepsTransferForIndividualReview() = runBlocking<Unit> {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        check(ctx.packageName == "kapi.ledger.verify")
        val privacy = kapi.ledger.privacy.PrivacyStore(ctx)
        val consent = kapi.ledger.privacy.PrivacyAccess.allowed
        privacy.accept()
        val db = Room.inMemoryDatabaseBuilder(ctx, KapiDatabase::class.java).build()
        val store = AutoBookStore(ctx)
        val prefs = ctx.getSharedPreferences("kapi_auto", android.content.Context.MODE_PRIVATE)
        val originalPrefs = prefs.all.toMap()
        val writer = LocalEditWriter(db)
        val repo = LedgerRepository(db, writer)
        try {
            prefs.edit().clear().commit()
            store.autoBookEligibleDrafts = false
            store.autoPostHighConfidence = true
            assertFalse(store.allowLegacyHighConfidenceEntry)
            store.popupStyle = AutoBookStore.POPUP_MINIMAL
            assertFalse(store.autoBookEligibleDrafts)
            repo.ensureSeeded()
            val at = System.currentTimeMillis()
            val ts = java.time.Instant.ofEpochMilli(at - 5000).atZone(java.time.ZoneId.of("Asia/Shanghai"))
                .format(java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss"))
            val text = "转账收款到余额宝\n商品说明\n账户余额\n付款方式\n$ts\n$ts\n交易时间\n交易成功\n121.00元\n余额宝"
            // Starting at the validated self-transfer handler isolates the app-side debit gate
            // from wallet layout detection and receipt-specific freshness checks.
            val transfer = kapi.core.auto.OwnAccount.judge(text.lines()) as kapi.core.auto.OwnAccount.Verdict.SelfTransfer
            val pipeline = AutoCapturePipeline(db, repo, writer, store) { "fixture-device" }
            val result = pipeline.routeRecognizedSelfTransfer(transfer, 12_100L, at,
                repo.defaultLedgerId(), text, "isolated-fixture-transfer", "com.eg.android.AlipayGphone",
                AutoBook.CaptureChannel.A11Y) {}
            assertTrue("Expected typed transfer draft, got $result", result is AutoCapturePipeline.Outcome.Drafted)
            val id = (result as AutoCapturePipeline.Outcome.Drafted).draftId
            val draft = requireNotNull(db.autoDraftDao().byId(id))
            assertEquals(TransferDraftReview.DIRECTION, draft.direction)
            assertTrue(CaptureEntryPolicy.needsIndividualReview(draft))
            assertTrue(CaptureEntryPolicy.needsIndividualReview(draft.copy(direction = "UNKNOWN")))
            assertTrue(CaptureEntryPolicy.needsIndividualReview(draft.copy(direction = "EXPENSE", sources = "A11Y,MANUAL_DIRECTION")))
            assertTrue(db.txnDao().allNotDeleted().isEmpty())
            val saved = requireNotNull(TransferDraftReview.confirmOne(db, writer, id, "fixture-device", store))
            val row = requireNotNull(db.txnDao().byId(saved))
            assertEquals("A9", row.accountId)
            assertEquals("A5", row.toAccountId)
            assertEquals(12_100L, row.amountMinor)
            assertEquals(1, db.txnDao().allNotDeleted().size)
            assertNull(db.autoDraftDao().byId(id))
            assertNull(TransferDraftReview.confirmOne(db, writer, id, "fixture-device", store))
        } finally {
            db.close()
            prefs.edit().clear().apply {
                for ((key, value) in originalPrefs) when (value) {
                    is String -> putString(key, value)
                    is Int -> putInt(key, value)
                    is Long -> putLong(key, value)
                    is Float -> putFloat(key, value)
                    is Boolean -> putBoolean(key, value)
                    is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }.commit()
            if (!consent) privacy.useLocalOnly()
        }
    }
}
