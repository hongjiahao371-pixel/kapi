package kapi.ledger.update

import android.content.Context
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kapi.core.update.AndroidRelease
import kapi.ledger.BuildConfig
import kapi.ledger.privacy.PrivacyAccess

internal enum class Phase { IDLE, CHECKING, CURRENT, AVAILABLE, DOWNLOADING, VERIFYING, READY }

internal data class UpdateState(
    val auto: Boolean, val phase: Phase = Phase.IDLE, val release: AndroidRelease? = null,
    val progress: Int = 0, val error: String? = null, val show: Boolean = false,
    val preview: Boolean = false, val notice: Boolean = false, val source: String = ""
) {
    val busy get() = phase in setOf(Phase.CHECKING, Phase.DOWNLOADING, Phase.VERIFYING)
    val summary get() = when (phase) {
        Phase.IDLE -> if (auto) "已开启自动检查" else "手动检查 · 自动检查已关闭"
        Phase.CURRENT -> "已是最新版本"
        Phase.CHECKING -> "正在检查更新…"
        Phase.AVAILABLE -> "发现新版本 " + release?.version
        Phase.DOWNLOADING -> "正在下载 " + progress + "%"
        Phase.VERIFYING -> "正在校验安装包…"
        Phase.READY -> "版本 " + release?.version + " 已下载"
    }
}

