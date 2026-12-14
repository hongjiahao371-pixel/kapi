package kapi.ledger.auto
import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kapi.core.auto.*
import kapi.ledger.data.*
import kapi.ledger.sync.LocalEditWriter
import kapi.ledger.ui.DraftsViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Test
import org.junit.Assert.*
import java.util.UUID

/** Name aliasing requires same-window exact payment evidence, never amount/date alone. */
class PairedWalletEvidenceAcceptanceTest {
 private val native="账单详情\n测试云盘\n支出25元\n自动扣款成功\n支付时间\n2026-10-18 09:00:00\n付款方式\n余额\n商品说明\n云盘连续包月\n收款方全称\n测试科技有限公司"
 private val ocr="账单详情\n商户全称：测试云盘\n-25.00\n自动扣款成功\n支付时间 2026-10-18 09:00:00\n付款方式 余额\n商品说明 云盘连续包月\n收款方全称 测试科技有限公司"
 private suspend fun checkPair(ocrFirst:Boolean=false,invalid:String?=null) {
  val ctx=ApplicationProvider.getApplicationContext<Context>();check(ctx.packageName in setOf("kapi.ledger.familyverify","kapi.ledger.verify"))
  val prefix="paired_${UUID.randomUUID()}_";val scoped=object:ContextWrapper(ctx){override fun getApplicationContext():Context=this;override fun getSharedPreferences(n:String,m:Int)=ctx.getSharedPreferences(prefix+n,m)}
  val db=Room.inMemoryDatabaseBuilder(ctx,KapiDatabase::class.java).build()
  try {
   val editor=LocalEditWriter(db);val repo=LedgerRepository(db,editor);repo.ensureSeeded();val store=AutoBookStore(scoped);var pipeline=AutoCapturePipeline(db,repo,editor,store){"paired-test"}
   val now=System.currentTimeMillis();val pkg=AlipayPaymentResult.PACKAGE
   val a=if(ocrFirst)ocr else native
   val b=when(invalid){"time"->ocr.replace("09:00:00","09:00:01");"amount"->ocr.replace("25.00","26.00");"id"->ocr+"\n交易号 2026101822000000000000000002";else->if(ocrFirst)native else ocr}
   val first=if(invalid=="id")a+"\n交易号 2026101822000000000000000001" else a
   val result=pipeline.capture(AutoCapturePipeline.CaptureInput(AutoBook.CaptureChannel.A11Y,pkg,first,now))
   assertTrue(result.toString(),result is AutoCapturePipeline.Outcome.Drafted)
   val original=db.autoDraftDao().observeAll().first().single()
   val paired=List(4){pipeline.capture(AutoCapturePipeline.CaptureInput(AutoBook.CaptureChannel.A11Y,pkg,b,now+it+1,receiptNativeEvidence=first))}
   if(invalid!=null){
    if(invalid=="amount" || invalid=="id") {
     // Conflicting sources in ONE window must be rejected. An independent
     // second receipt without stale paired evidence must still be accepted.
     val reason=if(invalid=="id") "IDENTITY_CONFLICT" else "AMOUNT_CONFLICT"
     paired.forEach {assertTrue(it.toString(),it is AutoCapturePipeline.Outcome.Ignored && !it.duplicate && reason in it.reason)}
     assertEquals(original,db.autoDraftDao().observeAll().first().single())
     val another=pipeline.capture(AutoCapturePipeline.CaptureInput(AutoBook.CaptureChannel.A11Y,pkg,b,now+1000))
     assertTrue(another.toString(),another is AutoCapturePipeline.Outcome.Drafted && another.draftId!=original.id)
    }
    assertEquals("Independent payments must remain distinct",2,db.autoDraftDao().count())
    assertTrue(db.txnDao().allNotDeleted().isEmpty())
    return
   }
   assertEquals("Native legal name / OCR storefront must share original draft",1,db.autoDraftDao().count())
   val d=db.autoDraftDao().observeAll().first().single();assertEquals((result as AutoCapturePipeline.Outcome.Drafted).draftId,d.id)
   val vm=DraftsViewModel(db,repo,editor,{"paired-test"},store);withContext(Dispatchers.Main){vm.confirm(d);vm.confirm(d)}
   withTimeout(8000){while(vm.busy.value)delay(20)}
   val assessment=ReceiptFieldReview.assessment(d)
   if (assessment?.requiresReview==true) {
    assertTrue(vm.feedbackIsError.value)
    assertEquals(d,db.autoDraftDao().byId(d.id))
    assertTrue(db.txnDao().allNotDeleted().isEmpty())
    withContext(Dispatchers.Main){repeat(2){vm.confirmReviewed(d,"测试云盘",d.occurredAt)}}
    withTimeout(8000){while(vm.busy.value)delay(20)}
   }
   assertFalse(vm.feedback.value.orEmpty(),vm.feedbackIsError.value)
   assertEquals(1,db.txnDao().allNotDeleted().size)
   pipeline=AutoCapturePipeline(db,repo,editor,AutoBookStore(scoped)){"paired-test"}
   for(text in listOf(native,ocr,native,ocr))pipeline.capture(AutoCapturePipeline.CaptureInput(AutoBook.CaptureChannel.A11Y,pkg,text,now+2000,receiptNativeEvidence=native))
   assertEquals(1,db.txnDao().allNotDeleted().size);assertEquals(0,db.autoDraftDao().count())
  }finally{db.close();ctx.deleteSharedPreferences(prefix+"kapi_auto")}
 }
 @Test fun nativeThenOcrSharesDraftAndConfirmation()=runBlocking<Unit>{checkPair()}
 @Test fun ocrThenNativeSharesDraftAndConfirmation()=runBlocking<Unit>{checkPair(ocrFirst=true)}
 @Test fun conflictingSecondIsNotAnAlias()=runBlocking<Unit>{checkPair(invalid="time")}
 @Test fun conflictingAmountIsNotAnAlias()=runBlocking<Unit>{checkPair(invalid="amount")}
 @Test fun conflictingTransactionIdIsNotAnAlias()=runBlocking<Unit>{checkPair(invalid="id")}
}
