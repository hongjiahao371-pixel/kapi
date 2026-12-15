package kapi.ledger.update

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale
import kapi.ledger.BuildConfig
import kapi.ledger.container
import kapi.ledger.privacy.PrivacyAccess

@Composable
internal fun UpdateUi(manager: AppUpdates, onHome: Boolean, modifier: Modifier) {
    val state by manager.state.collectAsStateWithLifecycle()
    if (!state.show) {
        if (state.notice && onHome) {
            Snackbar(modifier.padding(horizontal = 20.dp), action = {
                TextButton(onClick = manager::open) { Text("查看", color = MaterialTheme.colorScheme.inversePrimary) }
            }, dismissAction = {
                TextButton(onClick = manager::dismissNotice) { Text("稍后", color = MaterialTheme.colorScheme.inversePrimary) }
            }) { Text(state.summary) }
            LaunchedEffect(state.release) { kotlinx.coroutines.delay(10000); manager.dismissNotice() }
        }
        return
    }
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun handoff() {
        manager.install { file ->
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                try {
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".diagnostics", file)
                    context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                } catch (_: Exception) { manager.error("未能打开系统安装器，请检查系统安装限制。") }
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.packageManager.canRequestPackageInstalls()) handoff()
        else manager.error("尚未允许安装，安装包已保留，可稍后重试。")
    }
    val release = state.release
    AlertDialog(
        onDismissRequest = manager::close,
        title = { Text("应用更新") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("当前版本 " + BuildConfig.VERSION_NAME + if (context.packageName == "kapi.ledger.debug") " · 旧内测版" else "")
                if (context.packageName == "kapi.ledger.debug") {
                    kapi.ledger.migration.MigrationEntry()
                }
                if (context.packageName == "kapi.ledger") {
                    val rights = context.container.proStore
                    val status by rights.status.collectAsStateWithLifecycle()
                    val invited = status.enabled && rights.betaEligible
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("优先体验内测版", Modifier.weight(1f))
                        Switch(checked = invited && state.preview, onCheckedChange = manager::setPreview,
                            enabled = invited && !state.busy)
                    }
                    Text(if (invited) "始终接收更高版本的正式版。关闭内测后等待下一次正式更新，永久 Pro 保留。"
                         else "默认接收正式版。受邀用户可在 Pro 页面使用绑定本机的内测激活码。",
                         style = MaterialTheme.typography.bodySmall)
                }
                Text(state.summary, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                if (state.source.isNotBlank()) Text(state.source, style = MaterialTheme.typography.bodySmall)
                if (release != null) {
                    Text("归账 " + release.version + String.format(Locale.ROOT, "  ·  %.1f MB", release.size / 1048576.0))
                    if (state.phase == Phase.READY) Text("安装包校验通过。首次安装可能需要允许归账安装应用，请按系统提示覆盖更新，无需卸载。")
                }
                if (state.phase == Phase.DOWNLOADING) {
                    LinearProgressIndicator(progress = { state.progress / 100f }, modifier = Modifier.fillMaxWidth())
                } else if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("自动检查更新", Modifier.weight(1f))
                    Switch(checked = state.auto, onCheckedChange = manager::setAuto, enabled = PrivacyAccess.allowed)
                }
                Text("开启后，打开归账时每天最多自动检查一次。核对已配对的 NAS 和 GitHub，优先从 NAS 下载同版本，不上传账单。下载和安装均由你确认。",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            when (state.phase) {
                Phase.AVAILABLE -> Button(onClick = manager::download) { Text("下载更新") }
                Phase.READY -> Button(onClick = {
                    try {
                        if (context.packageManager.canRequestPackageInstalls()) handoff()
                        else permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName)))
                    } catch (_: Exception) { manager.error("请在系统设置中允许归账安装应用，再重试。") }
                }) { Text("安装更新") }
                Phase.DOWNLOADING, Phase.CHECKING -> TextButton(onClick = manager::cancel) { Text("取消") }
                Phase.VERIFYING -> Unit
                else -> TextButton(onClick = { manager.checkNow() }, enabled = PrivacyAccess.allowed) { Text("重新检查") }
            }
        },
        dismissButton = { TextButton(onClick = manager::close) { Text(if (state.busy) "收起" else "关闭") } }
    )
}
