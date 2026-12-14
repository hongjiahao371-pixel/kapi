package kapi.ledger.auto

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import kapi.ledger.container
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Actual accessibility events from a test-owned Activity, with the real service/pipeline. */
class CurrencyAutoEventAcceptanceTest {
    @Test fun realServiceCapturesNativeCurrencyEventsWithoutNetworkOrCnyGuessing()=runBlocking {
        val inst=InstrumentationRegistry.getInstrumentation();val ctx=inst.targetContext
        check(ctx.packageName=="kapi.ledger.verify")
        inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val store=ctx.container.autoBookStore;val db=ctx.container.db
        val watched=store.watchedPackages;val enabled=store.accessibilityEnabled;val overlay=store.overlayConfirmEnabled
        val component=ComponentName(ctx,KapiAccessibilityService::class.java)
        val componentState=ctx.packageManager.getComponentEnabledSetting(component)
        val created=mutableListOf<String>();val token=UUID.randomUUID().toString().take(8)
        try {
            store.watchedPackages=setOf(inst.context.packageName);store.accessibilityEnabled=true;store.overlayConfirmEnabled=false
            ctx.packageManager.setComponentEnabledSetting(component,android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,android.content.pm.PackageManager.DONT_KILL_APP)
            val connectedUntil=android.os.SystemClock.elapsedRealtime()+5000
            while(KapiAccessibilityService.instance==null && android.os.SystemClock.elapsedRealtime()<connectedUntil)kotlinx.coroutines.delay(100)
            assertNotNull("Verification accessibility service did not bind",KapiAccessibilityService.instance)
            val cases=listOf("JPY 1,000" to "JPY","₩1000" to "KRW","฿12.34" to "THB","US$12.34" to "USD","¥1,000" to null,"$12.34" to null)
            val report=org.json.JSONArray()
            for((index,item) in cases.withIndex()) {
                val name="自动外币验收咖啡店$token$index"
                val text="交易详情\n商户全称 $name\n${item.first}\n当前状态 支付成功\n支付时间 2026-10-23 10:11:12\n支付方式 零钱"
                fun launch(){inst.context.startActivity(Intent().setComponent(ComponentName(inst.context.packageName,"kapi.ledger.auto.WalletOcrFixtureActivity"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("native_text_fixture",true).putExtra("text",text).putExtra("fixture_nonce","currency-$index"))}
                val start=android.os.SystemClock.elapsedRealtime();launch()
                var draft:kapi.ledger.data.AutoDraftEntity?=null
                while(android.os.SystemClock.elapsedRealtime()-start<9000) {
                    draft=db.autoDraftDao().observeAll().first().singleOrNull {it.rawText.orEmpty().contains(name)}
                    if(draft!=null)break
                    kotlinx.coroutines.delay(150)
                }
                assertNotNull("No automatic draft for ${item.first}",draft)
                val firstDraftMs=android.os.SystemClock.elapsedRealtime()-start
                val row=draft!!;created+=row.id
                assertEquals(0L,row.amountMinor);assertNull(row.currencyConversionJson)
                assertEquals(item.second,kapi.core.auto.ForeignReceipt.read(row.rawText.orEmpty())?.currency)
                assertEquals("A11Y",row.source)
                val category=AutoCategory.decision(db,row.ledgerId,row.merchant,row.rawText,row.direction,row.accountId).categoryId?.let {db.categoryDao().byId(it)?.name}
                assertTrue("Wrong currency-fixture category: $category",category==null || category.contains("咖啡"))
                repeat(2){launch();kotlinx.coroutines.delay(550)}
                assertEquals(1,db.autoDraftDao().observeAll().first().count {it.rawText.orEmpty().contains(name)})
                report.put(org.json.JSONObject().put("input",item.first).put("currency",item.second ?: "CONFIRM").put("draft_cny_minor",row.amountMinor).put("first_draft_ms",firstDraftMs).put("drafts",1).put("category",category ?: "待确认"))
                inst.context.startActivity(Intent(ctx,kapi.ledger.ui.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));kotlinx.coroutines.delay(1100)
            }
            ctx.openFileOutput("currency-auto-event-acceptance.json",0).use {it.write(report.toString(2).toByteArray())}
        }finally {
            store.watchedPackages=watched;store.accessibilityEnabled=enabled;store.overlayConfirmEnabled=overlay
            created.forEach {db.autoDraftDao().delete(it)}
            ctx.packageManager.setComponentEnabledSetting(component,componentState,android.content.pm.PackageManager.DONT_KILL_APP)
        }
    }
}
