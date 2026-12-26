package kapi.ledger.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kapi.ledger.auto.AutoPermissionState
import kapi.ledger.auto.ProcessExitMeaning
import kapi.ledger.auto.ServiceRuntimeInspection
import kapi.ledger.container
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun AutoServiceHealthSection(permission: AutoPermissionState, captureEnabled: Boolean) {
    val context = LocalContext.current
    val history by context.container.autoServiceHealth.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<ServiceRuntimeInspection?>(null) }
    var checking by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun time(at: Long): String = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
        .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(at))
    ExpandableHelp("运行检查") {
        Text(if (!captureEnabled) "自动记账已在应用内暂停；系统授权状态与这个开关分别控制。"
            else "当前读屏：${permission.label}", style = MaterialTheme.typography.bodyMedium, color = Ink)
        Text(if (permission.accessibilityLive && history.owner != null && history.lastEventAt != null)
            "最近收到界面事件：${time(history.lastEventAt!!)}。收到事件不代表该页面一定有可识别账单。"
            else if (permission.accessibilityLive)
                "本次连接尚未观察到界面事件。静止页面可能没有事件，这不代表服务掉线。"
            else "历史连接记录不代表当前服务已恢复。",
            style = MaterialTheme.typography.bodySmall, color = InkSoft)
        AppTextButton(enabled = !checking, onClick = {
            (context.applicationContext as kapi.ledger.KapiApp).readerRecovery.inspect()
            checking = true; failed = false
            scope.launch {
                try { report = withContext(Dispatchers.IO) { ServiceRuntimeInspection.read(context) } }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: RuntimeException) { failed = true }
                finally { checking = false }
            }
        }) { Text(if (checking) "检查中…" else if (report == null) "开始检查" else "重新检查") }
        if (failed) Text("本次系统检查未完成，可导出诊断日志继续核对。", color = ExpenseRed,
            style = MaterialTheme.typography.bodySmall)
        report?.let { result ->
            Text("检查时间：${time(result.checkedAt)}", color = InkSoft, style = MaterialTheme.typography.bodySmall)
            Text("后台运行：" + when(result.backgroundRestricted) {
                true -> "系统报告受限，可到应用信息中检查电池和后台设置"
                false -> "系统未报告限制；厂商其他限制仍可能影响服务"
                null -> "系统未提供状态"
            }, style = MaterialTheme.typography.bodySmall, color = InkSoft)
            Text("电池优化：" + when(result.batteryOptimized) {
                true -> "系统默认优化（不等于服务已停止）"
                false -> "已允许忽略电池优化"
                null -> "系统未提供状态"
            }, style = MaterialTheme.typography.bodySmall, color = InkSoft)
            Text("省电模式：" + when(result.powerSave) { true -> "已开启"; false -> "未开启"; null -> "系统未提供状态" },
                style = MaterialTheme.typography.bodySmall, color = InkSoft)
            val lastExit = result.exits.firstOrNull()
            Text(when {
                lastExit != null -> "最近一次应用退出：${time(lastExit.at)}，${ProcessExitMeaning.label(lastExit.reason)}。" +
                    "这条历史记录可能早于此次问题，不能直接当作本次断连原因。"
                result.queryErrors.any { it.startsWith("own_process_exits:") } -> "应用退出记录读取失败，不能据此判断原因。"
                !result.exitsSupported -> "当前系统不支持查询应用退出原因。"
                else -> "系统没有提供最近的应用退出记录，原因暂未知。"
            }, style = MaterialTheme.typography.bodySmall, color = InkSoft)
            if (result.queryErrors.isNotEmpty()) Text("部分系统状态未能读取，导出日志会保留具体缺项。",
                color = InkSoft, style = MaterialTheme.typography.bodySmall)
            AppTextButton(onClick = { kapi.ledger.auto.AutoPermissions.openAppInfoSettings(context) }) {
                Text("打开归账应用设置")
            }
        }
        if (history.marks.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text("最近连接记录", style = MaterialTheme.typography.labelMedium, color = Ink)
            Column { history.marks.takeLast(4).reversed().forEach {
                Text("${time(it.at)} · ${it.kind.label}", style = MaterialTheme.typography.bodySmall, color = InkSoft)
            } }
        }
        Text("检查结果会随手机设置变化；这里只读取状态，不会自动更改系统授权。诊断日志仅包含归账自身的退出和连接记录。",
            style = MaterialTheme.typography.bodySmall, color = InkSoft)
    }
}
