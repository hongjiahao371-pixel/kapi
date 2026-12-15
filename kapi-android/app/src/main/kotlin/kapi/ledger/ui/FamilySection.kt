package kapi.ledger.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kapi.core.sync.SyncNamespace
import kapi.ledger.container
import kapi.ledger.sync.SyncEngine
import kotlinx.coroutines.launch

@Composable
internal fun FamilySection(vm:LedgerViewModel) {
    val context=LocalContext.current
    val c=context.container
    val profile by c.familyLinks.state.collectAsState()
    val ui by vm.state.collectAsState()
    val books by c.db.ledgerDao().observeAll().collectAsState(emptyList())
    val selectedLedger by c.bookSelection.selected.collectAsState()
    val scope=rememberCoroutineScope()
    var busy by remember {mutableStateOf(false)}
    var message by remember {mutableStateOf<String?>(null)}
    var url by rememberSaveable {mutableStateOf(profile.rootUrl.ifBlank {c.tokenStore.baseUrl.substringBefore("/family/space/")})}
    var code by rememberSaveable {mutableStateOf("")}
    var acknowledged by rememberSaveable {mutableStateOf(false)}
    val connected=c.familyLinks.active()
    fun perform(work:suspend ()->Unit) {
        if(busy)return
        busy=true;message=null
        scope.launch {try {work()}catch(cancel:kotlinx.coroutines.CancellationException){throw cancel}
            catch(error:Exception){message=error.message ?: "连接没有完成，原有账本已保留"}finally{busy=false}}
    }
    suspend fun synchronize() {
        message=when(val result=vm.syncNow()) {
            is SyncEngine.SyncResult.Success -> "同步完成，个人与家庭账本已分别保存"
            is SyncEngine.SyncResult.Rejected -> "同步完成，有较新的修改已合并，请核对账单"
            is SyncEngine.SyncResult.Failed -> result.failure.detail
            SyncEngine.SyncResult.NotPaired -> "请先连接 NAS"
        }
    }
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        SettingsPanel(spacing=10.dp) {
            Text("一起记家里的账",style=MaterialTheme.typography.titleLarge,color=Ink)
            Text("家庭成员共享这个账本，个人账单只留在自己的空间。", color = InkSoft, style = MaterialTheme.typography.bodyMedium)
            if(profile.memberName.isNotBlank())Text("当前成员 · ${profile.memberName}",color=BrandDeep,style=MaterialTheme.typography.labelLarge)
        }
        if(connected.isNotEmpty()) {
            SettingsPanel(spacing=12.dp) {
                AppPrimaryButton(
                    onClick = { perform { synchronize() } }, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                ) { Text(if (busy) "同步中…" else "立即同步全部账本") }
                connected.forEach { link ->
                    val ledger = SyncNamespace(link.namespaceId).ledgerId
                    val selected = selectedLedger == ledger
                    val available = books.any { it.id == ledger && !it.deleted }
                    Text(link.name, color = Ink, style = MaterialTheme.typography.titleMedium)
                    if (selected) {
                        Text("当前正在使用", color = BrandDeep, style = MaterialTheme.typography.labelLarge)
                    } else {
                        AppSecondaryButton(
                            onClick = { perform { c.bookManager.select(ledger); message = "已切换到家庭账本" } },
                            enabled = !busy && available, modifier = Modifier.fillMaxWidth(),
                        ) { Text("切换至家庭账本") }
                    }
                    AppTextButton(onClick = {
                        val address = c.nasTlsTransport.panelUrl(link.baseUrl) + "#access=" + Uri.encode(link.token)
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)))
                    }, enabled = !busy) { Text("在浏览器查看") }
                }
                AppTextButton(onClick = { perform { c.familyConnector.connectShared(); synchronize() } },
                    enabled = !busy) { Text("检查家庭连接") }
            }
        } else if(ui.isPaired) {
            SettingsPanel(spacing=12.dp) {
                Text("连接家庭账本",style=MaterialTheme.typography.titleMedium,color=Ink)
                Text("本机已连接个人空间。连接家庭账本后，首页可以分别切换两个账本。",color=InkSoft)
                Text("如果 NAS 还没有家庭账本，请先在电脑端的 NAS 连接面板创建。原有个人账单不会被复制进去。",color=InkFaint,style=MaterialTheme.typography.bodySmall)
                AppPrimaryButton(onClick={perform {c.familyConnector.connectShared();synchronize()}},enabled=!busy,modifier=Modifier.fillMaxWidth()) {Text(if(busy)"连接中…" else "连接家庭账本")}
            }
        } else {
            SettingsPanel(spacing=12.dp) {
                Text("使用邀请码加入",style=MaterialTheme.typography.titleMedium,color=Ink)
                Text("请家人在 NAS 连接面板生成家庭邀请码。设备配对码用于本人设备，不要分享给其他人。",color=InkSoft)
                FormField(url,{url=it},label={Text("NAS 地址")},placeholder={Text("192.168.1.10:8787")},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth())
                FormField(code,{code=it.trim().lowercase().filter {ch->ch in 'a'..'f'||ch.isDigit()}.take(24)},label={Text("家庭邀请码")},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth())
                Row {
                    Checkbox(checked=acknowledged,onCheckedChange={acknowledged=it},enabled=!busy)
                    Text("加入后，本机已有个人账单仅上传到我的个人空间；家庭账本单独保存。",Modifier.padding(top=10.dp),color=InkSoft,style=MaterialTheme.typography.bodySmall)
                }
                AppPrimaryButton(onClick={perform {c.familyConnector.join(url,code);code="";synchronize()}},enabled=!busy&&acknowledged&&url.isNotBlank()&&code.length==24,modifier=Modifier.fillMaxWidth()) {Text(if(busy)"加入中…" else "加入家庭")}
            }
        }
        message?.let {Text(it,color=InkSoft,style=MaterialTheme.typography.bodyMedium,modifier=Modifier.padding(horizontal=4.dp))}
        Text("家庭成员只能修改、删除或恢复自己记录的账单。自动识别的家庭账单会先请你确认。",color=InkFaint,style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(horizontal=4.dp))
    }
}
