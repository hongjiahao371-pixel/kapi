package kapi.ledger.auto

/** Settings describe the user's selection; only a binding callback proves a live service.
 * A missing/denied OEM query is unknown, never evidence that the user turned it off. */
data class AutoPermissionState(
    val accessibilityConnected: Boolean,
    val secureServiceEnabled: Boolean?,
    val managerServiceEnabled: Boolean?,
    val masterEnabled: Boolean?,
    val otherInstallationEnabled: Boolean = false,
    val queryErrors: List<String> = emptyList(),
) {
    val accessibilityGranted: Boolean
        get() = accessibilityConnected || secureServiceEnabled == true || managerServiceEnabled == true
    val accessibilityLive: Boolean get() = accessibilityConnected
    val anythingWorks: Boolean get() = accessibilityLive

    enum class Status { CONNECTED, DISCONNECTED, SYSTEM_PAUSED, UNKNOWN, NOT_GRANTED }
    val status: Status get() = when {
        accessibilityConnected -> Status.CONNECTED
        accessibilityGranted && masterEnabled == false && managerServiceEnabled != true -> Status.SYSTEM_PAUSED
        accessibilityGranted -> Status.DISCONNECTED
        secureServiceEnabled == null || managerServiceEnabled == null -> Status.UNKNOWN
        else -> Status.NOT_GRANTED
    }
    val label: String get() = when (status) {
        Status.CONNECTED -> "已连接"
        Status.DISCONNECTED -> "已授权 · 未连接"
        Status.SYSTEM_PAUSED -> "系统已暂停"
        Status.UNKNOWN -> "状态待检查"
        Status.NOT_GRANTED -> "未开启"
    }

    fun explain(): String = when (status) {
        Status.CONNECTED -> "读屏服务已连接，支持的支付和账单页面会自动识别"
        Status.DISCONNECTED -> "系统已开启授权，但读屏服务尚未连接。若持续如此，请在系统设置关闭再开启本版本的归账服务；华为用户也可检查启动管理是否允许后台运行"
        Status.SYSTEM_PAUSED -> "归账服务已勾选，但系统无障碍当前暂停，读屏尚未连接。请在系统无障碍设置中检查服务状态"
        Status.UNKNOWN -> "暂时无法读取系统授权状态，请返回后重试或导出诊断日志；这不代表你没有开启"
        Status.NOT_GRANTED -> if (otherInstallationEnabled)
            "检测到开启的是另一个归账安装版本，请在系统无障碍中选择当前这个归账"
        else "尚未检测到本版本的归账服务授权，请到系统无障碍设置中开启"
    }
}
