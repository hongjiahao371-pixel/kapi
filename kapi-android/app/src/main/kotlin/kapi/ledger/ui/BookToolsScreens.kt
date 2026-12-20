package kapi.ledger.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kapi.core.io.SmartBillParser
import kapi.core.finance.Finance
import kapi.core.llm.Money
import kapi.ledger.AppContainer
import kapi.ledger.data.*
import kapi.ledger.sync.ConfigSync
import kapi.ledger.sync.toSyncedRow
import kapi.ledger.sync.familyAuthor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

@Composable
private fun ToolPage(title: String, onDone: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    DetailPage(title, onDone, content = content)
}
@Composable
private fun ToolCard(content: @Composable ColumnScope.() -> Unit) {
    SettingsPanel(spacing = 10.dp, content = content)
}

@Composable
fun FullBackupScreen(container: AppContainer, onDone: () -> Unit) {
    val context=LocalContext.current; val scope=rememberCoroutineScope()
    var pending by rememberSaveable { mutableStateOf<String?>(null) }; var restoring by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<BookBackupFile?>(null) }; var message by remember { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }
    var migrationHelp by rememberSaveable { mutableStateOf(false) }
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val token=pending; pending=null
        if (token!=null && uri==null) scope.launch { PendingDocumentExport.discard(context,token) }
        if (uri!=null && token!=null) scope.launch {
            busy=true
            message=withContext(Dispatchers.IO) { runCatching {
                PendingDocumentExport.write(context,token,uri)
                "完整备份已保存"
            }.getOrElse { "保存失败：${it.message}" } }; busy=false
        }
    }
    val open=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) scope.launch {
            busy=true
            runCatching {
                val text=withContext(Dispatchers.IO) { requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                    val out=java.io.ByteArrayOutputStream(); val buf=ByteArray(8192); var count=0; while(true) { val n=input.read(buf);if(n<0) break;count+=n;require(count<=32*1024*1024) { "备份文件超过 32MB" };out.write(buf,0,n) };out.toString("UTF-8")
                } }
                preview=container.fullBackup.preview(text); restoring=text
            }.onFailure { message="无法恢复：${it.message}" }; busy=false
        }
    }
    ToolPage("完整备份与恢复",onDone) {
        LazyColumn(verticalArrangement=Arrangement.spacedBy(14.dp)) {
            item { ToolCard {
                Text("整个账本，随时带走",style=MaterialTheme.typography.titleMedium)
                Text("包含已入账账单、分类、账户余额校准、预算、分类规则、标签、周期提醒及投资记录。文件附带完整性校验，损坏时会拒绝恢复。")
                Text("待确认草稿请先处理。备份不含 NAS／家庭登录凭据、大模型密钥和 Pro 权益；换机后需重新连接服务及恢复权益。",style=MaterialTheme.typography.bodySmall)
                AppPrimaryButton(shape=MaterialTheme.shapes.medium,enabled=!busy && pending==null,onClick={ scope.launch {
                    busy=true
                    runCatching { pending=PendingDocumentExport.stage(context,container.fullBackup.export()); export.launch("guizhang-full-${LocalDate.now()}.json") }.onFailure { message="备份失败：${it.message}" }; busy=false
                } },modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) { Text("导出完整备份") }
                AppSecondaryButton(shape=MaterialTheme.shapes.medium,enabled=!busy,onClick={open.launch(arrayOf("application/json","text/plain","*/*"))},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) { Text("恢复完整备份") }
            } }
            item { ToolCard {
                Text("从内测版迁移",style=MaterialTheme.typography.titleMedium)
                Text("保留旧版，先备份，再核对。家庭账本从原 NAS 拉取，文件不会覆盖家人的记录。",style=MaterialTheme.typography.bodySmall)
                AppSecondaryButton(onClick={migrationHelp=!migrationHelp},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) {
                    Text(if(migrationHelp) "收起迁移步骤" else "查看迁移步骤")
                }
                if(migrationHelp) {
                    Text("1. 有 NAS 时先在旧版完成同步，再导出完整备份；没有 NAS 可直接导出。处理完待确认草稿，先不要卸载旧版。")
                    Text("2. 新版恢复个人数据后，核对账单、账户余额和投资记录。重复恢复按原 ID 合并，不会因文件导入次数增加账单。")
                    Text("3. 连接原 NAS 的个人空间和原家庭身份，再拉取家庭账本；不要用别人的邀请码重新创建成员。")
                    Text("4. 重新配置 NAS 和 AI 服务。原 Pro 激活码可继续恢复；内测赠送用户可联系支持领取迁移码，无需重新购买。")
                    Text("5. 核对完成后，先关闭旧版自动记账与 NAS 同步，再启用新版；旧版账本可暂时保留作备份。")
                    Text("普通备份文件不具备家庭成员授权，也不会自动开启 Pro。",style=MaterialTheme.typography.bodySmall)
                }
            } }
            item { Text(if(busy) "处理中…" else message) }
            item { Text("个人数据按原 ID 合并，其余本机数据保留；已连接 NAS 时个人变更会进入待同步。家庭记录仍保留在备份文件中，请连接原 NAS 恢复，本操作不覆盖或重发共享记录。",style=MaterialTheme.typography.bodySmall) }
        }
    }
    preview?.let { file -> FormDialog(onDismissRequest={preview=null;restoring=null},title={Text("确认恢复备份")},
        text={Text("备份含 ${file.data.transactions.count { !it.deleted }} 笔有效账单。家庭记录共 ${container.fullBackup.familyTransactionCount(file)} 笔（含已删除），需从原 NAS 同步。\n仅恢复个人数据：同 ID 内容将更新，其余本机数据保留。现有家庭账本不改动；Pro 和连接凭据不随文件恢复。")},
        confirmButton={DialogConfirmButton(enabled=!busy,onClick={val text=restoring ?: return@DialogConfirmButton; preview=null;restoring=null;scope.launch {
            busy=true;message=runCatching {
                val n=container.fullBackup.restore(text,container.syncCoordinator.deviceId)
                val family=container.fullBackup.familyTransactionCount(file)
                "已恢复 $n 条个人账单，按原 ID 合并。" + if(family>0) " $family 条家庭记录请从原 NAS 同步，现有家庭账本未改动。" else ""
            }.getOrElse { "恢复失败：${it.message}" };busy=false
        }}){Text("恢复")}},dismissButton={DialogDismissButton(onClick={preview=null;restoring=null}){Text("取消")}}) }
}

