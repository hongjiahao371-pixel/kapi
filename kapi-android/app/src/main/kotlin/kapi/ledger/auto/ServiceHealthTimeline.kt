package kapi.ledger.auto

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** Diagnostic history only: never used to grant permissions, restart capture or identify bills. */
@Serializable
data class ServiceHealthTimeline(
    @Transient val owner: String? = null,
    val lastConnectedAt: Long? = null,
    val lastEventAt: Long? = null,
    val marks: List<Mark> = emptyList(),
) {
    @Serializable data class Mark(val kind: Kind, val at: Long)
    @Serializable enum class Kind(val label: String) {
        APP_START("应用启动"), CONNECTED("读屏服务连接"), FIRST_EVENT("收到首个界面事件"),
        UNBOUND("读屏服务解绑"), DESTROYED("读屏服务销毁"),
    }
    private fun append(kind: Kind, at: Long) = (marks + Mark(kind, at)).takeLast(32)
    fun started(at: Long) = copy(owner = null, lastEventAt = null, marks = append(Kind.APP_START, at))
    fun connected(session: String, at: Long): ServiceHealthTimeline {
        require(session.isNotBlank())
        return copy(owner = session, lastConnectedAt = at, lastEventAt = null, marks = append(Kind.CONNECTED, at))
    }
    fun event(session: String?, at: Long): ServiceHealthTimeline {
        if (session == null || session != owner) return this
        // Event silence is not failure. Throttle persistence, never trigger reconnect from a timer.
        if (lastEventAt != null && at >= lastEventAt && at - lastEventAt < 30_000) return this
        return copy(lastEventAt = at, marks = if(lastEventAt == null) append(Kind.FIRST_EVENT, at) else marks)
    }
    fun stopped(session: String?, at: Long, kind: Kind): ServiceHealthTimeline {
        require(kind == Kind.UNBOUND || kind == Kind.DESTROYED)
        if (session == null || session != owner) return this
        return copy(owner = null, marks = append(kind, at))
    }
}

/** Keep ambiguous Android exit codes ambiguous; SIGKILL alone does not identify an OEM killer. */
object ProcessExitMeaning {
    fun label(reason: Int): String = when(reason) {
        1 -> "应用自行退出"
        2 -> "进程被信号终止，具体原因未提供"
        3 -> "系统报告内存不足"
        4, 5 -> "系统报告应用崩溃"
        6 -> "系统报告应用无响应"
        7 -> "应用初始化失败"
        8 -> "权限发生变化"
        9 -> "系统报告资源使用过高"
        10 -> "用户请求或应用管理操作（部分系统更新也使用此代码）"
        11 -> "系统报告用户停止应用"
        12 -> "依赖进程退出"
        13 -> "系统其他原因，未细分"
        14 -> "系统冻结管理终止进程"
        15 -> "应用或组件状态变化"
        16 -> "应用更新"
        else -> "系统未提供可识别的原因"
    }
}
