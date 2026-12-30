package kapi.ledger.auto

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kapi.core.auto.*
import kapi.ledger.data.*
import kapi.ledger.sync.LocalEditWriter
import kapi.ledger.ui.DraftsViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Synthetic rendering variants on a real device; every financial write stays in memory. */
class ReceiptStructureAcceptanceTest {
    @get:org.junit.Rule val privacy = IsolatedOcrConsentRule()
    @org.junit.Rule @JvmField val timeout=org.junit.rules.Timeout(90,java.util.concurrent.TimeUnit.SECONDS)
    @Test fun mismatchedWalletRequiresAccountReviewWithoutPosting()=runBlocking<Unit> {
        val app=InstrumentationRegistry.getInstrumentation().targetContext
        check(app.packageName=="kapi.ledger.verify")
        for ((pkg,wrongMethod) in listOf(WechatPaymentResult.PACKAGE to "余额宝",AlipayPaymentResult.PACKAGE to "零钱通")) {
            val db=Room.inMemoryDatabaseBuilder(app,KapiDatabase::class.java).build()
            val prefix="conflict-${UUID.randomUUID()}-"
            val scoped=object:ContextWrapper(app) {
                override fun getApplicationContext():Context=this
                override fun getSharedPreferences(n:String,m:Int)=app.getSharedPreferences(prefix+n,m)
            }
            try {
                val writer=LocalEditWriter(db)
                val repo=LedgerRepository(db,writer)
                repo.ensureSeeded()
                val store=AutoBookStore(scoped)
                val pipeline=AutoCapturePipeline(db,repo,writer,store){"structure-test"}
                val text="账单详情\n结构样本饺子店\n支出47.36元\n交易成功\n支付时间 2025-01-03 12:00:00\n付款方式 $wrongMethod\n商品说明 结构样本饺子店正餐"
                repeat(2) { pipeline.capture(AutoCapturePipeline.CaptureInput(AutoBook.CaptureChannel.A11Y,pkg,text,System.currentTimeMillis())) }
                val draft=db.autoDraftDao().observeAll().first().single()
                assertNull(pkg,draft.accountId)
                val vm=DraftsViewModel(db,repo,writer,{"structure-test"},store)
                withContext(Dispatchers.Main) { vm.confirm(draft) }
                withTimeout(8000){while(vm.busy.value)delay(10)}
                assertTrue(vm.feedback.value,vm.feedbackIsError.value)
                assertEquals(0,db.txnDao().allNotDeleted().size)
                assertEquals(1,db.autoDraftDao().count())
            } finally { db.close() }
        }
    }

