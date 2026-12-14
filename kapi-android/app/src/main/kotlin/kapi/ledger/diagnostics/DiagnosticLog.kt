package kapi.ledger.diagnostics

import android.content.Context
import android.os.SystemClock
import android.util.Log as AndroidLog
import java.io.File
import java.time.Instant
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** App-owned ring log works in release builds, without READ_LOGS or a persistent logcat process. */
object DiagnosticLog {
    const val DEBUG = AndroidLog.DEBUG
    const val INFO = AndroidLog.INFO
    @Volatile private var journal: DiagnosticJournal? = null
    @Volatile private var monitor: UsageMonitor? = null
    private var lastHealthAt=0L
    private var crashHandlerInstalled = false
    @Synchronized fun pause() {
        journal = null; monitor = null; pageUntil = 0
        prefs?.edit()?.remove("page_until")?.apply()
    }
    @Volatile private var pageUntil = 0L
    private var prefs: android.content.SharedPreferences? = null
    private val dropped = AtomicInteger()
    private val worker = ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, ArrayBlockingQueue(128),
        { task -> Thread(task, "guizhang-diagnostics").apply { isDaemon = true } }, ThreadPoolExecutor.AbortPolicy())
        .apply { allowCoreThreadTimeOut(true) }
    private var lastPage = ""
    private var lastPageAt = 0L

    @Synchronized fun initialize(context: Context) {
        if (journal != null) return
        journal = DiagnosticJournal(File(context.filesDir, "diagnostics"))
        prefs = context.getSharedPreferences("diagnostics", Context.MODE_PRIVATE)
        monitor = UsageMonitor(context.applicationContext)
        pageUntil = prefs?.getLong("page_until", 0) ?: 0
        // Preserve the platform's crash handling; do not swallow or restart a crashing app.
        if (!crashHandlerInstalled) {
        crashHandlerInstalled = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { journal?.append(format("E", "Crash", "thread=${thread.name}\n" + AndroidLog.getStackTraceString(error))) }
            runCatching { monitor?.record("E","Crash","",error) }
            previous?.uncaughtException(thread, error)
        }
        }
        i("Diagnostics", "应用启动，进程=${android.os.Process.myPid()}")
    }
    fun pageRecordingUntil(): Long = pageUntil.takeIf { it > System.currentTimeMillis() } ?: 0
    fun startPageRecording() {
        pageUntil = System.currentTimeMillis() + 15 * 60 * 1000
        prefs?.edit()?.putLong("page_until", pageUntil)?.apply()
        i("Diagnostics", "用户开启15分钟识别现场记录")
    }
    fun stopPageRecording() {
        pageUntil = 0; prefs?.edit()?.remove("page_until")?.apply()
        i("Diagnostics", "识别现场记录已结束")
    }
    @Synchronized fun page(tag: String, origin: String, text: String) {
        if (pageRecordingUntil() == 0L) return
        val now = SystemClock.elapsedRealtime()
        val key = "$tag/$origin/${text.hashCode()}"
        if (lastPage == key && now - lastPageAt < 3000) return
        lastPage = key; lastPageAt = now
        enqueue(format("D", tag, "现场[$origin]，字符数=${text.length}\n${text.take(12_000)}", page = true))
    }
    private fun format(level: String, tag: String, text: String, page: Boolean = false) =
        "${Instant.now()} $level/$tag ${DiagnosticRedactor.clean(text, pageContent = page).take(16_000)}"
    private fun enqueue(line: String) {
        val target = journal ?: return
        try { worker.execute { runCatching { target.append(line) }.onFailure { dropped.incrementAndGet() } } } catch (_: java.util.concurrent.RejectedExecutionException) { dropped.incrementAndGet() }
    }
    private fun record(level: String, tag: String, message: String, error: Throwable?) {
        val line=format(level, tag, message + (error?.let { "\n" + AndroidLog.getStackTraceString(it) } ?: ""))
        val target=journal ?: return
        try { worker.execute {
            runCatching {target.append(line)}.onFailure {dropped.incrementAndGet()}
            runCatching {monitor?.record(level,tag,message,error)}.onFailure {dropped.incrementAndGet()}
        } } catch(_:java.util.concurrent.RejectedExecutionException){dropped.incrementAndGet()}
    }
    fun d(tag: String, message: String): Int { record("D", tag, message, null); return AndroidLog.d(tag, message) }
    fun i(tag: String, message: String): Int { record("I", tag, message, null); return AndroidLog.i(tag, message) }
    fun w(tag: String, message: String, error: Throwable? = null): Int { record("W", tag, message, error); return AndroidLog.w(tag, message, error) }
    fun e(tag: String, message: String, error: Throwable? = null): Int { record("E", tag, message, error); return AndroidLog.e(tag, message, error) }
    /** Called only off the UI thread. Queue barrier gives the export a consistent recent snapshot. */
    fun snapshot(): String {
        val barrier = worker.submit<String> { journal?.read().orEmpty() }
        return DiagnosticRedactor.clean(barrier.get(5, TimeUnit.SECONDS), pageContent = true)
    }
    fun dailyMonitoringEnabled():Boolean = monitor?.enabled==true
    /** Call off the UI thread. Enabling persists across app/process/device restarts. */
    fun setDailyMonitoring(context:Context,enabled:Boolean) {
        worker.submit {checkNotNull(monitor).setEnabled(enabled);if(enabled)monitor?.health(context.applicationContext)}.get(5,TimeUnit.SECONDS)
    }
    @Synchronized fun recordHealth(context:Context) {
        if(!dailyMonitoringEnabled())return
        val now=SystemClock.elapsedRealtime();if(lastHealthAt>0 && now-lastHealthAt<30_000)return
        lastHealthAt=now
        try {worker.execute {runCatching {monitor?.health(context.applicationContext)}.onFailure {dropped.incrementAndGet()}}}
        catch(_:java.util.concurrent.RejectedExecutionException){dropped.incrementAndGet()}
    }
    fun dailySnapshot():String = worker.submit<String> {monitor?.snapshot().orEmpty()}.get(5,TimeUnit.SECONDS)
    fun clear() { worker.submit { journal?.clear();monitor?.clear() }.get(5, TimeUnit.SECONDS) }
    fun droppedEvents(): Int = dropped.get()
}
