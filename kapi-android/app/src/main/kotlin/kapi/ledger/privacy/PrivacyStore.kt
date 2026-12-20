package kapi.ledger.privacy

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Interceptor
import java.io.IOException

enum class PrivacyMode { REVIEW, LOCAL_ONLY, ACCEPTED }

/** Consent lives outside the ledger, credentials and entitlement stores. */
class PrivacyStore(context: Context) {
    // Application.attachBaseContext runs before Android publishes applicationContext.
    // The already attached base context is valid at this stage.
    private val prefs = (context.applicationContext ?: context).getSharedPreferences("guizhang_privacy", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(when {
        prefs.getString("accepted_version", null) == VERSION -> PrivacyMode.ACCEPTED
        prefs.getBoolean("local_only", false) -> PrivacyMode.LOCAL_ONLY
        else -> PrivacyMode.REVIEW
    })
    val mode = mutable.asStateFlow()

    fun accept() {
        check(prefs.edit().putString("accepted_version", VERSION).putBoolean("local_only", false).commit()) {
            "未能保存隐私选择，请重试"
        }
        PrivacyAccess.update(true)
        mutable.value = PrivacyMode.ACCEPTED
    }

    fun useLocalOnly() {
        // Close the gate before persisting: concurrent requests must not escape on withdrawal.
        PrivacyAccess.update(false)
        check(prefs.edit().remove("accepted_version").putBoolean("local_only", true).commit()) {
            "未能保存隐私选择，请重试"
        }
        mutable.value = PrivacyMode.LOCAL_ONLY
    }

    companion object { const val VERSION = "2026-11-02" }
}

/** Installed in Application.attachBaseContext, before Android starts library providers. */
object PrivacyAccess {
    @Volatile private var installed = false
    @Volatile private var accepted = false
    @Volatile private var context: Context? = null
    internal fun receiptAssets() = context?.assets?.takeIf { allowed }
    @Volatile internal var ocrInitialized = false
        private set
    @Volatile internal var migrationPaused = false
    val allowed: Boolean get() = !migrationPaused && (!installed || accepted)
    fun install(context: Context, store: PrivacyStore) {
        this.context = context.applicationContext ?: context
        accepted = store.mode.value == PrivacyMode.ACCEPTED
        installed = true
        if (!accepted) pauseOptionalSdkWork()
    }
    @Synchronized internal fun update(value: Boolean) { accepted = value }
    fun requireConsent() {
        if (!allowed) throw IOException("当前为本地模式。请先在“设置 → 隐私与权限”阅读并同意隐私政策，再使用联网或截图识别功能。")
    }
    val interceptor = Interceptor { chain -> requireConsent(); chain.proceed(chain.request()) }

    private val sdkJobComponents = listOf(
        "com.google.android.datatransport.runtime.scheduling.jobscheduling.JobInfoSchedulerService",
        "com.google.android.datatransport.runtime.scheduling.jobscheduling.AlarmManagerSchedulerBroadcastReceiver",
    )
    private fun sdkJobsEnabled(value: Boolean) {
        val ctx = context ?: return
        sdkJobComponents.forEach { name ->
            ctx.packageManager.setComponentEnabledSetting(android.content.ComponentName(ctx, name),
                if (value) android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED else android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                android.content.pm.PackageManager.DONT_KILL_APP)
        }
    }
    @Synchronized fun pauseOptionalSdkWork() {
        sdkJobsEnabled(false)
        val scheduler = context?.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? android.app.job.JobScheduler ?: return
        scheduler.allPendingJobs.filter { it.service.className.startsWith("com.google.android.datatransport.") }
            .forEach { scheduler.cancel(it.id) }
    }

    @Synchronized fun initializeOcr() {
        requireConsent()
        sdkJobsEnabled(true)
        if (ocrInitialized) return
        context?.let {
            com.google.mlkit.common.MlKit.initialize(it)
            ocrInitialized = true
        }
    }
}
