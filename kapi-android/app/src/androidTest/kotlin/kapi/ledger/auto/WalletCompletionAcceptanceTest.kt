package kapi.ledger.auto

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kapi.core.auto.*
import kapi.ledger.data.*
import kapi.ledger.sync.LocalEditWriter
import kapi.ledger.ui.DraftsViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Recovery -> capture -> classification -> repeated confirmation, isolated Room only. */
class WalletCompletionAcceptanceTest {
    @get:org.junit.Rule val privacy = IsolatedOcrConsentRule()
    @org.junit.Before fun keepOwnedVerificationActivityForeground() {
        val probe=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        check(probe.targetContext.packageName in setOf("kapi.ledger.verify","kapi.ledger.familyverify","kapi.ledger.stockverify"))
        probe.startActivitySync(android.content.Intent(probe.targetContext,kapi.ledger.ui.MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private val wx=WechatPaymentResult.PACKAGE
    private val ali=AlipayPaymentResult.PACKAGE
    private fun wx(merchant:String)="支付成功\n$merchant\n￥26.43\n完成"
    private fun ali(payee:String,status:String="支付成功")="回首页\n$status\n￥26.43\n收款方\n$payee\n付款方式\n中国银行储蓄卡(0000)\n完成"
    private suspend fun verify(pkg:String,raw:String,category:String?,secondTransfer:Boolean=false, amountMinor:Long=2643L, editedAmountMinor:Long?=null, secondAmount:Boolean=false, alipayAccount:String="A2") {
        val app=ApplicationProvider.getApplicationContext<Context>();check(app.packageName in setOf("kapi.ledger.verify","kapi.ledger.familyverify","kapi.ledger.stockverify"))
        val prefix="completion-${UUID.randomUUID()}-"
        val ctx=object:ContextWrapper(app) {
            override fun getApplicationContext():Context=this
            override fun getSharedPreferences(name:String,mode:Int)=app.getSharedPreferences(prefix+name,mode)
        }
        val db=Room.inMemoryDatabaseBuilder(app,KapiDatabase::class.java).build()
        try {
            val writer=LocalEditWriter(db);val repo=LedgerRepository(db,writer);repo.ensureSeeded()
            if (pkg==ali) writer.saveAccount(requireNotNull(db.accountDao().byId("A2")).copy(name="中国银行储蓄卡 0000"),"completion-test")
            var store=AutoBookStore(ctx);var pipeline=AutoCapturePipeline(db,repo,writer,store){"completion-test"}
            var elapsed=1000L
            val visits=NativePaymentVisits(ctx){elapsed}
            val profile=WalletOcrPolicy.recoveredActivity(pkg,"",true)
            val page=WalletWindow(pkg,profile,21,1,"",opaqueNativeRoot=true)
            val now=System.currentTimeMillis()/1000*1000
            val captures=mutableListOf<Bitmap>()
            val inputs=mutableListOf<AutoCapturePipeline.CaptureInput>()
            var currentRaw=raw
            var processed=0
            suspend fun flushInputs() {while(processed<inputs.size)pipeline.capture(inputs[processed++])}
            fun engine()=WalletOcrFallback({page},{
                CommerceScreenReader.Capture(Bitmap.createBitmap(16,16,Bitmap.Config.ARGB_8888).also(captures::add))
            },{origin,text,_->
                val canonical=WalletPaymentCompletion.read(origin,text,true)!!.canonicalText
                val visit=visits.receipt(page.windowId,origin,canonical)
                // These fixtures exercise a confirmed CNY completion. Ambiguous-symbol
                // review and rejection are covered independently by CurrencyReviewAcceptanceTest.
                val fx=ForeignReceipt.review(text,now)?.let { receipt->
                    check("CNY" in receipt.candidates)
                    kapi.core.llm.ForeignMoney.identifiedCny(receipt.amount,java.time.LocalDate.now().toString()).encode()
                }
                val input=AutoCapturePipeline.CaptureInput(AutoBook.CaptureChannel.A11Y,origin,text,now+(elapsed-1000),nativePaymentVisitId=visit,currencyConversionJson=fx)
                inputs+=input
                true
            },{},clock={elapsed},recognize={currentRaw},pause={elapsed+=it})
            val first=engine();first.run(page);first.run(page);flushInputs()
            assertEquals(1,captures.size);assertEquals(1,db.autoDraftDao().count())
            // A restarted container shares one new store between capture and confirmation.
            // Keeping an old store in the ViewModel would simulate two live containers.
            store=AutoBookStore(ctx)
            pipeline=AutoCapturePipeline(db,repo,writer,store){"completion-test"}
            engine().run(page);flushInputs()
            assertEquals(1,db.autoDraftDao().count())
            var expected=1
            if(secondTransfer) {
                visits.observeCashierWindow(wx,"com.tencent.mm.plugin.remittance.ui.RemittanceUI",31)
                elapsed+=2000;engine().run(page);flushInputs();expected=2
                assertNotEquals(inputs.first().nativePaymentVisitId,inputs.last().nativePaymentVisitId)
                assertEquals(expected,db.autoDraftDao().count())
                elapsed+=2000;engine().run(page);flushInputs();assertEquals(expected,db.autoDraftDao().count())
            }
            if(secondAmount) {
                currentRaw=raw.replace("26.43","28.00")
                elapsed+=2000;engine().run(page);flushInputs();expected=2
                assertNotEquals(inputs.first().nativePaymentVisitId,inputs.last().nativePaymentVisitId)
                assertEquals(2,db.autoDraftDao().count())
                // Repeated old and new renderings both retain their own visit.
                currentRaw=raw;elapsed+=2000;engine().run(page);flushInputs()
                currentRaw=raw.replace("26.43","28.00");elapsed+=2000;engine().run(page);flushInputs()
                assertEquals(2,db.autoDraftDao().count())
            }
            val drafts=db.autoDraftDao().observeAll().first()
            for(draft in drafts) {
                if(pkg==ali)assertEquals(alipayAccount,draft.accountId)
                assertTrue(draft.amountMinor in (if(secondAmount)setOf(amountMinor,2800L) else setOf(amountMinor)));assertEquals("EXPENSE",draft.direction)
                val decision=AutoCategory.decision(db,draft.ledgerId,draft.merchant,draft.rawText,draft.direction,draft.accountId)
                if(category==null)assertNull("Unspecified purpose must stay unclassified",decision.categoryId)
                else assertEquals(category,db.categoryDao().byId(requireNotNull(decision.categoryId))!!.name)
                val vm=DraftsViewModel(db,repo,writer,{"completion-test"},store)
                if(editedAmountMinor!=null)db.autoDraftDao().upsert(draft.copy(amountMinor=editedAmountMinor,note="用户核对修改",
                    currencyConversionJson=draft.currencyConversionJson?.let {kapi.core.llm.ForeignMoney.identifiedCny(
                        kapi.core.llm.Money.toYuanDisplay(editedAmountMinor),java.time.LocalDate.now().toString()).encode()}))
                val displayed=requireNotNull(db.autoDraftDao().byId(draft.id))
                if(editedAmountMinor!=null) {
                    withContext(Dispatchers.Main){vm.confirm(draft)}
                    withTimeout(8000){while(vm.busy.value)delay(10)}
                    assertTrue(vm.feedback.value,vm.feedbackIsError.value)
                    assertEquals(displayed,db.autoDraftDao().byId(draft.id))
                }
                withContext(Dispatchers.Main){vm.confirm(displayed);vm.confirm(displayed)}
                withTimeout(8000){while(vm.busy.value)delay(10)}
                assertFalse(vm.feedback.value,vm.feedbackIsError.value)
            }
            assertEquals(expected,db.txnDao().allNotDeleted().size);assertEquals(0,db.autoDraftDao().count())
            if(!secondAmount)assertTrue(db.txnDao().allNotDeleted().all {it.amountMinor==(editedAmountMinor ?: amountMinor)})
            store=AutoBookStore(ctx)
            pipeline=AutoCapturePipeline(db,repo,writer,store){"completion-test"}
            elapsed+=2000;engine().run(page);flushInputs()
            assertEquals(expected,db.txnDao().allNotDeleted().size);assertEquals(0,db.autoDraftDao().count())
            assertTrue(captures.all {it.isRecycled})
        } finally {db.close()}
    }
    @Test fun sampleAmiCompletionOcrKeepsUnknownPurposeAndOnePostedRecord()=runBlocking {
        verify(wx,"。支付成功\nAmi\n0.10\n摇一摇,有优憲\n完成",null,amountMinor=10L)
    }
    @Test fun fragmentedWechatMerchant()=runBlocking {verify(wx,"微信支付\n支付成功\n悦味餐厅\n付款金额\n￥\n26.43元\n返回小程序","正餐")}
    @Test fun fragmentedWechatTransferKeepsNewVisitButNotRepeatedDraws()=runBlocking {verify(wx,"付款结果\n支付成功\n待测试朋友确认收款\n￥\n26.43\n完成并返回",null,true)}
    @Test fun fragmentedWechatPacket()=runBlocking {verify(wx,"支付结果\n支付成功\n微信红包-发给测试朋友\n￥\n26.43\n返回应用","红包")}
    @Test fun singleExitAlipayMerchant()=runBlocking {verify(ali,"支付结果\n支付成功\n￥\n26.43\n收款方\n测试便利店\n付款方式\n中国银行储蓄卡(0000)\n返回商家","便利店")}
    @Test fun singleExitAlipayTransfer()=runBlocking {verify(ali,"转账成功\n￥\n26.43\n收款方\n测试朋友\n付款方式\n支付宝余额\n完成",null,alipayAccount="A3")}
    @Test fun recoveredWechatMerchant()=runBlocking{verify(wx,wx("悦味餐厅"),"正餐")}
    @Test fun recoveredWechatPersonalScanDoesNotGuessPurpose()=runBlocking{verify(wx,wx("测试朋友"),null)}
    @Test fun recoveredWechatTransferSeparatesNewCashierButNotReentry()=runBlocking{verify(wx,wx("待测试朋友确认收款"),null,true)}
    @Test fun recoveredWechatPacket()=runBlocking{verify(wx,wx("微信红包-发给测试朋友"),"红包")}
    @Test fun recoveredAlipayMerchant()=runBlocking{verify(ali,ali("测试便利店"),"便利店")}
    @Test fun recoveredAlipayTransferDoesNotGuessPurpose()=runBlocking{verify(ali,ali("测试朋友","转账成功"),null)}
    @Test fun recoveredAlipayPacket()=runBlocking{verify(ali,ali("支付宝红包"),"红包")}
    @Test fun completionPurposeMatrixDoesNotTurnPeerNicknamesIntoSpendingCategories()=runBlocking {
        for(pkg in listOf(wx,ali)) {
            fun merchant(name:String)=if(pkg==wx)wx(name) else ali(name)
            for((name,category) in listOf("悦味餐厅" to "正餐","测试便利店" to "便利店",
                "中国移动手机话费充值" to "话费","腾讯视频连续包月会员" to "会员",
                "ChatGPT软件订阅" to "软件服务","测试朋友" to null))verify(pkg,merchant(name),category)
            val transfer=if(pkg==wx)wx("待火锅烧烤确认收款") else ali("火锅烧烤","转账成功")
            verify(pkg,transfer,null)
        }
    }
    @Test fun editedAmountStillUsesOriginalReceiptEvidenceAfterConfirmationAndRestart()=runBlocking {
        verify(wx,wx("悦味餐厅"),"正餐",editedAmountMinor=2500)
        verify(ali,ali("测试便利店"),"便利店",editedAmountMinor=2500)
    }
    @Test fun reusedResultWindowDoesNotLoseADifferentAmountOrDuplicateLateRedraws()=runBlocking {
        verify(wx,wx("悦味餐厅"),"正餐",secondAmount=true)
        verify(ali,ali("测试便利店"),"便利店",secondAmount=true)
    }
    @Test fun ordinaryIncompleteConflictingAndFailedScreensNeverProduceEvenADuplicateNotice()=runBlocking {
        val app=ApplicationProvider.getApplicationContext<Context>();check(app.packageName in setOf("kapi.ledger.verify","kapi.ledger.familyverify","kapi.ledger.stockverify"))
        val ctx=object:ContextWrapper(app) {
            val prefix="negative-completion-${UUID.randomUUID()}-"
            override fun getApplicationContext():Context=this
            override fun getSharedPreferences(name:String,mode:Int)=app.getSharedPreferences(prefix+name,mode)
        }
        val db=Room.inMemoryDatabaseBuilder(app,KapiDatabase::class.java).build()
        try {
            val writer=LocalEditWriter(db);val repo=LedgerRepository(db,writer);repo.ensureSeeded()
            val pipeline=AutoCapturePipeline(db,repo,writer,AutoBookStore(ctx)){"negative-completion-test"}
            for(pkg in listOf(wx,ali)) {
                val raw=if(pkg==wx)wx("测试便利店") else ali("测试便利店")
                val cases=listOf(raw.replace("支付成功","支付失败"),raw.replace("支付成功","处理中"),
                    raw.replace("完成",""),raw+"\n退款成功",raw+"\n收款成功",raw+"\n还款成功",
                    raw+"\n确认付款",raw+"\n￥88.00",raw+"\n+26.43",raw+"\n按住说话",raw+"\n选择聊天",raw+"\n账单列表",
                    "商品详情\n测试便利店\n￥26.43\n加入购物车","支付成功\n￥26.43")
                for(text in cases)repeat(3) {
                    val out=pipeline.capture(AutoCapturePipeline.CaptureInput(AutoBook.CaptureChannel.A11Y,pkg,text,System.currentTimeMillis()))
                    assertTrue("$pkg/$text: $out",out is AutoCapturePipeline.Outcome.Ignored && !out.duplicate)
                    assertNull(WalletOcrPolicy.accepted(pkg,text))
                }
            }
            assertEquals(0,db.autoDraftDao().count());assertEquals(0,db.txnDao().allNotDeleted().size)
        }finally{db.close()}
    }
}
