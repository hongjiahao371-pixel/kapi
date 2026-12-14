package kapi.ledger.diagnostics

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.app.NotificationManagerCompat
import kapi.ledger.BuildConfig
import kapi.ledger.container
import kapi.ledger.auto.AutoPermissions
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object DiagnosticExport {
    private fun folder(context: Context) = File(context.cacheDir, "diagnostics-share").apply { mkdirs() }
    fun file(context: Context, name: String): File {
        require(name.matches(Regex("归账-诊断-[A-Za-z0-9-]+\\.zip")))
        return File(folder(context), name)
    }
    /** Explicit allowlist; never iterate database/files/preferences directories or call logcat. */
    fun create(context: Context, problem: String): File {
        val c = context.container
        val config = c.llmStore.load()
        DiagnosticRedactor.rememberSecret(config.apiKey)
        DiagnosticRedactor.rememberSecret(c.tokenStore.token)
        val permission = AutoPermissions.read(context)
        val metadata = JSONObject()
            .put("format", 1).put("created_at", Instant.now().toString())
            .put("version", BuildConfig.VERSION_NAME).put("build", BuildConfig.VERSION_CODE)
            .put("debug", BuildConfig.DEBUG).put("package", context.packageName)
            .put("manufacturer", Build.MANUFACTURER).put("model", Build.MODEL)
            .put("android", Build.VERSION.RELEASE).put("sdk", Build.VERSION.SDK_INT)
            .put("timezone", java.time.ZoneId.systemDefault().id)
            .put("accessibility_granted", permission.accessibilityGranted)
            .put("accessibility_connected", permission.accessibilityConnected)
            .put("accessibility_status", permission.status.name)
            .put("accessibility_master", permission.masterEnabled ?: JSONObject.NULL)
            .put("accessibility_secure_selected", permission.secureServiceEnabled ?: JSONObject.NULL)
            .put("accessibility_manager_selected", permission.managerServiceEnabled ?: JSONObject.NULL)
            .put("accessibility_other_installation", permission.otherInstallationEnabled)
            .put("accessibility_query_errors", org.json.JSONArray(permission.queryErrors))
            .put("accessibility_capture_enabled", c.autoBookStore.accessibilityEnabled)
            .put("prefer_wallet_screenshot", c.autoBookStore.preferWalletScreenshot)
            .put("overlay_granted", Settings.canDrawOverlays(context))
            .put("notifications_granted", NotificationManagerCompat.from(context).areNotificationsEnabled())
            .put("cloud_configured", config.isConfigured).put("cloud_model", config.model)
            .put("cloud_only_screenshots", config.cloudOnlyScreenshots)
            .put("nas_paired", c.tokenStore.isPaired)
            .put("page_recording_active", DiagnosticLog.pageRecordingUntil() > 0)
            .put("daily_monitoring_enabled", DiagnosticLog.dailyMonitoringEnabled())
            .put("daily_monitor_retention_days",14)
            .put("dropped_log_events", DiagnosticLog.droppedEvents())
        val dir = folder(context)
        // Keep recent chooser grants usable, while bounding abandoned exports.
        dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }?.forEachIndexed { i, f ->
            if (i >= 7 || f.lastModified() < System.currentTimeMillis() - 24 * 60 * 60 * 1000L) f.delete()
        }
        val target = file(context, "归账-诊断-${UUID.randomUUID()}.zip")
        try {
            ZipOutputStream(target.outputStream()).use { zip ->
                fun entry(name: String, text: String) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(DiagnosticRedactor.clean(text, pageContent = true).toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
                entry("environment.json", metadata.toString(2))
                entry("problem.txt", problem.take(3000).ifBlank { "未填写问题说明" })
                entry("events.log", DiagnosticLog.snapshot().ifBlank { "暂时没有运行日志。请复现问题后再次导出。" })
                entry("capture-trace.json", CaptureDiagnostics.snapshot())
                entry("daily-monitor.log",DiagnosticLog.dailySnapshot())
                entry("service-health.json", kapi.ledger.auto.ServiceRuntimeInspection.read(context)
                    .toJson(c.autoServiceHealth.state.value, c.autoServiceHealth.persistenceFailed).toString(2))
                entry("说明.txt", "归账诊断包\n包含设备和权限状态、近期应用运行日志、读屏连接记录、本应用主进程退出原因及后台限制状态，以及用户主动开启的短时识别现场。\n不包含账本数据库、截图文件、配置文件、API Key、NAS令牌或设备唯一编号。\n日志可能包含商户、金额、交易时间等，请检查后再分享。\n交易编号被替换为稳定标识，方便分析重复识别。\n不读取系统日志或其他App数据；系统退出信息仅查询归账主进程。若系统根本没有派发事件，日志也可能没有对应页面。")
            }
            return target
        } catch (error: Throwable) { target.delete(); throw error }
    }
    fun clearLocalLogs(context: Context) {
        DiagnosticLog.stopPageRecording()
        DiagnosticLog.clear()
        CaptureDiagnostics.clear()
        context.container.autoServiceHealth.clear()
        folder(context).listFiles()?.filter { it.isFile }?.forEach { it.delete() }
    }
    fun shareIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".diagnostics", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("归账诊断日志", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