/** All state changes run on the main thread. A single operation owns the cache at a time. */
internal class AppUpdates(private val context: Context, private val client: UpdateClient = UpdateClient(),
                          private val eligible: () -> Boolean = { false }) {
    private val prefs = context.getSharedPreferences("app-updates", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var plan: UpdatePlan? = null
    private val dir get() = File(context.cacheDir, "updates")
    private val installed = BuildConfig.VERSION_CODE.toLong()
    private fun wantsPreview() = context.packageName == "kapi.ledger" && eligible() &&
        prefs.getBoolean("preview", "-beta." in BuildConfig.VERSION_NAME)
    private val mutable = MutableStateFlow(UpdateState(prefs.getBoolean("auto", false), preview = wantsPreview()))
    fun setPreview(on: Boolean) {
        if (ui.busy || (on && (context.packageName != "kapi.ledger" || !eligible()))) return
        prefs.edit().putBoolean("preview", on).remove("seen").remove("lastAttempt").apply()
        plan = null
        ui = UpdateState(ui.auto, show = ui.show, preview = on)
        if (PrivacyAccess.allowed) checkNow()
    }
    val state = mutable.asStateFlow()
    private var ui: UpdateState
        get() = mutable.value
        set(value) { mutable.value = value }
    private var job: Job? = null
    private val lock = Mutex()
    private fun apk(r: AndroidRelease) = File(dir, "update-" + r.code + ".apk")

    init {
        scope.launch {
            lock.withLock {
                withContext(Dispatchers.IO) {
                    dir.listFiles()?.forEach { file ->
                        val code = file.name.removePrefix("update-").removeSuffix(".apk").toLongOrNull()
                        if (file.name.endsWith(".part") || (code != null && code <= installed)) file.delete()
                    }
                }
            }
        }
    }

    fun foreground(now: Long = System.currentTimeMillis()) {
        if (!ui.auto || !PrivacyAccess.allowed || ui.busy || ui.show || ui.phase == Phase.READY) return
        val last = prefs.getLong("lastAttempt", 0L)
        if (last == 0L || now - last !in 0L until 86_400_000L) checkNow(automatic = true)
    }

    fun setAuto(on: Boolean) {
        if (on && !PrivacyAccess.allowed) return
        if (!on && ui.phase == Phase.CHECKING) cancel()
        prefs.edit().putBoolean("auto", on).apply()
        ui = ui.copy(auto = on, notice = false)
        if (on && ui.phase == Phase.IDLE) checkNow()
    }

    fun pause() {
        cancel()
        setAuto(false)
        plan = null
        ui = UpdateState(false)
    }

    fun open() {
        dismissNotice()
        ui = ui.copy(show = true)
        if (ui.phase in setOf(Phase.IDLE, Phase.CURRENT, Phase.AVAILABLE)) checkNow()
    }
    fun close() { ui = ui.copy(show = false) }
    fun dismissNotice() {
        ui.release?.let { prefs.edit().putLong("seen", it.code).apply() }
        ui = ui.copy(notice = false)
    }
    fun error(message: String) { ui = ui.copy(error = message) }

    fun cancel() {
        job?.cancel()
        client.cancel()
        ui = ui.copy(phase = if (ui.release == null) Phase.IDLE else Phase.AVAILABLE, error = null)
    }

    private fun runTask(phase: Phase, block: suspend () -> Unit) {
        ui = ui.copy(phase = phase, progress = 0, error = null, notice = false, source = if (phase == Phase.CHECKING) "" else ui.source)
        job = scope.launch {
            lock.lock()
            try {
                ensureActive()
                block()
            } catch (e: Exception) {
                ensureActive()
                ui = ui.copy(phase = if (ui.release == null) Phase.IDLE else Phase.AVAILABLE,
                    error = (e as? UpdateFailure)?.message ?: "无法完成更新，请检查网络和可用空间后重试。")
            } finally { lock.unlock() }
        }
    }

    fun checkNow(automatic: Boolean = false) {
        if (ui.busy) return
        if (!PrivacyAccess.allowed) return error("本地模式已暂停联网，请在隐私与权限中开启。")
        if (context.packageName !in setOf("kapi.ledger", "kapi.ledger.debug"))
            return error("当前为独立验收包，不能覆盖安装正式版。")
        prefs.edit().putLong("lastAttempt", System.currentTimeMillis()).apply()
        runTask(Phase.CHECKING) {
            val preview = wantsPreview()
            ui = ui.copy(preview = preview)
            val found = withContext(Dispatchers.IO) { client.plan(context.packageName, preview) }
            plan = found
            val release = found.release
            val source = if (found.previewUnavailable && !found.localOnly) "已检查正式版，暂无可验证的内测版本" else if (found.localOnly) "仅核对了已配对 NAS，未能核对在线版本" else
                "更新来源 · " + found.routes.first().label
            if (!release.newerThan(installed)) {
                ui = ui.copy(phase = if (found.localOnly) Phase.IDLE else Phase.CURRENT, release = null,
                    source = if (found.localOnly) "NAS 暂无更高版本，未能核对在线版本" else source)
            } else {
                val ready = withContext(Dispatchers.IO) {
                    val file = apk(release)
                    file.exists() && try { verifyApk(context, file, release); true }
                    catch (_: Exception) { file.delete(); false }
                }
                val notify = automatic && ui.auto && !ui.show && prefs.getLong("seen", 0) != release.code
                if (ui.show) prefs.edit().putLong("seen", release.code).apply()
                ui = ui.copy(phase = if (ready) Phase.READY else Phase.AVAILABLE, release = release, notice = notify, source = source)
            }
        }
    }

    fun download() {
        val selected = plan ?: return
        val r = selected.release
        if ("-beta." in r.version && !wantsPreview()) return setPreview(false)
        if (ui.phase != Phase.AVAILABLE || !PrivacyAccess.allowed) return
        runTask(Phase.DOWNLOADING) {
            val output = apk(r)
            val route = withContext(Dispatchers.IO) {
                dir.mkdirs()
                if (dir.usableSpace < r.size + 1048576) throw UpdateFailure("空间不足，请清理后重试。")
                dir.listFiles()?.forEach { it.delete() }
                val task = coroutineContext.job
                client.download(selected, output) { label, value ->
                    scope.launch { if (task.isActive && ui.phase == Phase.DOWNLOADING) ui = ui.copy(progress = value, source = label) }
                }
            }
            ui = ui.copy(phase = Phase.VERIFYING, source = route)
            verified(r)
        }
    }

    fun install(handoff: (File) -> Unit) {
        val r = ui.release ?: return
        if (ui.phase != Phase.READY || !PrivacyAccess.allowed) return
        if ("-beta." in r.version && !wantsPreview()) return setPreview(false)
        runTask(Phase.VERIFYING) {
            val file = verified(r)
            if (ui.show) handoff(file)
        }
    }

    private suspend fun verified(r: AndroidRelease): File {
        val file = apk(r)
        withContext(Dispatchers.IO) {
            try { verifyApk(context, file, r) } catch (e: Exception) { file.delete(); throw e }
        }
        ui = ui.copy(phase = Phase.READY)
        return file
    }
}
