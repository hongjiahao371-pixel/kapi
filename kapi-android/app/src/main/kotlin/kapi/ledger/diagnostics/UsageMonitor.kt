package kapi.ledger.diagnostics

import android.content.Context
import java.io.File
import java.util.UUID
import kapi.ledger.auto.AutoPermissions
import kapi.ledger.auto.ServiceRuntimeInspection
import kapi.ledger.container

/** Opt-in local metadata, fed by existing events. No polling, extra screenshot or wake lock. */
internal class UsageMonitor(context:Context) {
    private val prefs=context.getSharedPreferences("diagnostics",Context.MODE_PRIVATE)
    private val journal=DailyUsageJournal(File(context.filesDir,"diagnostics/daily-usage"))
    private val session=UUID.randomUUID().toString().take(8)
    private val recent=linkedMapOf<String,Long>()
    @Volatile var enabled=prefs.getBoolean("daily_usage_enabled",false);private set
    // All append/clear/snapshot calls run on DiagnosticLog's existing single IO worker.
    fun setEnabled(value:Boolean) {
        if(value==enabled)return
        check(prefs.edit().putBoolean("daily_usage_enabled",value).commit()) {"Monitor setting could not be saved"}
        if(!value)append(UsageEventFilter.Event("MONITOR_STOPPED"))
        enabled=value
        if(value)append(UsageEventFilter.Event("MONITOR_STARTED"))
    }
    fun record(level:String,tag:String,message:String,error:Throwable?) {
        if(!enabled)return
        UsageEventFilter.fromLog(level,tag,message,error)?.let(::append)
    }
    fun append(event:UsageEventFilter.Event) {
        if(!enabled)return
        // Repaint storms are sampled; the retained log is diagnostic evidence, not
        // an exact event counter. Capture-stage transitions are never sampled.
        val now=android.os.SystemClock.elapsedRealtime();val key=event.line()
        if(event.name in setOf("PAGE_EVENT","PAGE_EXCLUDED","NATIVE_TEXT_EMPTY","WINDOW_TRANSITION","BACKGROUND_WINDOW_IGNORED","DUPLICATE_GUARD")) {
            val previous=recent[key]
            if(previous!=null && now-previous<10_000)return
            recent[key]=now;while(recent.size>128)recent.remove(recent.keys.first())
        }
        journal.append("session=$session build=${kapi.ledger.BuildConfig.VERSION_CODE} ${event.line()}")
    }
    fun health(context:Context) {
        if(!enabled)return
        val p=AutoPermissions.read(context);val r=ServiceRuntimeInspection.read(context)
        val store=context.container.autoBookStore
        val switchAccess=runCatching {android.provider.Settings.Secure.getString(context.contentResolver,"enabled_accessibility_services")
            .orEmpty().split(':').any {it.substringAfterLast('/').endsWith("SwitchAccessService")}.toString()}.getOrDefault("unknown")
        append(UsageEventFilter.Event("HEALTH_SNAPSHOT",linkedMapOf(
            "selected" to p.accessibilityGranted.toString(),"connected" to p.accessibilityConnected.toString(),
            "capture_enabled" to store.accessibilityEnabled.toString(),"prefer_screenshot" to store.preferWalletScreenshot.toString(),
            "switch_access_selected" to switchAccess,
            "status" to p.status.name,"overlay" to android.provider.Settings.canDrawOverlays(context).toString(),
            "notifications" to androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled().toString(),
            "background_restricted" to r.backgroundRestricted.toString(),"battery_optimized" to r.batteryOptimized.toString(),
            "power_save" to r.powerSave.toString())))
        r.exits.forEach {append(UsageEventFilter.Event("PREVIOUS_PROCESS_EXIT",mapOf(
            "at" to java.time.Instant.ofEpochMilli(it.at).toString(),"reason" to it.reason.toString(),"status" to it.status.toString()))) }
    }
    fun snapshot()="schema=1 enabled=$enabled retention_days=14 max_bytes=14680064 sampled_repaint_events=true\n"+journal.snapshot()
    fun clear(){recent.clear();journal.clear()}
}
