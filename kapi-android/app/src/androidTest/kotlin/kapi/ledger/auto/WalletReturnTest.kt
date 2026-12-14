package kapi.ledger.auto

import android.app.NotificationManager
import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import kapi.core.auto.WechatPaymentResult
import kapi.ledger.data.AutoDraftEntity
import kapi.ledger.data.LedgerRepository
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class WalletReturnTest {
    private val page=WalletWindow(WechatPaymentResult.PACKAGE,"com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI",123,1,"",true,true)
    private val list="账单\n筛选交易 查找交易 收支统计\n2026年12月 支出￥100 收入￥890"
    @Test fun outgoingFrameCannotCancelIncomingReceipt()=runBlocking<Unit> {
        var time=1000L;var leaves=0;var submits=0;var calls=0
        val detail="交易详情\n测试快递\n-50.00\n当前状态 支付成功\n支付时间 2026年10月26日 18:46:17\n支付方式 零钱\n交易单号 4500000000202610260000000001"
        val reader=WalletOcrFallback({page},{CommerceScreenReader.Capture(android.graphics.Bitmap.createBitmap(8,8,android.graphics.Bitmap.Config.ARGB_8888))},
            {_,_,_->submits++;true},{},clock={time},pause={time+=it},onOrdinary={leaves++},
            recognize={if(++calls==1)list else detail})
        reader.run(page)
        assertEquals(0,leaves)
        assertEquals(1,submits)
    }
    @Test fun statementDismissesOnlyOldVisit()=runBlocking<Unit> {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        check(ctx.packageName=="kapi.ledger.verify")
        val useImage=InstrumentationRegistry.getArguments().getString("statement")=="true"
        val file=File(ctx.filesDir,"statement.png")
        kapi.ledger.privacy.PrivacyStore(ctx).accept()
        val id=UUID.randomUUID().toString()
        val now=System.currentTimeMillis()
        val draft=AutoDraftEntity(id,LedgerRepository.DEFAULT_LEDGER_ID,1250,"EXPENSE",now,merchant="测试商户",accountId="A1",source="A11Y",confidence=.95,
            fingerprint=id,createdAt=now,originPackage=page.pkg,rawText="支付成功\n测试商户\n12.50元\n完成")
        fun visible()=ctx.getSystemService(NotificationManager::class.java).activeNotifications.any {it.id==ReceiptLiveNotification.ID}
        try {
            ReceiptLiveDismissals.beginPage(ctx,id)
            assertTrue(ReceiptLiveNotification.pending(ctx,draft,"购物",null))
            withTimeout(3500){while(!visible())delay(30)}
            var leaves=0;var submits=0;var reads=0
            val reader=WalletOcrFallback({page},{CommerceScreenReader.Capture(if(useImage)checkNotNull(BitmapFactory.decodeFile(file.path))
                else android.graphics.Bitmap.createBitmap(8,8,android.graphics.Bitmap.Config.ARGB_8888))},
                {_,_,_->submits++;true},{android.util.Log.d("StatementTest",it)},
                onOrdinary={leaves++;ReceiptLiveDismissals.leavePage(ctx)},
                recognize={reads++;if(useImage)CommerceScreenReader.walletText(it) else list})
            reader.run(page)
            assertEquals(0,submits)
            assertEquals(2,reads)
            assertEquals(1,leaves)
            withTimeout(3500){while(visible())delay(30)}
            assertNull(ReceiptLiveNotification.currentDraftId(ctx))
        } finally { ReceiptLiveNotification.cancel(ctx);if(useImage)file.delete() }
    }
}
