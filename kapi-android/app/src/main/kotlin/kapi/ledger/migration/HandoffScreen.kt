package kapi.ledger.migration

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kapi.ledger.KapiApp


@Composable
internal fun MigrationEntry() {
    val context = LocalContext.current
    val app = context.applicationContext as KapiApp
    var confirm by remember { mutableStateOf(false) }
    val hint by app.handoff.message.collectAsState()
    val busy by app.handoff.busy.collectAsState()
    if (hint.isNotEmpty()) Text(hint, color=MaterialTheme.colorScheme.error)
    TextButton(enabled=!busy,onClick = { confirm = true }) { Text("迁移到正式版") }
    if (confirm) {
        val ready = context.verifiedPeer(NEW)
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(if (ready) "暂停旧版并迁移？" else "先安装归账正式版") },
            text = { Text(if (ready) "只迁入尚未启用的正式版。个人与家庭账本、待确认、同步连接、模型配置及权益在本机传输。迁移前暂停旧版识别和同步，成功后旧版保留原数据并停止记账。请先导出备份。"
                else "请保留当前应用，另装官方同签名 0.1.209 或更高正式版。首次打开时请勿选择全新使用。安装后回到这里继续。") },
            confirmButton = { Button(onClick = {
                confirm = false
                if (ready) app.handoff.prepare()
            }) { Text(if (ready) "暂停并准备" else "知道了") } },
            dismissButton = { if (ready) TextButton(onClick = {confirm = false}) { Text("取消") } }
        )
    }
}

@Composable
internal fun HandoffScreen(app:KapiApp, phase:String) {
    val context = LocalContext.current
    val h = app.handoff
    val busy by h.busy.collectAsState()
    val error by h.message.collectAsState()
    var skip by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Spacer(Modifier.height(36.dp))
            Text(when(phase) {
                "ready" -> "旧版已暂停"
                "sent" -> "请使用归账正式版"
                "done" -> "迁移核对通过"
                "offer" -> "发现归账内测版"
                "failed" -> "暂时无法迁移"
                else -> "迁移归账"
            },style = MaterialTheme.typography.headlineMedium)
            Text(when(phase) {
                "offer" -> "从旧版迁入全部账本、草稿、同步连接、购买记录及设置。数据只在本机传输。请先在旧版的检查更新中选择迁移。"
                "ready" -> "十分钟内打开正式版并选择迁入。授权超时可取消后重新准备。"
                "sent" -> "已将记账权交给正式版。旧版保留原数据，自动记账及同步已停用。请在正式版继续核对，核对完成前请勿卸载任何一方。"
                "done" -> h.report + "\n" + app.container.proStore.status.value.source +
                    " · 家庭连接 " + app.container.familyLinks.state.value.shared.size +
                    " 个\n请在正式版核对账本并按需重新授权通知、悬浮窗和无障碍。"
                "failed" -> "请检查旧版权益是否正常。绑定旧安装码的普通激活码需联系开发者换发。"
                else -> "请保留两个应用。中断后重新打开正式版继续，不会合并或重复导入。"
            })
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error)

            if (failed) Text("请手动打开正式版。")
            if (phase in setOf("ready","sent")) Button(enabled=!busy,onClick={
                failed = runCatching {
                    require(app.verifiedPeer(NEW))
                    context.startActivity(requireNotNull(context.packageManager.getLaunchIntentForPackage(NEW)))
                }.isFailure
            }) {Text("打开正式版")}
            if (phase in setOf("ready","failed")) TextButton(enabled=!busy,onClick=h::resumeOriginal) {Text("取消迁移，恢复旧版")}
            if (phase in setOf("offer","staged","installing")) Button(enabled=!busy,onClick=h::receive) {
                Text(if(phase=="offer") "迁入并核对" else "继续核对")
            }
            if (phase=="offer") TextButton(enabled=!busy,onClick={skip=true}) {Text("全新使用")}
            if (phase=="done") Button(enabled=!busy,onClick=h::finish) {Text("进入正式版")}
            if (skip) AlertDialog(onDismissRequest={skip=false},title={Text("放弃本次迁入？")},
                text={Text("启用新账本后将禁止自动迁入，旧账本和旧版权益不会自动带过来。请勿同时开启两个应用的自动记账。")},
                confirmButton={TextButton(onClick=h::finish){Text("确认全新使用")}},
                dismissButton={TextButton(onClick={skip=false}){Text("返回")}})
        }
    }
}
