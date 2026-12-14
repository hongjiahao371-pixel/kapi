package kapi.ledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import kapi.ledger.AppContainer
import kapi.ledger.data.*
import kapi.core.io.SmartBillParser
import kapi.core.io.Money
import java.time.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal val ACCOUNT_KINDS=linkedMapOf("CASH" to "现金","DEBIT" to "储蓄卡","CREDIT" to "信用账户","NETWORK" to "网络账户","INVESTMENT" to "投资账户","STORED" to "储值卡","VIRTUAL" to "虚拟账户","LOAN" to "借贷账户")
internal fun accountArt(kind:String)=when(kind) {
    "DEBIT" -> Icons.Filled.AccountBalance; "CREDIT" -> Icons.Filled.CreditCard; "NETWORK" -> Icons.Filled.Cloud
    "INVESTMENT" -> Icons.Filled.TrendingUp; "STORED" -> Icons.Filled.ConfirmationNumber; "VIRTUAL" -> Icons.Filled.Stars
    "LOAN" -> Icons.Filled.Handshake;else -> Icons.Filled.AccountBalanceWallet
}
@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun AccountEditorScreen(container:AppContainer, original:AccountEntity?, initialKind:String="CASH", onClose:()->Unit) {
    val selected by container.bookSelection.selected.collectAsState()
    val ownerLedger=original?.ledgerId ?: managementLedger(selected)
    val scope=rememberCoroutineScope();val books by container.db.ledgerDao().observeAll().collectAsState(initial=emptyList())
    var name by remember { mutableStateOf(original?.name.orEmpty()) };var kind by remember { mutableStateOf(original?.kind ?: initialKind) }
    var currency by remember { mutableStateOf(original?.currency ?: "CNY") }
    var amount by remember { mutableStateOf(if(original?.balanceAsOf!=null) Money.toYuan(original.balanceMinor) else "") }
    var at by remember { mutableStateOf(Instant.ofEpochMilli(original?.balanceAsOf ?: System.currentTimeMillis()).atZone(ZoneId.systemDefault()).toLocalDateTime().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))) }
    var included by remember { mutableStateOf(original?.includeNetAssets ?: true) };var hidden by remember { mutableStateOf(original?.hidden ?: false) }
    var icon by remember { mutableStateOf(original?.icon ?: kind) }
    var bookScope by remember { mutableStateOf(runCatching { Json.parseToJsonElement(original?.ledgerScopeJson ?: "[]").jsonArray.map { it.jsonPrimitive.content }.toSet() }.getOrDefault(emptySet())) }
    var busy by remember { mutableStateOf(false) };var error by remember { mutableStateOf<String?>(null) }
    FullPageDialog(onDismiss={ if(!busy) onClose() }) {
        KapiFinanceDetail(if(original==null) "新增账户" else "编辑账户", { if(!busy) onClose() }, close = true) {
            Column(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    item { FinancePanel(spacing = 12.dp) {
                        FormField(name,{ name=it },label={ Text("账户名称") },singleLine=true,modifier=Modifier.fillMaxWidth())
                        Text("账户类型",style=MaterialTheme.typography.titleSmall)
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) { ACCOUNT_KINDS.forEach { (key,label) ->
                            ChoiceChip(kind==key,{kind=key;icon=key;if(key=="VIRTUAL") {included=false;currency="POINT"} else if(currency=="POINT") currency="CNY"},{ Text(label) })
                        } }
                        Text(when(kind) {"CREDIT"->"欠款填负数，溢缴款填正数。";"LOAN"->"正数表示借出，负数表示借入。";"INVESTMENT"->"账户总额会自动汇总现金和持仓市值。这里只填写剩余现金，无现金请填 0；不要填写基金总市值。";"VIRTUAL"->"积分等虚拟资产不计入人民币净资产。";else->"余额可留空，之后在资产页面校准。"},color=InkSoft,style=MaterialTheme.typography.bodySmall)
                    } }
                    item { FinancePanel(spacing = 12.dp) {
                        Text("账户图标",style=MaterialTheme.typography.titleSmall)
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) { ACCOUNT_KINDS.forEach { (key,label) ->
                            ChoiceChip(selected=icon==key,onClick={icon=key},label={ Icon(accountArt(key),label,Modifier.size(22.dp)) })
                        } }
                        Text("币种",style=MaterialTheme.typography.titleSmall)
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) { listOf("CNY" to "人民币","USD" to "美元","HKD" to "港币","POINT" to "积分").forEach { (code,label) ->
                            ChoiceChip(currency==code,{currency=code;if(code!="CNY")included=false},{ Text(label) })
                        } }
                        Text("自动记账和账单导入使用人民币账户；其他币种单独展示，暂不折算净资产。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                        FormField(amount,{ amount=it },label={ Text(if(currency=="POINT") "当前积分" else if(kind=="INVESTMENT") "剩余现金（可留空）" else "余额（可负数）") },singleLine=true,modifier=Modifier.fillMaxWidth())
                        FormField(at,{ at=it },label={ Text("校准时点 · 年-月-日 时:分:秒") },singleLine=true,modifier=Modifier.fillMaxWidth())
                    } }
                    item { FinancePanel(spacing = 12.dp) {
                        Row { Checkbox(included,{included=it},enabled=currency=="CNY" && kind!="VIRTUAL");Text("计入人民币净资产",Modifier.padding(top=10.dp)) }
                        Row { Checkbox(hidden,{hidden=it});Text("隐藏账户（保留历史和自动记账）",Modifier.padding(top=10.dp)) }
                        Text("适用账本",style=MaterialTheme.typography.titleSmall)
                        ChoiceChip(bookScope.isEmpty(),{bookScope=emptySet()},{Text("全部账本")})
                        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) { books.filter { !it.deleted && sameBookSpace(it.id,ownerLedger) }.forEach { book ->
                            ChoiceChip(book.id in bookScope,{bookScope=if(book.id in bookScope) bookScope-book.id else bookScope+book.id},{Text(book.name)})
                        } }
                    } }
                }
                error?.let { Text(it,color=ExpenseRed,modifier=Modifier.padding(8.dp)) }
                KapiVisualAction(tone=KapiActionTone.Primary,enabled=!busy && name.isNotBlank(),modifier=Modifier.fillMaxWidth().padding(vertical=10.dp),onClick={
                    if (busy) return@KapiVisualAction
                    busy=true;error=null
                    scope.launch {
                    runCatching { withContext(Dispatchers.IO) {
                        val n=name.trim();require(n.isNotBlank() && n.length<=40) { "名称请填写 1 至 40 个字" }
                        require(original?.id !in listOf("A1","A2","A3","A4") || (currency=="CNY" && (bookScope.isEmpty() || "L1" in bookScope))) { "自动记账基础账户需使用人民币，并适用于日常账本" }
                        require(container.db.accountDao().allForPush().none { !it.deleted && sameBookSpace(it.ledgerId,ownerLedger) && it.id!=original?.id && it.name==n }) { "已有同名账户" }
                        val balance=if(amount.isBlank()) 0L else SmartBillParser.parseMoney(amount) ?: error("余额无效，请最多保留两位小数")
                        val timestamp=if(amount.isBlank()) null else SmartBillParser.parseTime(at,ZoneId.systemDefault()) ?: error("请填写有效校准时间")
                        val target=(original ?: AccountEntity(java.util.UUID.randomUUID().toString(),ownerLedger,n,kind,sortOrder=200))
                            .copy(name=n,kind=kind,balanceMinor=balance,balanceAsOf=timestamp,currency=currency,icon=icon,
                                includeNetAssets=included && currency=="CNY" && kind!="VIRTUAL",hidden=hidden,ledgerScopeJson=JsonArray(bookScope.sorted().map(::JsonPrimitive)).toString())
                        container.editor.saveAccount(target,container.familyLinks.deviceFor(ownerLedger) ?: container.tokenStore.deviceId.ifBlank { "local-device" })
                    } }.onSuccess { onClose() }.onFailure { error=it.message }
                    busy=false
                }}) { Text(if(busy) "保存中…" else "保存账户") }
            }
        }
    }
}
