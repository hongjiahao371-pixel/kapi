package kapi.ledger.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kapi.core.io.Money
import kapi.ledger.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun ImportHistoryScreen(transfer: LedgerImportExport, device: String, onClose: () -> Unit) {
    val batches by remember(transfer) {transfer.observeImportBatches()}.collectAsState(initial=emptyList())
    var selectedId by remember {mutableStateOf<String?>(null)}
    BackHandler(enabled=selectedId!=null) {selectedId=null}
    AnimatedContent(targetState=selectedId,label="import-history-page") {id ->
        if(id==null) DetailPage("导入历史",onClose) {
            LazyColumn(verticalArrangement=Arrangement.spacedBy(12.dp)) {
                item {SettingsPanel(spacing=6.dp) {
                    Text("每次导入都有记录",style=MaterialTheme.typography.titleMedium,color=Ink)
                    Text("查看入库收支、跳过原因，并撤销本批新增或恢复的账单。历史记录保存在这台设备，可随完整备份迁移；撤销的账单会按正常流程同步到 NAS。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                }}
                if(batches.isEmpty()) item {SettingsPanel {Text("还没有导入历史",color=InkSoft);Text("升级前的导入无法追溯到具体批次。",color=InkFaint,style=MaterialTheme.typography.bodySmall)}}
                items(batches,key={it.id}) {batch ->
                    val s=transfer.history.summary(batch)
                    SettingsPanel(spacing=6.dp) {
                        SettingsChoiceRow(batch.fileName,"${batch.source} · ${importDate(batch.createdAt)}",false,onClick={selectedId=batch.id},trailing={Text("›",color=InkSoft)})
                        Text("新增 ${s.added} · 恢复 ${s.restored} · 重复 ${s.duplicate} · 疑似重复 ${s.suspected}",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                        Text(if(batch.undoneAt!=null) "已执行撤销" else "查看本次导入",color=if(batch.undoneAt!=null) InkFaint else BrandDeep,style=MaterialTheme.typography.labelMedium)
                    }
                }
            }
        } else ImportBatchDetail(transfer,id,device,{selectedId=null})
    }
}

@Composable
private fun ImportBatchDetail(transfer: LedgerImportExport,id: String,device: String,onBack: () -> Unit) {
    val scope=rememberCoroutineScope()
    var checked by remember(id) {mutableStateOf<ImportUndoPreview?>(null)}
    var confirm by remember {mutableStateOf(false)}
    var busy by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf<String?>(null)}
    suspend fun reload() {
        checked=withContext(Dispatchers.IO) {transfer.history.preview(id,transfer.currentLedgerId())}
    }
    LaunchedEffect(id) {runCatching {reload()}.onFailure {error=it.message}}
    DetailPage("导入批次",onBack) {
        val preview=checked
        if(preview==null) Text(error ?: "正在读取…",color=InkSoft)
        else {
            val batch=preview.batch;val s=transfer.history.summary(batch)
            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                item {SettingsPanel(spacing=8.dp) {
                    Text(batch.fileName,style=MaterialTheme.typography.titleMedium,color=Ink)
                    Text("${batch.source} · ${importDate(batch.createdAt)}",color=InkSoft)
                    Text("识别 ${s.recognized} 笔 · 已选 ${s.selected} 笔",color=InkSoft)
                    s.sourceRows?.let {Text("原文件 $it 条记录 · 手工修正 ${s.correctedRows} 行",color=InkSoft,style=MaterialTheme.typography.bodySmall)}
                    Text("新增 ${s.added} 笔 · 恢复 ${s.restored} 笔",color=BrandDeep)
                    Text("入库支出 ¥${Money.toYuan(s.expenseMinor)} · 收入 ¥${Money.toYuan(s.incomeMinor)}",color=Ink)
                    Text("重复 ${s.duplicate} · 疑似重复 ${s.suspected} · 未选择 ${s.unselected}",color=InkSoft)
                    Text("文件内重复 ${s.fileDuplicate} · 中性交易 ${s.neutral} · 未付款 ${s.unpaid} · 待修正 ${s.issues.size}",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                    Text("金额合计包含本批新增和恢复的收支，账户间划转不计入。",color=InkFaint,style=MaterialTheme.typography.bodySmall)
                }}
                item {SettingsPanel(spacing=8.dp) {
                    Text(if(batch.undoneAt!=null) "撤销结果" else "撤销前核对",style=MaterialTheme.typography.titleMedium,color=Ink)
                    val u=preview.summary
                    Text(if(batch.undoneAt!=null) "已撤销 ${u.removed} 笔" else "可撤销 ${u.removed} 笔",color=BrandDeep)
                    Text("已修改保留 ${u.modified} · 关联退款保留 ${u.linked} · 已删除或不存在 ${u.absent}",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                    Text("只撤销本批账单。后续修改会保留；恢复的历史记录会重新标记为已删除。自动创建的分类保留。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                    if(batch.undoneAt==null && transfer.history.entries(batch).isNotEmpty())
                        AppTextButton(enabled=!busy,onClick={scope.launch {busy=true;error=null;runCatching {reload();confirm=true}.onFailure {error=it.message};busy=false}}) {Text("撤销本次导入",color=ExpenseRed)}
                }}
                if(s.skippedDetails.isNotEmpty()) item {Text("未入库账单与原因",style=MaterialTheme.typography.titleMedium,color=Ink)}
                items(s.skippedDetails,key={it.index}) {row ->SettingsPanel(spacing=6.dp) {
                    Text("文件第 ${row.index+1} 笔 · ${row.merchant ?: "未提供商户"}",color=Ink,style=MaterialTheme.typography.labelLarge)
                    Text("文件：¥${Money.toYuan(row.amountMinor)} · ${importDate(row.occurredAt)}",color=InkSoft)
                    if(row.existingAmountMinor!=null) Text("已有：${row.existingMerchant ?: "未提供商户"} · ¥${Money.toYuan(row.existingAmountMinor)} · ${row.existingOccurredAt?.let(::importDate) ?: "时间未知"}",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                    Text(row.reason,color=BrandDeep,style=MaterialTheme.typography.bodySmall)
                }}
                if(s.issues.isNotEmpty()) item {Text("未能迁移的内容",color=ExpenseRed)}
                items(s.issues) {issue ->SettingsPanel {Text(issue,color=InkSoft,style=MaterialTheme.typography.bodySmall)}}
                error?.let {msg ->item {Text(msg,color=ExpenseRed)}}
            }
        }
    }
    if(confirm && checked!=null) FormDialog(onDismissRequest={if(!busy) confirm=false},
        title={Text("撤销本次导入？",color=Ink)},text={Text("将撤销 ${checked!!.summary.removed} 笔未修改的账单。撤销前会再次核对，后续修改和关联退款仍会保留；同步后 NAS 也会更新。",color=InkSoft)},
        confirmButton={DialogConfirmButton(destructive=true,enabled=!busy,onClick={scope.launch {
            busy=true;error=null
            runCatching {withContext(Dispatchers.IO) {transfer.history.undo(id,transfer.currentLedgerId(),device)};reload();confirm=false}.onFailure {error=it.message;confirm=false}
            busy=false
        }}) {Text(if(busy) "正在撤销…" else "确认撤销")}},
        dismissButton={DialogDismissButton(enabled=!busy,onClick={confirm=false}) {Text("取消")}})
}
private fun importDate(time: Long)=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(time))