    @Test fun multipleAdjustmentsClassifyAndConfirmOnceAcrossNativeOcrAndRestart()=runBlocking {
        val i=InstrumentationRegistry.getInstrumentation();val app=i.targetContext
        check(app.packageName=="kapi.ledger.verify")
        i.startActivitySync(android.content.Intent(app,kapi.ledger.ui.MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        var checked=0
        for(pkg in WalletPaymentCompletion.packages)for(inline in listOf(false,true))for(parts in listOf(listOf(8L),listOf(2L,6L),List(6){1L})) {
            val prefix="structure-${UUID.randomUUID()}-"
            val ctx=object:ContextWrapper(app) {
                override fun getApplicationContext():Context=this
                override fun getSharedPreferences(name:String,mode:Int)=app.getSharedPreferences(prefix+name,mode)
            }
            val field:(String,String)->List<String> = {label,value->if(inline)listOf("$label：$value") else listOf(label,value)}
            fun yuan(n:Long)="%d.%02d".format(java.util.Locale.ROOT,n/100,n%100)
            val rows=mutableListOf("账单详情","全部账单","结构样本饺子店","支出47.36元","交易成功")
            rows+=field("订单金额",yuan(4736+parts.sum()))
            for((index,amount) in parts.withIndex())rows+=field("专属礼遇${'甲'+index}","-${yuan(amount)}")
            rows+=field("支付时间","2025-01-03 12:00:00")
            val wechat = pkg == WechatPaymentResult.PACKAGE
            val method = if (wechat) "零钱通" else "余额宝"
            val walletId = if (wechat) "A4" else "A3"
            rows+=field("付款方式",method)
            rows+=field("商品说明","结构样本饺子店正餐")
            val plain=rows.joinToString("\n")
            val duplicate=rows.flatMap {listOf(it,it)}.joinToString("\n")
            val native="商户全称：结构样本饺子店\n"+rows.reversed().joinToString("\n")
            val accepted=requireNotNull(WalletOcrPolicy.accepted(pkg,duplicate))
            val db=Room.inMemoryDatabaseBuilder(ctx,KapiDatabase::class.java).build()
            try {
                val writer=LocalEditWriter(db);val repo=LedgerRepository(db,writer);repo.ensureSeeded()
                writer.saveAccount(requireNotNull(db.accountDao().byId("A2")).copy(name="测试银行储蓄卡 1234"),"structure-test")
                val store=AutoBookStore(ctx);var pipeline=AutoCapturePipeline(db,repo,writer,store){"structure-test"}
                val now=System.currentTimeMillis()
                val outcomes=mutableListOf<String>()
                for(raw in listOf(native,accepted,plain,native,accepted))
                    outcomes+=pipeline.capture(AutoCapturePipeline.CaptureInput(AutoBook.CaptureChannel.A11Y,pkg,raw,now)).javaClass.simpleName
                assertEquals("$pkg inline=$inline discounts=${parts.size} $outcomes",1,db.autoDraftDao().count())
                val draft=db.autoDraftDao().observeAll().first().single()
                assertEquals(4736L,draft.amountMinor);assertEquals("EXPENSE",draft.direction)
                assertEquals("结构样本饺子店",draft.merchant)
                assertEquals(pkg,walletId,draft.accountId)
                val category=AutoCategory.decision(db,draft.ledgerId,draft.merchant,draft.rawText,draft.direction,draft.accountId)
                assertEquals("正餐",db.categoryDao().byId(requireNotNull(category.categoryId))?.name)
                val vm=DraftsViewModel(db,repo,writer,{"structure-test"},store)
                withContext(Dispatchers.Main){vm.confirm(draft);vm.confirm(draft)}
                withTimeout(8000){while(vm.busy.value)delay(10)}
                assertFalse(vm.feedback.value,vm.feedbackIsError.value)
                assertEquals(1,db.txnDao().allNotDeleted().size)
                assertEquals(4736L,db.txnDao().allNotDeleted().single().amountMinor)
                assertEquals(walletId,db.txnDao().allNotDeleted().single().accountId)
                pipeline=AutoCapturePipeline(db,repo,writer,AutoBookStore(ctx)){"structure-test"}
                for(raw in listOf(accepted,native,duplicate))
                    pipeline.capture(AutoCapturePipeline.CaptureInput(AutoBook.CaptureChannel.A11Y,pkg,raw,now+1000))
                assertEquals(1,db.txnDao().allNotDeleted().size);assertEquals(0,db.autoDraftDao().count())
                // Same timestamp, store and sum with another product/method are separate payments.
                for(other in listOf(plain.replace("正餐","外卖"),plain.replace(method,"测试银行储蓄卡(1234)"))) {
                    pipeline.capture(AutoCapturePipeline.CaptureInput(AutoBook.CaptureChannel.A11Y,pkg,other,now+2000))
                }
                assertEquals(2,db.autoDraftDao().count())
                assertEquals(setOf(walletId,"A2"),db.autoDraftDao().observeAll().first().map {it.accountId}.toSet())
                assertEquals(1,db.txnDao().allNotDeleted().size)
                checked++
            } finally {db.close()}
        }
        assertEquals(12,checked)
    }
}
