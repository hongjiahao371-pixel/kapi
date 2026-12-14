package kapi.ledger.auto

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Read-only inspection. Never write secure settings or start/bind an accessibility service. */
object AutoPermissions {
    fun read(context: Context): AutoPermissionState {
        val ctx = context.applicationContext
        val errors = mutableListOf<String>()
        fun <T> query(source: String, read: () -> T): T? = try { read() }
            catch (error: RuntimeException) { errors += "$source:${error.javaClass.simpleName}"; null }
        val expected = ComponentName(ctx, KapiAccessibilityService::class.java)
        val master = query("master") {
            Settings.Secure.getInt(ctx.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, -1)
                .takeIf { it == 0 || it == 1 }?.let { it == 1 }
        }
        val selected = query("secure") {
            enabledComponents(Settings.Secure.getString(ctx.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES))
        }
        val managerSelected = query("manager") {
            val manager = ctx.getSystemService(AccessibilityManager::class.java)
                ?: throw IllegalStateException("AccessibilityManager unavailable")
            manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
                val service = it.resolveInfo?.serviceInfo
                val component = if (service != null) ComponentName(service.packageName, service.name)
                    else ComponentName.unflattenFromString(it.id.orEmpty())
                component == expected
            }
        }
        return AutoPermissionState(
            // Read this AFTER the Binder queries: a connection can arrive while they run.
            accessibilityConnected = KapiAccessibilityService.isRunning,
            secureServiceEnabled = selected?.contains(expected),
            managerServiceEnabled = managerSelected,
            masterEnabled = master,
            otherInstallationEnabled = selected?.any {
                it.packageName != expected.packageName && it.packageName.startsWith("kapi.ledger") &&
                    it.className == expected.className
            } == true,
            queryErrors = errors,
        )
    }

    internal fun enabledComponents(raw: String?): Set<ComponentName> = raw.orEmpty().split(':')
        .mapNotNull { ComponentName.unflattenFromString(it.trim()) }.toSet()

    /** Observe both secure selection and the framework's enabled-service list.
     * Older Huawei Android versions use the secure observer + global listener.
     * Registration failures must not prevent the initial read or UI from opening. */
    internal fun changes(context: Context): Flow<Unit> = callbackFlow {
        val ctx = context.applicationContext
        val resolver = ctx.contentResolver
        val handler = Handler(Looper.getMainLooper())
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }
        }
        for (key in listOf(Settings.Secure.ACCESSIBILITY_ENABLED, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)) {
            runCatching { resolver.registerContentObserver(Settings.Secure.getUriFor(key), false, observer) }
        }
        val manager = ctx.getSystemService(AccessibilityManager::class.java)
        val listener = AccessibilityManager.AccessibilityStateChangeListener { trySend(Unit) }
        runCatching { manager?.addAccessibilityStateChangeListener(listener, handler) }
        val stopServices = if (Build.VERSION.SDK_INT >= 33 && manager != null)
            watchServices(manager) { trySend(Unit) } else ({})
        trySend(Unit)
        awaitClose {
            runCatching { resolver.unregisterContentObserver(observer) }
            runCatching { manager?.removeAccessibilityStateChangeListener(listener) }
            stopServices()
        }
    }

    @androidx.annotation.RequiresApi(33)
    private fun watchServices(manager: AccessibilityManager, changed: () -> Unit): () -> Unit {
        val listener = AccessibilityManager.AccessibilityServicesStateChangeListener { changed() }
        runCatching { manager.addAccessibilityServicesStateChangeListener(listener) }
        return { runCatching { manager.removeAccessibilityServicesStateChangeListener(listener) }; Unit }
    }

    /**
     * 跳到无障碍设置列表。
     *
     * **第一次点开就是"触发拦截"那一步**——见 [SIDELOAD_RESTRICTION]。
     */
    fun openAccessibilitySettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return start(context, intent)
    }

    /**
     * 跳到本 App 的信息页，也就是「允许受限设置」所在的地方。
     *
     * 用 `ACTION_APPLICATION_DETAILS_SETTINGS` + `package:` Uri。注意
     * `ACTION_APP_INFO_SETTINGS` 这个常量**不存在**——`Settings` 类里只有
     * `EXTRA_APP_PACKAGE` 那个字符串，没有配套的 action，硬写会编译不过。
     */
    fun openAppInfoSettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return start(context, intent)
    }

    private fun start(context: Context, intent: Intent): Boolean = runCatching {
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    /**
     * 侧载 APK 被系统「受限设置」挡住时的完整手动路径。
     *
     * 事实基础（多来源一致：Android Police、XDA、Mishaal Rahman 的说明、
     * 以及几份厂商整理）：
     *  - Android 13 起，**非会话安装器**装的包（也就是从浏览器/聊天/文件管理器
     *    装的侧载）无法直接开启**无障碍**。
     *  - 绕过办法是 App 信息页右上角 ⋮ 里的「允许受限设置」。
     *  - **但这个菜单项平时不显示**，必须先在无障碍列表里点一次那个灰掉的
     *    开关、被弹窗拦下之后，系统才把它放出来。跳过这一步的用户会得出
     *    "我的手机没有这个选项"的结论——这正是绝大多数人卡住的地方。
     *  - 小米/红米（MIUI 14+/澎湃）需要**先打开开发者选项**才显示该入口。
     *
     * 所以界面上必须写全这三步，不能只写"去 App 信息里打开"。
     */
    const val SIDELOAD_RESTRICTION: String =
        "如果你在系统设置里找不到这个开关：\n" +
            "① 先去无障碍列表里点一次那个灰掉的开关，被弹窗拦下" +
            "② 再回到本 App 的信息页，右上角 ⋮ 里才会出现「允许受限设置」" +
            "③ 打开它，回来重新勾选\n" +
            "（小米 / 澎湃需要先开启开发者选项）"
}
