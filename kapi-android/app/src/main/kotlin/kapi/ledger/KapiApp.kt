package kapi.ledger

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import kapi.ledger.diagnostics.DiagnosticLog as Log
import androidx.work.Configuration
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import kapi.ledger.sync.SyncWorker
import java.util.concurrent.TimeUnit

class KapiApp : Application(), Configuration.Provider {

    lateinit var privacy: kapi.ledger.privacy.PrivacyStore
        private set
    // No background polling. The monitor only runs after consent and an explicit
    // lifecycle signal. An enabled setting alone never starts an accessibility service.
    internal val readerRecovery by lazy {
        kapi.ledger.auto.ReaderRecovery(
            scope = kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate),
            enabled = { kapi.ledger.privacy.PrivacyAccess.allowed && container.autoBookStore.accessibilityEnabled },
            ensureBoundReader = { kapi.ledger.auto.KapiAccessibilityService.instance?.ensureReader() == true },
            status = { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                kapi.ledger.auto.AutoPermissions.read(this@KapiApp).status
            } },
            report = { Log.i("KapiA11y", "读屏连接复核 " + it.name) },
        )
    }
    private var consentServicesStarted = false
    private var healthCallbacksRegistered = false
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        privacy = kapi.ledger.privacy.PrivacyStore(this)
        kapi.ledger.privacy.PrivacyAccess.install(this, privacy)
    }

    lateinit var container: AppContainer
        private set

    // WorkManager initializes on first getInstance() with this configuration.
    // Its default Startup initializer is removed in the manifest; other initializers
    // remain, so lifecycle/profile support is unaffected.
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setMinimumLoggingLevel(
                if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                    Log.DEBUG
                } else {
                    Log.INFO
                },
            )
            .build()

    internal lateinit var handoff: kapi.ledger.migration.Handoff
        private set

    internal fun pauseForHandoff() {
        kapi.ledger.privacy.PrivacyAccess.migrationPaused = true
        container.purchases.onBackground()
        container.updates.cancel()
        readerRecovery.stop()
        kapi.ledger.auto.KapiAccessibilityService.instance?.pauseReader()
        kapi.ledger.auto.ReceiptLiveNotification.cancel(this)
        stopService(android.content.Intent(this,kapi.ledger.auto.BillOverlayService::class.java))
        consentServicesStarted = false
        runCatching {
            val wm = WorkManager.getInstance(this)
            listOf(SYNC_PERIODIC,SYNC_ONCE,"kapi-reminders","kapi-reminders-open").forEach { wm.cancelUniqueWork(it) }
        }
    }

    internal fun reloadAfterHandoff() {
        check(kapi.ledger.privacy.PrivacyAccess.migrationPaused && !container.db.isOpen)
        container = AppContainer(this)
    }

    internal fun resumeAfterHandoff() {
        kapi.ledger.privacy.PrivacyAccess.migrationPaused = false
        if (kapi.ledger.privacy.PrivacyAccess.allowed) {
            startConsentedServices()
            container.purchases.onForeground()
            readerRecovery.inspect()
        }
    }

    override fun onCreate() {
        super.onCreate()

        handoff = kapi.ledger.migration.Handoff(this)
        container = AppContainer(this)
        if (privacy.mode.value == kapi.ledger.privacy.PrivacyMode.ACCEPTED) startConsentedServices()
    }

    fun acceptPrivacy() {
        privacy.accept()
        container.purchases.onPrivacyChanged()
        startConsentedServices()
        readerRecovery.inspect()
    }

    fun useLocalOnly() {
        privacy.useLocalOnly()
        container.updates.pause()
        container.purchases.onPrivacyChanged()
        kapi.ledger.privacy.PrivacyAccess.pauseOptionalSdkWork()
        consentServicesStarted = false
        readerRecovery.stop()
        kapi.ledger.auto.KapiAccessibilityService.instance?.pauseReader()
        kapi.ledger.auto.ReceiptLiveNotification.cancel(this)
        stopService(android.content.Intent(this, kapi.ledger.auto.BillOverlayService::class.java))
        kapi.ledger.llm.OcrRecognizer.releaseOnMemoryPressure()
        kapi.ledger.diagnostics.DiagnosticLog.pause()
        val wm = WorkManager.getInstance(this)
        listOf(SYNC_PERIODIC, SYNC_ONCE, "kapi-reminders", "kapi-reminders-open").forEach { wm.cancelUniqueWork(it) }
    }

    private fun startConsentedServices() {
        if (consentServicesStarted || !kapi.ledger.privacy.PrivacyAccess.allowed) return
        consentServicesStarted = true
        runCatching { kapi.ledger.diagnostics.DiagnosticLog.initialize(this) }
        container.autoServiceHealth.started()
        readerRecovery.inspect()
        kapi.ledger.diagnostics.DiagnosticLog.recordHealth(this)
        if (!healthCallbacksRegistered) {
        healthCallbacksRegistered = true
        registerActivityLifecycleCallbacks(object:ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity:android.app.Activity) {
                if (kapi.ledger.privacy.PrivacyAccess.allowed) {
                    readerRecovery.inspect()
                    kapi.ledger.diagnostics.DiagnosticLog.recordHealth(this@KapiApp)
                }
            }
            override fun onActivityCreated(activity:android.app.Activity,state:android.os.Bundle?) {}
            override fun onActivityStarted(activity:android.app.Activity) {}
            override fun onActivityPaused(activity:android.app.Activity) {}
            override fun onActivityStopped(activity:android.app.Activity) {}
            override fun onActivitySaveInstanceState(activity:android.app.Activity,state:android.os.Bundle) {}
            override fun onActivityDestroyed(activity:android.app.Activity) {}
        })
        }

        // 同步调度失败**绝不能**让 App 起不来。
        //
        // 记账是纯本地功能，NAS 同步只是锦上添花。工作区里已经因为「摘掉
        // WorkManager 自动初始化却没手动 initialize()」导致过一次启动闪退——
        // 一个可选功能的初始化问题，把整个 App 连同用户所有账本一起锁死，
        // 代价和收益完全不成比例。所以这里整个包起来，失败只记日志。
        try {
            scheduleSync()
        } catch (t: Throwable) {
            Log.e(TAG, "同步调度初始化失败，App 继续以纯本地模式运行", t)
            // 但也不能就这么算了：调度失败 = 用户配好的 NAS 同步**永远不会跑**，
            // 界面上看不出来，只会觉得「同步是坏的」。所以启动完成后重试一次。
            Handler(Looper.getMainLooper()).postDelayed({
                try {
                    scheduleSync()
                    Log.i(TAG, "同步调度重试成功")
                } catch (t2: Throwable) {
                    Log.e(TAG, "同步调度重试仍失败，NAS 同步不会自动执行", t2)
                }
            }, RETRY_DELAY_MS)
        }
    }

    override fun onTrimMemory(level:Int) {
        super.onTrimMemory(level)
        if(level>=android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
            kapi.ledger.llm.OcrRecognizer.releaseOnMemoryPressure()
    }

    private fun scheduleSync() {
        if (!kapi.ledger.privacy.PrivacyAccess.allowed) return
        val wm = WorkManager.getInstance(this)

        // ---- 同步调度 ----
        //
        // 「人在外面正常记账，回家连上 WiFi 自动同步」是这个产品的核心设定，
        // 所以**主路径不是定时器，是网络约束**：
        //
        //   UNMETERED 的 PeriodicWork —— 回家连上非计费 WiFi，系统保证会跑。
        //     占日常同步的 90% 以上。
        //
        // 刻意**不用**前台常驻服务：为了几分钟的同步把一个常驻通知挂在用户
        // 屏幕上，代价（耗电 + 用户的信任）远大于收益。
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.UNMETERED)
            .build()

        wm.enqueueUniquePeriodicWork("kapi-reminders", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<kapi.ledger.data.ReminderWorker>(24, TimeUnit.HOURS).build())
        wm.enqueueUniqueWork("kapi-reminders-open", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<kapi.ledger.data.ReminderWorker>().build())
        wm.enqueueUniquePeriodicWork(
            SYNC_PERIODIC,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .setBackoffCriteria(
                    androidx.work.BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS,
                )
                .build(),
        )

        // 记账后 5 分钟推一把：人在外面如果正好连着 WiFi，就顺手同步掉了。
        wm.enqueueUniqueWork(
            SYNC_ONCE,
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(constraints)
                .build(),
        )
    }

    companion object {
        private const val TAG = "KapiApp"
        const val SYNC_PERIODIC = "kapi-sync-periodic"
        const val SYNC_ONCE = "kapi-sync-once"

        // 退避到启动流程彻底结束之后再试：此时 ContentProvider 初始化、Room
        // 打开这些前置动作都已经完成，不会再和启动抢资源。
        private const val RETRY_DELAY_MS = 1_500L
    }
}

val Context.container: AppContainer
    get() = (applicationContext as KapiApp).container