@Composable
fun AssetsScreen(container: AppContainer,onDone: () -> Unit) {
    val accounts by observeManagedAccounts(container)
    val txns by remember { container.db.txnDao().observeAllActive() }.collectAsState(initial=emptyList())
    val scope=rememberCoroutineScope(); var editing by remember { mutableStateOf<AccountEntity?>(null) }
    var amount by rememberSaveable { mutableStateOf("") }; var date by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }; var error by remember { mutableStateOf("") }
    var savingBalance by remember { mutableStateOf(false) }
    val investmentDocs by container.db.syncDocumentDao().observe("investment_trade").collectAsState(initial=emptyList())
    val dividendDocs by container.db.syncDocumentDao().observe("investment_dividend").collectAsState(initial=emptyList())
    val quoteDocs by container.db.syncDocumentDao().observe("investment_quote").collectAsState(initial=emptyList())
    val valuation=remember(accounts,txns,investmentDocs,quoteDocs,dividendDocs,kapi.core.investment.Dividends.today()) { runCatching {
        val json=kotlinx.serialization.json.Json {ignoreUnknownKeys=true}
        val trades=investmentDocs.filter { !it.deleted }.map {json.decodeFromString(kapi.core.investment.InvestmentTrade.serializer(),it.payload)}
        val quotes=quoteDocs.filter { !it.deleted }.map {json.decodeFromString(kapi.core.investment.Quote.serializer(),it.payload)}.associateBy {it.symbol}
        val dividends=dividendDocs.filter {!it.deleted}.map {json.decodeFromString(kapi.core.investment.InvestmentDividend.serializer(),it.payload)}
        val values=mutableMapOf<String,Long>();val summaries=mutableMapOf<String,InvestmentAccountDisplay>()
        for(a in accounts.filter {!it.deleted}) {
            val cash=a.balanceAsOf?.let {at->Finance.balance(a.id,a.balanceMinor,at,txns.map {t->t.financeEntry()})}
            if(a.kind=="INVESTMENT") {
                val value=kapi.core.investment.investmentAccountValue(cash,a.balanceAsOf,trades.filter {it.accountId==a.id},quotes,dividends.filter {it.accountId==a.id})
                summaries[a.id]=value.display();value.totalMinor?.let {values[a.id]=it}
            } else cash?.let {values[a.id]=it}
        }
        values.toMap() to summaries.toMap()
    } }
    val (balances,summaries)=valuation.getOrDefault(emptyMap<String,Long>() to emptyMap<String,InvestmentAccountDisplay>())
    val liveAccounts = accounts.filterNot { it.deleted }
    // Same eligible balances as before. Missing is not an amount, and zero is a known amount.
    val eligible = liveAccounts.filter { it.includeNetAssets && it.currency == "CNY" && it.kind != "VIRTUAL" }
    val eligibleIds = eligible.mapTo(mutableSetOf()) { it.id }
    val netBalances = balances.filterKeys { it in eligibleIds }
    val unresolved = eligible.filter { it.id !in netBalances }
    val excluded = liveAccounts.filter { it.id !in eligibleIds }
    val firstCalibration = unresolved.firstOrNull { it.balanceAsOf == null }
    val visual = kapiVisual()

    fun openCalibration(account: AccountEntity) {
        editing = account
        amount = if (account.balanceAsOf == null) "" else Money.toYuanDisplay(account.balanceMinor)
        date = if (account.kind == "INVESTMENT") {
            java.time.Instant.now().atZone(kapi.core.investment.Dividends.zone)
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        } else account.balanceAsOf?.let {
            java.time.Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        } ?: LocalDate.now().toString()
        error = ""
    }

    KapiFinanceDetail("资产与余额", onDone, subtitle = "查看已知的人民币净资产") {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FinancePanel(prominent = true, spacing = 12.dp) {
                    if (netBalances.isEmpty()) {
                        KapiSectionHeading(when {
                            valuation.isFailure -> "暂时无法汇总"
                            eligible.isEmpty() -> "暂无计入净资产的账户"
                            else -> "暂无可汇总余额"
                        })
                        Text("—", style = MoneyLarge, color = visual.ink)
                        Text(when {
                            valuation.isFailure -> "请先核对账户余额或持仓信息，不能把暂不可用的余额当成 0。"
                            liveAccounts.isEmpty() -> "可以在账户管理中新增账户。"
                            eligible.isEmpty() -> "未纳入汇总的余额、外币和积分仍在下方单独显示。"
                            firstCalibration != null -> "先设置「${firstCalibration.name}」的余额。未确认的余额不按 0 元计算。"
                            else -> "账户余额或投资报价仍待确认，确认后再纳入汇总。"
                        }, color = visual.secondary, style = MaterialTheme.typography.bodyMedium)
                        if (firstCalibration != null && valuation.isSuccess) {
                            KapiVisualAction(onClick = { openCalibration(firstCalibration) },
                                tone = KapiActionTone.Primary) {
                                Text(if (firstCalibration.kind == "INVESTMENT") "确认首个账户的剩余现金" else "设置首个期初余额")
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(if (unresolved.isEmpty()) "净资产" else "已知净资产",
                                style = MaterialTheme.typography.labelMedium, color = visual.secondary)
                            Text("¥ ${Money.toYuanDisplay(netBalances.values.sum())}", style = MoneyLarge, color = visual.ink)
                        }
                        FinanceMetricPair(
                            first = { FinanceMetric("资产", "¥ ${Money.toYuanDisplay(netBalances.values.filter { it > 0 }.sum())}", IncomeGreen) },
                            second = { FinanceMetric("负债", "¥ ${Money.toYuanDisplay(-netBalances.values.filter { it < 0 }.sum())}", ExpenseRed) },
                        )
                        Text(if (unresolved.isEmpty()) "已计入 ${netBalances.size} 个人民币账户 · 外币和积分单独显示"
                            else "已计入 ${netBalances.size}/${eligible.size} 个人民币账户；还有 ${unresolved.size} 个待确认。",
                            color = visual.secondary, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (valuation.isFailure) item {
                Text("资产计算需核对：${valuation.exceptionOrNull()?.message}", color = ExpenseRed,
                    modifier = Modifier.padding(horizontal = 4.dp))
            }
            if (netBalances.isNotEmpty()) {
                item { KapiSectionHeading("已计入净资产", "账面余额根据期初余额和之后的流水计算", Modifier.padding(start = 4.dp, top = 6.dp)) }
                items(eligible.filter { it.id in netBalances }, key = { it.id }) { account ->
                    AssetBalanceRow(account, netBalances[account.id], summaries[account.id], { openCalibration(account) })
                }
            }
            if (unresolved.isNotEmpty()) {
                item { KapiSectionHeading("待确认余额", "这些账户暂不计入上方汇总", Modifier.padding(start = 4.dp, top = 6.dp)) }
                items(unresolved, key = { it.id }) { account ->
                    AssetBalanceRow(account, null, summaries[account.id], { openCalibration(account) })
                }
            }
            if (excluded.isNotEmpty()) {
                item { KapiSectionHeading("不计入人民币净资产", "外币、积分或手动排除的账户", Modifier.padding(start = 4.dp, top = 6.dp)) }
                items(excluded, key = { it.id }) { account ->
                    AssetBalanceRow(account, balances[account.id], summaries[account.id], { openCalibration(account) })
                }
            }
        }
    }
    editing?.let { account -> FormDialog(onDismissRequest={editing=null},containerColor=visual.surface,title={KapiSectionHeading("${account.name} · ${if(account.kind=="INVESTMENT") "剩余现金" else "期初余额"}")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        FormField(amount,{amount=it},shape=MaterialTheme.shapes.medium,label={Text(if(account.kind=="INVESTMENT") "剩余现金（没有请填 0）" else "金额（欠款填写负数）")},singleLine=true,modifier=Modifier.semantics {contentDescription="账户校准金额"})
        FormField(date,{date=it},shape=MaterialTheme.shapes.medium,label={Text(if(account.kind=="INVESTMENT") "校准时间 · 北京时间 YYYY-MM-DD HH:mm:ss" else "日期 YYYY-MM-DD")},singleLine=true,modifier=Modifier.semantics {contentDescription="账户校准时间"})
        Text(if(account.kind=="INVESTMENT") "填写这个时点实际剩余现金，不含持仓市值和未到账分红；之后的买卖按时间推算。新分红流程不往现金里重复加款。" else "请填写该日期零点的余额；当天及之后账单会参与计算。",style=MaterialTheme.typography.bodySmall)
        if(error.isNotEmpty()) Text(error,color=MaterialTheme.colorScheme.error)
    }},confirmButton={KapiVisualAction(tone=KapiActionTone.Primary,enabled=!savingBalance,onClick={savingBalance=true;scope.launch {
        runCatching {
            val negative=amount.trim().startsWith("-"); val parsed=requireNotNull(Money.parse(amount.trim().removePrefix("-"))) { "金额格式不正确" }
            val at=if(account.kind=="INVESTMENT") SmartBillParser.parseTime(date.trim(),kapi.core.investment.Dividends.zone) ?: error("请填写有效校准时间") else LocalDate.parse(date.trim()).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            require(at<=System.currentTimeMillis()) { "日期不能在未来" }
            container.editor.saveAccount(account.copy(balanceMinor=if(negative) -parsed.minor else parsed.minor,balanceAsOf=at),container.syncCoordinator.deviceId)
        }.onSuccess { editing=null }.onFailure { error=it.message ?: "无法保存" };savingBalance=false
    }}){Text("保存")}},dismissButton={KapiVisualAction(tone=KapiActionTone.Secondary,onClick={editing=null}){Text("取消")}}) }
}

@Composable
private fun AssetBalanceRow(
    account: AccountEntity, balance: Long?, investment: InvestmentAccountDisplay?, onEdit: () -> Unit,
) {
    val v = kapiVisual()
    val stacked = LocalDensity.current.fontScale >= 1.45f
    val amount = investment?.amount ?: balance?.let {
        if (account.currency == "CNY") "¥ ${Money.toYuanDisplay(it)}"
        else "${account.currency} ${Money.toYuanDisplay(it)}"
    }
    val info = when {
        investment != null -> investment.label
        balance != null -> "账面余额"
        account.balanceAsOf == null -> "期初余额未设置"
        else -> "暂未取得可用余额"
    }
    val action = when {
        account.kind == "INVESTMENT" -> "确认剩余现金"
        account.balanceAsOf == null -> "设置期初余额"
        else -> "调整期初余额"
    }
    val date = account.balanceAsOf?.let {
        val stamp = java.time.Instant.ofEpochMilli(it)
        if (account.kind == "INVESTMENT") {
            "校准时间：${stamp.atZone(kapi.core.investment.Dividends.zone).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))}"
        } else "校准日期：${stamp.atZone(ZoneId.systemDefault()).toLocalDate()}"
    }
    KapiTapSurface(onClick = onEdit, modifier = Modifier.fillMaxWidth(), shape = KapiPanelShape,
        fill = v.surface, onClickLabel = "${account.name}：$action") {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(account.name, style = MaterialTheme.typography.titleMedium,
                        color = v.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(info, style = MaterialTheme.typography.bodySmall, color = v.secondary)
                    if (stacked && amount != null) Text(amount, style = MoneyMedium, color = v.ink)
                }
                if (!stacked && amount != null) Text(amount, style = MoneyMedium, color = v.ink)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = v.secondary,
                    modifier = Modifier.size(20.dp))
            }
            investment?.let { Text(it.detail, style = MaterialTheme.typography.bodySmall, color = v.secondary) }
            date?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = v.secondary) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BillReviewScreen(
    container: AppContainer, vm: LedgerViewModel, onDone: () -> Unit,
    initialQuery: String = "", showLedgerContext: Boolean = false,
) {
    val pro by container.proStore.status.collectAsState();val books by remember {container.db.ledgerDao().observeAll()}.collectAsState(initial=emptyList());var movingBooks by remember {mutableStateOf(false)}
    val reported by vm.allRows.collectAsState(); val categories by vm.categories.collectAsState(); val accounts by vm.accounts.collectAsState()
    val activeLedger by vm.selectedLedger.collectAsState()
    val all = remember(reported, activeLedger) { reported.filter { it.ledgerId == activeLedger } }
    val scope=rememberCoroutineScope(); var query by rememberSaveable { mutableStateOf(initialQuery) }; var filter by rememberSaveable { mutableStateOf("全部") }
    var from by rememberSaveable { mutableStateOf("") }; var to by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<String>()) }; var choosing by remember { mutableStateOf(false) };var batchQuery by rememberSaveable { mutableStateOf("") };var savingBatch by remember { mutableStateOf(false) }
    var refund by remember { mutableStateOf<TxnEntity?>(null) }; var refundAmount by rememberSaveable { mutableStateOf("") }; var refundAccount by remember { mutableStateOf("") }; var message by remember { mutableStateOf("") }
    var linking by remember { mutableStateOf<TxnEntity?>(null) }; var originalQuery by rememberSaveable { mutableStateOf("") }; var savingRefund by remember { mutableStateOf(false) }
    val dateError = when {
        from.isNotBlank() && runCatching { LocalDate.parse(from.trim()) }.isFailure -> "起始日期请填写 YYYY-MM-DD"
        to.isNotBlank() && runCatching { LocalDate.parse(to.trim()) }.isFailure -> "结束日期请填写 YYYY-MM-DD"
        from.isNotBlank() && to.isNotBlank() && from.trim() > to.trim() -> "结束日期不能早于起始日期"
        else -> ""
    }
    val names=remember(categories) { categories.associate { it.id to it.name } }
    val accountNames by vm.historicalNames.collectAsState()
    val hidden by remember(activeLedger){container.db.txnDao().observeHiddenPending(activeLedger)}.collectAsState(initial=emptyList())
    val held = remember(hidden,activeLedger){hidden.filter {it.ledgerId==activeLedger && it.toSyncedRow().needsDeleteReview()}}
    val authorDocs by remember {container.db.syncDocumentDao().observe(kapi.ledger.sync.FAMILY_AUTHOR_ENTITY)}.collectAsState(initial=emptyList())
    val peers=remember(all,authorDocs) {
        val authors=authorDocs.mapNotNull { d -> runCatching {
            d.entityId to kotlinx.serialization.json.Json.decodeFromString<kapi.ledger.sync.FamilyAuthor>(d.payload).memberId
        }.getOrNull() }.toMap()
        reviewPeers(all,authors)
    }
    var review by remember(activeLedger){mutableStateOf<Triple<TxnEntity,TxnEntity?,Boolean>?>(null)}
    var reviewing by remember {mutableStateOf(false)}
    val reviewScroll = androidx.compose.foundation.lazy.rememberLazyListState()
    val visible=remember(all,query,filter,from,to,names,accountNames,dateError,peers,held) { (if(filter=="删除待核对")held else all).filter { t ->
        val day=java.time.Instant.ofEpochMilli(t.occurredAt).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        val match=LedgerSearch.matchesText(t,query,names[t.categoryId],accountNames[t.accountId])
        match && dateError.isEmpty() && ((from.isBlank() || day>=from.trim()) && (to.isBlank() || day<=to.trim())) && when(filter) {
            "未分类" -> LedgerSearch.Kind.UNCATEGORIZED.matches(t,names[t.categoryId])
            "疑似重复" -> t.id in peers
            "支出" -> LedgerSearch.Kind.EXPENSE.matches(t,names[t.categoryId])
            "收入" -> LedgerSearch.Kind.INCOME.matches(t,names[t.categoryId])
            "退款" -> LedgerSearch.Kind.REFUND.matches(t,names[t.categoryId])
            else -> true
        }
    }.sortedByDescending { it.occurredAt } }
    ToolPage(if (showLedgerContext) "历史流水" else "账单整理与对账",onDone) {
        if (showLedgerContext) {
            val bookName = books.firstOrNull { it.id == activeLedger && !it.deleted }?.name ?: "当前账本"
            Text("$bookName · 不限月份，可按日期缩小范围", color = InkSoft, style = MaterialTheme.typography.bodySmall)
        }
        FormField(query, { query = it; selected = emptySet() }, shape = MaterialTheme.shapes.medium,
            label = { Text("搜索商户、备注、分类、账户") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            trailingIcon = if (query.isNotBlank()) ({
                KapiIconAction(onClick = { query = ""; selected = emptySet() }) {
                    Icon(Icons.Filled.Close, contentDescription = "清除历史流水搜索", tint = kapiVisual().secondary)
                }
            }) else null,
        )
        val results = reviewScroll
        androidx.compose.runtime.LaunchedEffect(query, from, to, filter, activeLedger) {
            results.scrollToItem(0)
        }
        LazyColumn(state = results, verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f), contentPadding = PaddingValues(vertical = 8.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        FormField(from,{from=it; selected=emptySet()},shape=MaterialTheme.shapes.medium,label={Text("起始日期")},placeholder={Text("YYYY-MM-DD")},modifier=Modifier.weight(1f),singleLine=true)
                        FormField(to,{to=it; selected=emptySet()},shape=MaterialTheme.shapes.medium,label={Text("结束日期")},placeholder={Text("YYYY-MM-DD")},modifier=Modifier.weight(1f),singleLine=true)
                    }
                    if(dateError.isNotEmpty()) Text(dateError,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp), verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        (listOf("全部","未分类","疑似重复","支出","收入","退款")+if(held.isNotEmpty() || filter=="删除待核对")listOf("删除待核对") else emptyList()).forEach { mode ->
                            ChoiceChip(selected=filter==mode,onClick={filter=mode;selected=emptySet()},
                                label={Text(mode)},shape=MaterialTheme.shapes.small)
                        }
                    }
                    Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                        Text("${visible.size} 笔 · 已选 ${selected.size}",modifier=Modifier.weight(1f))
                        AppTextButton(onClick={selected=visible.filter { !it.deleted && it.toAccountId==null && it.refundOfId==null }.map { it.id }.toSet()}){Text("全选")}
                        AppTextButton(enabled=selected.isNotEmpty(),onClick={if(selected.size>1 && !container.proStore.allows("bulk_organize")) message="批量整理需要 Pro，仍可单笔修改和导出" else {choosing=true;batchQuery=""}}){Text("批量分类")}
                    }
                    if(pro.enabled && books.size>1) AppTextButton(enabled=selected.isNotEmpty(),onClick={movingBooks=true}) {Text("移动到其他账本")}
                    if(message.isNotEmpty()) Text(message,color=MaterialTheme.colorScheme.primary)
                    if(held.isNotEmpty()) Text("有 ${held.size} 笔历史记录的删除状态待核对，确认前暂停上传这些记录。",color=MaterialTheme.colorScheme.error)
                    if(filter=="疑似重复") Text("同交易号或同账户同秒同额同商户，仅供核对。默认全部保留。",style=MaterialTheme.typography.bodySmall)
                }
            }
            if (visible.isEmpty() && dateError.isEmpty()) item {
                FinanceEmpty("没有匹配的流水", "试试其他关键词，或调整日期和筛选条件。")
            }
            items(visible,key={it.id}) { txn -> ToolCard {
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(txn.id in selected,enabled=!txn.deleted && txn.toAccountId==null && txn.refundOfId==null,onCheckedChange={checked -> selected=if(checked) selected+txn.id else selected-txn.id})
                    Column(Modifier.weight(1f)) { Text(txn.merchant ?: txn.note ?: "未命名",maxLines=2); Text(names[txn.categoryId] ?: "未分类",style=MaterialTheme.typography.bodySmall) }
                    Text("${if(txn.direction=="INCOME") "+" else "−"}¥${Money.toYuanDisplay(txn.amountMinor)}", color = if (txn.direction == "INCOME") IncomeGreen else ExpenseRed, style = MoneyMedium)
                }
                Text(java.time.Instant.ofEpochMilli(txn.occurredAt).atZone(ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")),style=MaterialTheme.typography.bodySmall)
                txn.note?.let { Text(it,style=MaterialTheme.typography.bodySmall,maxLines=2) }
                if(txn.deleted || filter=="疑似重复" || txn.toAccountId!=null) {
                    Text(txn.reviewText(accountNames),style=MaterialTheme.typography.bodySmall)
                    val peer=peers[txn.id]
                    if(peer!=null && !txn.deleted) Text("对照记录 · "+peer.reviewText(accountNames),style=MaterialTheme.typography.bodySmall)
                    if(txn.deleted) AppTextButton(onClick={review=Triple(txn,null,true)}){Text("恢复这笔")}
                    if(txn.deleted || peer!=null) AppTextButton(onClick={review=Triple(txn,peer,false)}){Text(if(txn.deleted)"确认原删除" else "移除这笔")}
                }
                if(txn.refundOfId!=null) Text("已关联原消费",style=MaterialTheme.typography.bodySmall)
                if(!txn.deleted && txn.direction=="INCOME" && txn.toAccountId==null && txn.refundOfId==null) AppTextButton(onClick={linking=txn;originalQuery="";message=""}) { Text("关联退款原单") }
                if(!txn.deleted && txn.direction=="EXPENSE" && txn.toAccountId==null) {
                    val refunded=all.filter { it.refundOfId==txn.id && it.direction=="INCOME" && it.toAccountId==null }.sumOf { it.amountMinor }
                    if(refunded>0) Text("已退 ¥${Money.toYuanDisplay(refunded)}",style=MaterialTheme.typography.bodySmall)
                    AppTextButton(enabled=refunded<txn.amountMinor,onClick={refund=txn;refundAmount=Money.toYuanDisplay(txn.amountMinor-refunded);refundAccount=txn.accountId;message=""}){Text("登记退款")}
                }
            } }
        }
    }
    review?.let { (target,peer,restore) ->
        FormDialog(onDismissRequest={if(!reviewing)review=null},title={Text(if(restore)"恢复这笔账单？" else "确认只删除这一笔？")},
            text={Text((if(restore)"恢复" else "删除")+" · "+target.reviewText(accountNames)+
                (peer?.let {"\n\n保留 · "+it.reviewText(accountNames)} ?: "")+"\n\n下次同步会将本次决定同步至其他设备。")},
            confirmButton={AppTextButton(enabled=!reviewing,onClick={
                reviewing=true
                scope.launch {
                    runCatching { vm.reviewBill(target,peer,restore) }.onSuccess {
                        selected=emptySet();message="已处理 1 笔，请同步"
                    }.onFailure {message=it.message?:"请重新核对"}
                    review=null;reviewing=false;reviewScroll.scrollToItem(0)
                }
            }){ Text(if(restore)"确认恢复" else "确认删除") }},
            dismissButton={AppTextButton(enabled=!reviewing,onClick={review=null}){Text("保持原样")}})
    }
    if(movingBooks) FormDialog(onDismissRequest={if(!savingBatch) movingBooks=false},title={Text("移动到其他账本")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text("选中消费关联的退款将一同移动。金额与账户余额保持不变。",color=InkSoft)
        books.filter {it.id!=container.bookSelection.selected.value}.forEach {book ->
            SettingsChoiceRow(book.name,"移动选中的 ${selected.size} 笔",false,onClick={if(!savingBatch) {savingBatch=true;scope.launch {
                runCatching {container.bookManager.move(selected,book.id)}.onSuccess {n -> message="已移动 $n 笔（含关联退款）";selected=emptySet();movingBooks=false}.onFailure {message=it.message ?: "移动失败"};savingBatch=false
            }}})
        }
    }},confirmButton={DialogDismissButton(enabled=!savingBatch,onClick={movingBooks=false}){Text("取消")}})
    if(choosing) {
        val directions=all.filter { it.id in selected }.map { it.direction }.toSet()
        if (directions.size != 1) FormDialog(onDismissRequest = { choosing = false },
            title = { Text("给 ${selected.size} 笔账单分类") }, text = { Text("请分别选择收入或支出，分类不能混用。") },
            confirmButton = { DialogDismissButton(onClick = { choosing = false }) { Text("关闭") } })
        else CategorySelectionSheet(onDismiss = { if (!savingBatch) choosing = false }) {
            CategoryPickerContent(categories, directions.single() == "EXPENSE", null,
                onSelect = { cat -> savingBatch = true; scope.launch {
                    runCatching { vm.batchCategory(selected, cat.id) }
                        .onSuccess { message = "已更新 ${selected.size} 笔分类"; selected = emptySet(); choosing = false }
                        .onFailure { message = it.message ?: "分类保存失败" }
                    savingBatch = false
                } }, onCreate = { _, _, _ -> null }, onClose = { choosing = false }, enabled = !savingBatch,
                allowCreate = false, summary = { Text("给 ${selected.size} 笔账单分类", color = InkSoft) },
                footer = { if (message.isNotEmpty()) Text(message, color = ExpenseRed) })
        }
    }

    refund?.let { original -> FormDialog(onDismissRequest={refund=null},title={Text("登记已到账退款")},text={Column {
        FormField(refundAmount,{refundAmount=it},shape=MaterialTheme.shapes.medium,label={Text("退款金额")},keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(keyboardType=androidx.compose.ui.text.input.KeyboardType.Decimal),singleLine=true)
        Spacer(Modifier.height(8.dp))
        AccountPickerField("到账账户", accounts.filter { !it.deleted }, refundAccount) { refundAccount = it }

        if(message.isNotEmpty()) Text(message,color=MaterialTheme.colorScheme.error)
        Text("只记录已经到账的金额；会冲减原分类支出，不计作新收入。",style=MaterialTheme.typography.bodySmall)
    }},confirmButton={DialogConfirmButton(enabled=!savingRefund,onClick={savingRefund=true;scope.launch { runCatching { val amount=requireNotNull(Money.parse(refundAmount)) { "金额格式不正确" };vm.registerRefund(original.id,amount.minor,refundAccount) }.onSuccess { refund=null;message="退款已关联原单" }.onFailure { message=it.message ?: "退款保存失败" };savingRefund=false }}){Text("保存退款")}},dismissButton={DialogDismissButton(onClick={refund=null;message=""}){Text("取消")}}) }
    linking?.let { income -> FormDialog(onDismissRequest={if(!savingRefund) linking=null},title={Text("关联退款原单")},text={Column {
        Text("这笔 ¥${Money.toYuanDisplay(income.amountMinor)} 已在账本中，关联后抵扣原消费，不会再创建一笔。",style=MaterialTheme.typography.bodySmall)
        FormField(originalQuery,{originalQuery=it},shape=MaterialTheme.shapes.medium,label={Text("查找原消费商户或备注")},singleLine=true)
        val candidates=all.filter { original -> original.direction=="EXPENSE" && original.toAccountId==null && original.ledgerId==income.ledgerId &&
            listOf(original.merchant,original.note).joinToString(" ").contains(originalQuery,ignoreCase=true) &&
            original.amountMinor-all.filter { it.id!=income.id && it.refundOfId==original.id && it.direction=="INCOME" && it.toAccountId==null }.sumOf { it.amountMinor }>=income.amountMinor }.sortedByDescending { it.occurredAt }
        if(candidates.isEmpty()) Text("没有符合剩余可退金额的原消费")
        LazyColumn(Modifier.heightIn(max=260.dp)) { items(candidates,key={it.id}) { original -> AppTextButton(enabled=!savingRefund,onClick={savingRefund=true;scope.launch {
            runCatching {vm.linkRefund(income.id,original.id)}.onSuccess {linking=null;message="已关联退款原单"}.onFailure {message=it.message ?: "关联失败"};savingRefund=false
        }},modifier=Modifier.fillMaxWidth()) { Text("${original.merchant ?: original.note ?: "消费"} · ¥${Money.toYuanDisplay(original.amountMinor)} · ${java.time.Instant.ofEpochMilli(original.occurredAt).atZone(ZoneId.systemDefault()).toLocalDate()}") } } }
        if(message.isNotEmpty()) Text(message,color=MaterialTheme.colorScheme.error)
    }},confirmButton={DialogConfirmButton(enabled=!savingRefund,onClick={linking=null}){Text("取消")}}) }
}


