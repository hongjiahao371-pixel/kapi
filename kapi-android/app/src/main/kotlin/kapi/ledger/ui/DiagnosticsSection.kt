package kapi.ledger.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kapi.ledger.diagnostics.DiagnosticExport
import kapi.ledger.diagnostics.DiagnosticLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun DiagnosticsSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var problem by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var consent by remember { mutableStateOf(false) }
    var until by remember { mutableStateOf(DiagnosticLog.pageRecordingUntil()) }
    var pendingFile by rememberSaveable { mutableStateOf<String?>(null) }
    var dailyMonitoring by remember {mutableStateOf(DiagnosticLog.dailyMonitoringEnabled())}
    LaunchedEffect(Unit) { while (true) { until = DiagnosticLog.pageRecordingUntil(); delay(5000) } }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val name = pendingFile; pendingFile = null
        if (name != null && uri != null) scope.launch {
            busy = true
            message = runCatching { withContext(Dispatchers.IO) {
                context.contentResolver.openOutputStream(uri)?.use { out -> DiagnosticExport.file(context, name).inputStream().use { it.copyTo(out) } }
                    ?: error("文件位置不可写")
            }; "诊断日志已保存" }.getOrElse { "保存失败，请重新选择文件位置" }
            busy = false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingsPanel(spacing=12.dp) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                Text("日常使用监测",style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
                Switch(checked=dailyMonitoring,enabled=!busy,
                    modifier=Modifier.semantics {contentDescription="日常使用监测开关"},
                    onCheckedChange={enabled->scope.launch {
                        busy=true
                        runCatching {withContext(Dispatchers.IO){DiagnosticLog.setDailyMonitoring(context,enabled)}}
                            .onSuccess {dailyMonitoring=DiagnosticLog.dailyMonitoringEnabled();message=if(dailyMonitoring)"日常监测已开启，可以正常使用手机" else "已停止日常监测，已有日志仍可导出"}
                            .onFailure {message="监测设置未能保存，请重试"}
                        busy=false
                    }})
            }
            Text(if(dailyMonitoring)"正在本机记录，重启后继续生效。过几天接回电脑，或直接分享诊断日志，即可分析。" else "遇到偶发漏识别时可开启，正常使用几天后再导出分析。",color=InkSoft)
            Text("保留最近 14 天，最多约 16 MB。只记录识别阶段、耗时、失败原因和服务状态；不保存截图、页面原文、商户或金额，不会自动上传。",style=MaterialTheme.typography.bodySmall,color=InkSoft)
        }
        SettingsPanel(spacing = 12.dp) {
            Text("帮助定位测试问题", style = MaterialTheme.typography.titleMedium)
            Text("保留最近的运行日志，最多约 1 MB，超过 7 天自动清理。日志只留在手机，不会自动上传。", color = InkSoft)
            Text("日志可能包含近期识别的商户、金额和时间；不会导出账本数据库、截图、API Key 或 NAS 令牌。分享前请检查内容。", style = MaterialTheme.typography.bodySmall, color = InkSoft)
            FormField(value = problem, onValueChange = { problem = it.take(3000) }, label = { Text("问题说明（可选）") },
                placeholder = { Text("例如：23:10 打开支付宝账单，没有弹出记账") }, minLines = 2, maxLines = 5, modifier = Modifier.fillMaxWidth())
            AppPrimaryButton(enabled = !busy && pendingFile == null, onClick = { scope.launch {
                busy = true; message = ""
                runCatching { val file = withContext(Dispatchers.IO) { DiagnosticExport.create(context, problem) }
                    context.startActivity(Intent.createChooser(DiagnosticExport.shareIntent(context, file), "分享诊断日志"))
                }.onFailure { message = "无法打开分享，请尝试保存日志文件" }
                busy = false
            } }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "正在准备日志…" else "分享诊断日志") }
            AppSecondaryButton(enabled = !busy && pendingFile == null, onClick = { scope.launch {
                busy = true; message = ""
                runCatching { val file = withContext(Dispatchers.IO) { DiagnosticExport.create(context, problem) }
                    pendingFile = file.name; save.launch(file.name)
                }.onFailure { pendingFile = null; message = "生成日志失败，请重试" }
                busy = false
            } }, modifier = Modifier.fillMaxWidth()) { Text("保存日志文件") }
        }
        SettingsPanel(spacing = 12.dp) {
            Text("识别不到时，记录现场", style = MaterialTheme.typography.titleMedium)
            Text(if (until > 0) "已开启短时记录，15 分钟后自动结束。请复现问题，然后回来导出日志。" else
                "先开启记录，再打开出现问题的支付页面或重新识别截图，最后回来导出日志。", color = InkSoft)
            AppSecondaryButton(enabled = !busy, onClick = {
                if (until > 0) { DiagnosticLog.stopPageRecording(); until = 0; message = "现场记录已停止，可以导出日志" }
                else consent = true
            }, modifier = Modifier.fillMaxWidth()) { Text(if (until > 0) "停止记录识别现场" else "开始记录识别现场") }
            AppSecondaryButton(enabled = !busy, onClick = { scope.launch {
                busy = true
                runCatching { withContext(Dispatchers.IO) { DiagnosticExport.clearLocalLogs(context) } }.onSuccess { message = "应用内日志已清除，已保存或分享的文件请自行删除" }
                    .onFailure { message = "清除失败，请重试" }
                busy = false
            } }, modifier = Modifier.fillMaxWidth()) { Text("清除应用内日志") }
        }
        if (message.isNotBlank()) Text(message, color = InkSoft)
    }
    if (consent) FormDialog(onDismissRequest = { consent = false }, title = { Text("记录识别现场？") },
        text = { Text("接下来 15 分钟会保存识别到的页面文字，可能包含商户、金额、时间和商品说明。不会保存截图，也不会自动上传。你可以随时停止，并在分享前检查日志。") },
        confirmButton = { DialogConfirmButton(onClick = { consent = false; DiagnosticLog.startPageRecording(); until = DiagnosticLog.pageRecordingUntil() }) { Text("开始记录") } },
        dismissButton = { DialogDismissButton(onClick = { consent = false }) { Text("取消") } })
}
