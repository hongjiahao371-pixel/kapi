package kapi.ledger.auto

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/** Snapshot collected only by a foreground user check or explicit diagnostic export. */
data class ServiceRuntimeInspection(
    val checkedAt: Long,
    val backgroundRestricted: Boolean?,
    val batteryOptimized: Boolean?,
    val powerSave: Boolean?,
    val exitsSupported: Boolean,
    val lowMemoryReportSupported: Boolean?,
    val exits: List<Exit>,
    val queryErrors: List<String>,
) {
    data class Exit(val at: Long, val reason: Int, val status: Int, val importance: Int)

    fun toJson(history: ServiceHealthTimeline, persistenceFailed: Boolean): JSONObject {
        // ISO strings remain valid JSON after diagnostic redaction; raw 13-digit timestamps do not.
        fun time(at: Long?) = at?.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).toString() } ?: JSONObject.NULL
        return JSONObject().put("checked_at", time(checkedAt))
            .put("background_restricted", backgroundRestricted ?: JSONObject.NULL)
            .put("battery_optimized", batteryOptimized ?: JSONObject.NULL)
            .put("power_save", powerSave ?: JSONObject.NULL)
            .put("process_exit_api_supported", exitsSupported)
            .put("low_memory_reason_supported", lowMemoryReportSupported ?: JSONObject.NULL)
            .put("query_errors", JSONArray(queryErrors))
            .put("journal_persistence_failed", persistenceFailed)
            .put("last_connected_at", time(history.lastConnectedAt))
            .put("last_observed_event_at", time(history.lastEventAt))
            .put("lifecycle", JSONArray().also { array -> history.marks.takeLast(32).forEach {
                array.put(JSONObject().put("kind", it.kind.name).put("at", time(it.at)))
            } })
            .put("recent_main_process_exits", JSONArray().also { array -> exits.take(8).forEach {
                array.put(JSONObject().put("at", time(it.at)).put("reason", it.reason.toString())
                    .put("meaning", ProcessExitMeaning.label(it.reason)).put("status", it.status.toString()).put("importance", it.importance.toString()))
            } })
    }

    companion object {
        fun read(context: Context): ServiceRuntimeInspection {
            val ctx = context.applicationContext
            val errors = mutableListOf<String>()
            fun <T> query(name: String, read: () -> T): T? = try { read() }
                catch (error: RuntimeException) { errors += "$name:${error.javaClass.simpleName}"; null }
            val activity = ctx.getSystemService(ActivityManager::class.java)
            val power = ctx.getSystemService(PowerManager::class.java)
            val restricted = if(Build.VERSION.SDK_INT >= 28) query("background") {
                checkNotNull(activity).isBackgroundRestricted
            } else null
            val optimized = query("battery") { !checkNotNull(power).isIgnoringBatteryOptimizations(ctx.packageName) }
            val saving = query("power_save") { checkNotNull(power).isPowerSaveMode }
            val supported = Build.VERSION.SDK_INT >= 30
            val exits = if(supported) query("own_process_exits") {
                checkNotNull(activity).getHistoricalProcessExitReasons(ctx.packageName, 0, 32)
                    .filter { it.processName == ctx.packageName }.take(8)
                    .map { Exit(it.timestamp, it.reason, it.status, it.importance) }
            }.orEmpty() else emptyList()
            val lowMemory = if(supported) query("low_memory_support") { ActivityManager.isLowMemoryKillReportSupported() } else null
            return ServiceRuntimeInspection(System.currentTimeMillis(), restricted, optimized, saving, supported,
                lowMemory, exits, errors)
        }
    }
}