@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecurringScreen(container: AppContainer,onDone: () -> Unit) {
    val rows by remember { container.db.recurringDao().observeAll() }.collectAsState(initial=emptyList())
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var edit by remember { mutableStateOf(false) };var title by rememberSaveable { mutableStateOf("") };var amount by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf(LocalDate.now().plusDays(1).toString()) };var frequency by rememberSaveable { mutableStateOf("MONTHLY") };var message by remember { mutableStateOf("") }
    var savingReminder by remember { mutableStateOf(false) }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> message=if(granted) "通知提醒已开启" else "仍可在本页查看到期待办；通知权限尚未开启" }
    ToolPage("周期账单提醒",onDone) {
        ToolCard {
            Text("按时提醒，确认后记账", style = MaterialTheme.typography.titleMedium)
            Text("到期后请核对实际扣款，处理后再顺延下一期。后台检查可能受系统省电影响，打开 App 也会检查。",
                style = MaterialTheme.typography.bodySmall, color = InkSoft)
            AppPrimaryButton(shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                onClick = { edit = true }) { Text("添加提醒") }
            AppSecondaryButton(shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                onClick = { if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else message = "此系统无需额外通知权限" }) { Text("开启通知提醒") }
        }
        Spacer(Modifier.height(12.dp))
        if(message.isNotEmpty()) Text(message)
        LazyColumn(verticalArrangement=Arrangement.spacedBy(12.dp),modifier=Modifier.weight(1f)) {
            if (rows.isEmpty()) item { SettingsPanel {
                Text("还没有周期提醒", style = MaterialTheme.typography.bodyLarge, color = Ink)
                Spacer(Modifier.height(4.dp))
                Text("把订阅、房租或还款日期放在这里，到期时再核对。", style = MaterialTheme.typography.bodySmall, color = InkSoft)
            } }
            items(rows,key={it.id}) { row -> ToolCard {
                Text(row.title,style=MaterialTheme.typography.titleMedium)
                Text("¥${Money.toYuanDisplay(row.amountMinor)} · ${row.nextDate} · ${when(row.frequency){"YEARLY"->"每年";"ONCE"->"单次";else->"每月"}}")
                if(row.enabled && LocalDate.parse(row.nextDate)<=LocalDate.now()) Text("已到期待处理",color=MaterialTheme.colorScheme.error)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppTextButton(onClick={scope.launch {
                        val next=kapi.core.finance.ReminderSchedule.next(LocalDate.parse(row.nextDate),row.frequency,row.anchorDay,LocalDate.now())
                        ConfigSync(container.db).mutate(container.syncCoordinator.deviceId) { container.db.recurringDao().put(row.copy(nextDate=next.toString(),enabled=row.frequency!="ONCE",lastNotifiedDate=null)) }
                    }}){Text(if(row.frequency=="ONCE") "已处理" else "已处理，顺延下一期")}
                    AppTextButton(onClick={scope.launch { ConfigSync(container.db).mutate(container.syncCoordinator.deviceId) { container.db.recurringDao().delete(row.id) } }}){Text("删除提醒", color = ExpenseRed)}
                }
            } }
        }
    }
    if(edit) FormDialog(onDismissRequest={edit=false},title={Text("添加周期提醒")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        FormField(title,{title=it},shape=MaterialTheme.shapes.medium,label={Text("名称，例如软件订阅")},singleLine=true)
        FormField(amount,{amount=it},shape=MaterialTheme.shapes.medium,label={Text("预计金额")},keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(keyboardType=androidx.compose.ui.text.input.KeyboardType.Decimal),singleLine=true)
        FormField(date,{date=it},shape=MaterialTheme.shapes.medium,label={Text("下次日期 YYYY-MM-DD")},singleLine=true)
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) { listOf("MONTHLY" to "每月","YEARLY" to "每年","ONCE" to "单次").forEach { (key,label) ->
            ChoiceChip(selected=frequency==key,onClick={frequency=key},label={Text(label)},shape=MaterialTheme.shapes.small)
        } }
        if(message.isNotEmpty()) Text(message,color=MaterialTheme.colorScheme.error)
    }},confirmButton={DialogConfirmButton(enabled=!savingReminder && title.isNotBlank() && amount.isNotBlank() && date.isNotBlank(),onClick={if(savingReminder) return@DialogConfirmButton;savingReminder=true;scope.launch { runCatching {
        require(title.isNotBlank()) { "请填写提醒名称" };val value=requireNotNull(Money.parse(amount)) { "金额格式不正确" };require(value.minor>0) { "金额应大于零" };val day=LocalDate.parse(date.trim())
        ConfigSync(container.db).mutate(container.syncCoordinator.deviceId) { container.db.recurringDao().put(RecurringEntity(UUID.randomUUID().toString(),title.trim().take(60),value.minor,day.toString(),frequency,anchorDay=day.dayOfMonth)) }
    }.onSuccess {edit=false;title="";amount="";message="提醒已添加"}.onFailure {message=it.message ?: "无法保存"};savingReminder=false }}){Text("保存提醒")}},dismissButton={DialogDismissButton(onClick={edit=false;message=""}){Text("取消")}})
}
