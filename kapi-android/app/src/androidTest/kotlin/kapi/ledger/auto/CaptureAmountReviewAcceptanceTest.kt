package kapi.ledger.auto

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kapi.core.auto.AutoBook
import kapi.core.auto.ReceiptEvidence
import kapi.ledger.data.KapiDatabase
import kapi.ledger.data.LedgerRepository
import kapi.ledger.privacy.PrivacyAccess
import kapi.ledger.sync.LocalEditWriter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CaptureAmountReviewAcceptanceTest {
    @Test fun conflictingAmountsStayZeroOnlyInPendingUntilUserSuppliesTheValue() = runBlocking<Unit> {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName=="kapi.ledger.verify")
        val scratch=object:ContextWrapper(context) {
            val prefix="qa-amount-"+UUID.randomUUID()+"-"
            override fun getApplicationContext():Context=this
            override fun getSharedPreferences(name:String,mode:Int)=context.getSharedPreferences(prefix+name,mode)
        }
        val prior=PrivacyAccess.allowed
        val db=Room.inMemoryDatabaseBuilder(context,KapiDatabase::class.java).build()
        val pkg="com.tencent.mm"
        val policy=AutoBookStore(scratch).apply {
            accessibilityEnabled=true
            watchedPackages=setOf(pkg)
            autoPostHighConfidence=true
            autoBookEligibleDrafts=true
        }
        try {
            PrivacyAccess.update(true)
            val editor=LocalEditWriter(db)
            val repo=LedgerRepository(db,editor)
            repo.ensureSeeded()
            val pipeline=AutoCapturePipeline(db,repo,editor,policy){"synthetic-amount"}
            val now=System.currentTimeMillis()/1000*1000
            val shownTime=Instant.ofEpochMilli(now).atZone(ZoneId.of("Asia/Shanghai"))
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
            val raw=listOf("账单详情","合成商店","实付 ¥59.00","付款金额 ¥69.00","当前状态","支付成功","付款方式",
                "零钱","付款时间",shownTime,"商品","合成茶饮","交易单号","2027010322001234567890123456").joinToString("\n")
            suspend fun capture(text:String)=pipeline.capture(AutoCapturePipeline.CaptureInput(AutoBook.CaptureChannel.A11Y,pkg,text,now))
            val first=capture(raw)
            assertTrue(first.toString(),first is AutoCapturePipeline.Outcome.Drafted)
            val id=(first as AutoCapturePipeline.Outcome.Drafted).draftId
            val draft=checkNotNull(db.autoDraftDao().byId(id))
            assertEquals(0L,draft.amountMinor)
            assertEquals("UNKNOWN",draft.direction)
            assertTrue(draft.rawText.orEmpty().startsWith(ReceiptEvidence.AMOUNT_REVIEW_TAG))
            assertTrue(ReceiptFieldReview.needsReview(draft))
            assertTrue(ReceiptFieldReview.needsReview(draft.copy(direction="EXPENSE",amountMinor=5900)))
            assertFalse(ReceiptFieldReview.needsReview(draft.copy(direction="EXPENSE",amountMinor=5900,
                sources="A11Y,MANUAL_AMOUNT,${CaptureEntryPolicy.CHOSEN_BY_USER}")))
            val forbidden=runCatching {editor.createTransaction(amountMinor=0,direction="EXPENSE",
                accountId="A1",occurredAt=now,ledgerId=draft.ledgerId,deviceId="synthetic-amount",captureText=draft.rawText)}
            assertTrue(forbidden.exceptionOrNull() is IllegalArgumentException)
            val repeated=capture(raw) as AutoCapturePipeline.Outcome.Drafted
            assertEquals(id,repeated.draftId)
            assertTrue(capture(raw.replace("支付成功","支付失败")) is AutoCapturePipeline.Outcome.Ignored)
            assertEquals(1,db.autoDraftDao().count())
            assertTrue(db.txnDao().allNotDeleted().isEmpty())
        } finally {
            PrivacyAccess.update(prior)
            db.close()
            scratch.getSharedPreferences("kapi_auto",0).edit().clear().commit()
        }
    }
}
