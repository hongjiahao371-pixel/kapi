package kapi.ledger.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.Dns
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kapi.ledger.AppContainer
import kapi.core.finance.Analytics
import kapi.core.finance.Finance
import kapi.core.finance.MerchantEntry
import kapi.core.finance.Totals
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import kapi.ledger.data.LedgerRepository
import kapi.ledger.data.financeEntry
import kapi.core.sync.SyncNamespace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.*

@Composable
internal fun ProGate(onOpenPro: () -> Unit) {
    SettingsPanel(spacing=12.dp) {
        Text("归账 Pro",style=MaterialTheme.typography.titleLarge)
        Text("多账本、家庭创建、高级统计、批量持仓与高级规则属于 Pro。基础记账、完整导入导出、备份与 NAS 同步免费。购买状态可在权益页查看。",color=InkSoft)
        AppPrimaryButton(onClick=onOpenPro,modifier=Modifier.fillMaxWidth()) { Text("查看 Pro 权益") }
    }
}

@Composable
fun ProScreen(container: AppContainer,onDone: () -> Unit) {
    val status by container.proStore.status.collectAsStateWithLifecycle()
    // The purchase panel is lazy and may start off-screen. Load the catalogue
    // at page entry so the header does not incorrectly claim sales are closed.
    LaunchedEffect(container.purchases){container.purchases.loadCatalogue()}
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    val planTitle = when {
        status.enabled -> status.source
        status.validUntil > 0 -> "Pro 已到期"
        else -> status.source
    }
    DetailPage("归账 Pro",onDone) {
        LazyColumn(verticalArrangement=Arrangement.spacedBy(14.dp)) {
            item { SettingsPanel(spacing=12.dp) {
                Text(planTitle, style = MaterialTheme.typography.titleLarge, color = BrandDeep)
                if (!status.permanent && status.validUntil > 0) {
                    val end = Instant.ofEpochSecond(status.validUntil).atZone(ZoneId.systemDefault())
                    val date = end.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                    Text(if (status.enabled) "有效至 $date" else "到期于 $date", color = InkSoft)
                }
                if (!status.enabled) Text("已有账本可继续记账、同步和导出。", color = InkSoft)
            } }
            item { SettingsPanel(spacing=12.dp) {
                Text(if (!status.enabled && status.validUntil > 0) "续费 Pro" else "购买与恢复",
                    style = MaterialTheme.typography.titleMedium)
                PurchaseControls(container.purchases,container.proStore,loadCatalogueOnEnter=false)
            } }
            item { SettingsPanel(spacing=12.dp) {
                Text("Pro 权益",style=MaterialTheme.typography.titleMedium)
                for(feature in kapi.core.pro.ProPolicy.featuresFor("android")) Text("· "+kapi.core.pro.ProPolicy.premium.getValue(feature))
            } }
            item { SettingsPanel(spacing=12.dp) {
                Text("免费功能",style=MaterialTheme.typography.titleMedium)
                Text("手动和自动记账、本地截图识别、基础统计、导入导出、备份和 NAS 同步。已有家庭账本可继续使用。")
            } }
            item { SettingsPanel(spacing=12.dp) {
                Text("激活码", style = MaterialTheme.typography.titleMedium)
                Text("已有激活码可在这里使用。内测用户可复制本机安装码，向开发者领取激活码。", color = InkSoft)
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                AppTextButton(onClick = {
                    val installation = container.proStore.installationCode()
                    if (installation == null) {
                        message = "暂时无法生成本机安装码"
                    } else {
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(installation))
                        message = "已复制本机安装码"
                    }
                }) { Text("复制本机安装码") }
                FormField(code,{code=it},label={Text("Pro 激活码")},singleLine=false,maxLines=4)
                AppPrimaryButton(enabled=code.isNotBlank(),onClick={message=if(container.proStore.activate(code)) {code="";"Pro 已激活"} else "激活码无效，请检查完整内容"},modifier=Modifier.fillMaxWidth()) { Text("激活 / 恢复 Pro") }
                if(message.isNotBlank()) Text(message,color=if(container.proStore.enabled) BrandDeep else ExpenseRed)
            } }
        }
    }
}

@Composable
fun BooksScreen(container: AppContainer, onDone: () -> Unit, onOpenPro: () -> Unit) {
    val books by remember(container) { container.db.ledgerDao().observeAll() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val selected by container.bookSelection.selected.collectAsStateWithLifecycle()
    val pro by container.proStore.status.collectAsStateWithLifecycle()
    val visual = kapiVisual()
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val list = rememberLazyListState()

    KapiPageSurface {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            KapiScreenTitle("账本管理", onBack = onDone)
            LazyColumn(
                state = list, modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = KapiPageMargin, end = KapiPageMargin, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    KapiSectionHeading("选择账本", "切换查看账目、预算和统计", Modifier.padding(horizontal = 4.dp))
                }
                items(books, key = { it.id }) { book ->
                    val current = book.id == selected
                    val kind = when {
                        SyncNamespace.isFamilyId(book.id) -> "家庭账本"
                        book.id == LedgerRepository.DEFAULT_LEDGER_ID -> "默认个人账本"
                        else -> "个人账本"
                    }
                    KapiPanel(Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            KapiTapSurface(
                                onClick = {
                                    scope.launch {
                                        runCatching { container.bookManager.select(book.id) }
                                            .onSuccess { message = "" }
                                            .onFailure { message = it.message ?: "切换失败" }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().semantics { this.selected = current },
                                fill = if (current) visual.activeFill else visual.surface,
                                role = Role.RadioButton,
                                onClickLabel = "切换到${book.name}",
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(Modifier.size(34.dp).clip(KapiActionShape).background(visual.raised),
                                        contentAlignment = Alignment.Center) {
                                        Icon(Icons.Filled.Book, null, tint = visual.accent, modifier = Modifier.size(18.dp))
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(book.name, color = visual.ink, style = MaterialTheme.typography.titleMedium)
                                        Text(if (current) "当前账本 · $kind" else kind,
                                            color = if (current) visual.accent else visual.secondary,
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                    Icon(if (current) Icons.Filled.Check else Icons.Filled.ChevronRight,
                                        null, tint = if (current) visual.accent else visual.secondary,
                                        modifier = Modifier.size(18.dp))
                                }
                            }
                            KapiVisualAction(
                                onClick = { editing = book.id; name = book.name; message = "" },
                                modifier = Modifier.align(Alignment.End),
                                tone = KapiActionTone.Quiet,
                            ) { Text("重命名账本") }
                        }
                    }
                }
                if (message.isNotBlank() && editing == null) {
                    item { BookNotice(message, isError = true) }
                }
                item {
                    KapiVisualAction(
                        onClick = {
                            if (pro.enabled) { editing = ""; name = ""; message = "" } else onOpenPro()
                        },
                        modifier = Modifier.fillMaxWidth(), tone = KapiActionTone.Primary,
                    ) { Text("新建账本") }
                }
                item {
                    KapiPanel(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            KapiSectionHeading("记到哪里")
                            BookRule("手动记账和导入", "进入当前账本。")
                            BookRule("自动记账", "使用个人账本时，识别结果走默认个人账本；使用家庭账本时，识别结果先在当前家庭账本待确认。")
                            BookRule("账户、分类和备份", "个人账本之间共用账户和分类，家庭账本独立。完整备份和完整导出包含所有账本。")
                        }
                    }
                }
            }
        }
    }

    val target = editing
    if (target != null) {
        val creating = target.isEmpty()
        FormDialog(
            onDismissRequest = { if (!busy) { editing = null; message = "" } },
            containerColor = visual.surface,
            title = { KapiSectionHeading(if (creating) "新建账本" else "重命名账本") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (creating) "创建后会切换到新账本。" else "只更改名称，不移动账单。",
                        color = visual.secondary)
                    FormField(name, { name = it; message = "" }, label = { Text("账本名称") },
                        singleLine = true, enabled = !busy, isError = message.isNotBlank(),
                        supportingText = { Text("1–24 个字") })
                    if (message.isNotBlank()) BookNotice(message, isError = true)
                }
            },
            confirmButton = {
                KapiVisualAction(
                    enabled = name.trim().isNotEmpty() && !busy, tone = KapiActionTone.Primary,
                    onClick = {
                        busy = true
                        scope.launch {
                            runCatching {
                                if (creating) {
                                    val created = container.bookManager.create(name)
                                    container.bookManager.select(created)
                                } else container.bookManager.rename(target, name)
                            }.onSuccess { editing = null; message = "" }
                                .onFailure { message = it.message ?: "保存失败" }
                            busy = false
                        }
                    },
                ) { Text(if (busy) "保存中…" else "保存") }
            },
            dismissButton = {
                KapiVisualAction(onClick = { editing = null; message = "" }, enabled = !busy,
                    tone = KapiActionTone.Secondary) { Text("取消") }
            },
        )
    }
}

@Composable
private fun BookRule(title: String, description: String) {
    val visual = kapiVisual()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = visual.ink)
        Text(description, style = MaterialTheme.typography.bodySmall, color = visual.secondary)
    }
}

@Composable
private fun BookNotice(message: String, isError: Boolean = false) {
    val visual = kapiVisual()
    Text(message, color = if (isError) ExpenseRed else visual.secondary,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
fun AdvancedStatsScreen(container: AppContainer,onDone: () -> Unit,onOpenPro: () -> Unit) {
    val pro by container.proStore.status.collectAsStateWithLifecycle()
    val selected by container.bookSelection.selected.collectAsStateWithLifecycle()
    val books by remember(container) { container.db.ledgerDao().observeAll() }.collectAsStateWithLifecycle(initialValue=emptyList())
    val all by remember(container) { container.db.txnDao().observeAllActive() }.collectAsStateWithLifecycle(initialValue=emptyList())
    val accounts by observeManagedAccounts(container)
    var offset by rememberSaveable { mutableStateOf(0L) };val month=YearMonth.now().plusMonths(offset);val today=LocalDate.now();val zone=ZoneId.systemDefault()
    val entries=remember(all,selected) { all.filter { it.ledgerId==selected }.map { MerchantEntry(it.financeEntry(),it.merchant) } }
    val insight by produceState<kapi.core.finance.MonthlyInsight?>(null,entries,month,pro.enabled) {
        value=null;if(pro.enabled) value=withContext(Dispatchers.Default) { Analytics.month(entries,month,today,zone) }
    }
    val monthly by produceState<List<kapi.core.finance.Totals>>(emptyList(),entries,month.year,pro.enabled) {
        value=emptyList()
        value=if(pro.enabled) withContext(Dispatchers.Default) { Analytics.year(entries.map { it.entry },month.year,zone) } else emptyList()
    }
    val assetTrend by produceState<List<Triple<String,Long?,Int>>>(emptyList(),accounts,all,pro.enabled) {
        value=if(!pro.enabled) emptyList() else withContext(Dispatchers.Default) {
            val calibrated=accounts.filter { !it.deleted && it.includeNetAssets && it.currency=="CNY" && it.kind!="VIRTUAL" && it.balanceAsOf!=null }
            val raw=all.map {it.financeEntry()}
            (5L downTo 0L).map { back -> val m=YearMonth.now().minusMonths(back)
                val end=minOf(m.plusMonths(1).atDay(1),today.plusDays(1)).atStartOfDay(zone).toInstant().toEpochMilli()
                val available=calibrated.filter {it.balanceAsOf!!<end};val rows=raw.filter {it.at<end}
                Triple(m.toString(),if(available.isEmpty()) null else available.fold(0L) {a,v -> Math.addExact(a,Finance.balance(v.id,v.balanceMinor,v.balanceAsOf!!,rows))},available.size)
            }
        }
    }
    val context=LocalContext.current;val scope=rememberCoroutineScope();var report by rememberSaveable { mutableStateOf<String?>(null) };var message by remember { mutableStateOf("") };var exporting by remember { mutableStateOf(false) }
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri -> val token=report;report=null
        if(token!=null) scope.launch { if(uri==null) PendingDocumentExport.discard(context,token) else message=runCatching { PendingDocumentExport.write(context,token,uri);"年度报告已保存" }.getOrElse {"保存失败：${it.message}"} }
    }
    KapiFinanceDetail("高级统计与年度报告",onDone) {
        if(!pro.enabled) { ProGate(onOpenPro);return@KapiFinanceDetail }
        LazyColumn(contentPadding=PaddingValues(bottom=16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            item { FinancePanel(spacing=8.dp) {
                Text(books.firstOrNull { it.id==selected }?.name ?: "当前账本",
                    style=MaterialTheme.typography.labelLarge, color=InkSoft)
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    KapiTapSurface({offset--}, Modifier.size(48.dp), fill=kapiVisual().raised) {
                        Icon(Icons.Filled.ChevronLeft,"上个月")
                    }
                    Text("${month.year}年${month.monthValue}月",modifier=Modifier.weight(1f),
                        style=MaterialTheme.typography.titleMedium,textAlign=TextAlign.Center)
                    KapiTapSurface({offset++}, Modifier.size(48.dp), enabled=offset<0, fill=kapiVisual().raised) {
                        Icon(Icons.Filled.ChevronRight,"下个月",tint=if(offset<0) Ink else InkFaint)
                    }
                }
                Text(if(month==YearMonth.from(today)) "截至今天，与上月及去年同月的同期比较" else "按完整月份比较",
                    color=InkSoft,style=MaterialTheme.typography.bodySmall)
            } }
            val i=insight
            if(i==null) item { Text("正在计算…",color=InkSoft) }
            else {
                item { FinancePanel(prominent=true,spacing=12.dp) {
                    Column {
                        Text("净支出 · ${i.count} 笔收支",color=InkSoft,style=MaterialTheme.typography.labelLarge)
                        Text(ledgerCurrencyAmount(i.current.expense),style=MoneyLarge,color=Ink)
                    }
                    FinanceMetricPair(
                        first={ FinanceMetric("收入",ledgerCurrencyAmount(i.current.income),IncomeGreen) },
                        second={ FinanceMetric("结余",ledgerCurrencyAmount(i.current.balance)) })
                    HorizontalDivider(color=kapiVisual().line)
                    FinanceMetricPair(
                        first={ FinanceMetric("支出环比",Analytics.percentage(i.current.expense,i.previous.expense) ?: "—") },
                        second={ FinanceMetric("支出同比",Analytics.percentage(i.current.expense,i.lastYear.expense) ?: "—") })
                    if (i.previous.expense<=0 || i.lastYear.expense<=0)
                        Text("— 表示对比期净支出不大于零",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                    Text("转账不计收支，关联退款冲减到账月份的支出。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                } }
                item { FinancePanel(spacing=14.dp) {
                    Text("商户净支出排行",style=MaterialTheme.typography.titleMedium)
                    if(i.merchants.isEmpty()) Text("本月暂无净支出为正的商户",color=InkSoft)
                    i.merchants.take(10).forEachIndexed { n,m ->
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Text((n+1).toString(),color=if(n<3) kapiVisual().accent else InkSoft,
                                style=MaterialTheme.typography.labelLarge,modifier=Modifier.widthIn(min=20.dp))
                            Text(m.name,modifier=Modifier.weight(1f),maxLines=2,overflow=TextOverflow.Ellipsis)
                            Text(ledgerCurrencyAmount(m.minor),style=MoneyMedium)
                        }
                    }
                } }
            }
            item { FinancePanel(spacing=12.dp) {
                AnnualBreakdown(month.year,monthly)
                KapiVisualAction(tone=KapiActionTone.Primary,enabled=!exporting && report==null,onClick={scope.launch {exporting=true;runCatching {
                    val text=withContext(Dispatchers.Default) {Analytics.annualCsv(entries,month.year,books.firstOrNull {it.id==selected}?.name ?: "账本",zone)}
                    report=PendingDocumentExport.stage(context,text);save.launch("归账-${month.year}-年度报告.csv")
                }.onFailure {message="导出失败：${it.message}"};exporting=false}},modifier=Modifier.fillMaxWidth()) { Text("导出年度报告") }
            } }
            item { FinancePanel(spacing=8.dp) {
                Text("已校准账户净资产趋势",style=MaterialTheme.typography.titleMedium)
                Text("跨账本汇总；只包含设置过期初余额的账户，未校准账户不计入。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                if(accounts.none { !it.deleted && it.includeNetAssets && it.currency=="CNY" && it.kind!="VIRTUAL" && it.balanceAsOf!=null }) Text("先在资产与余额里设置期初余额，即可计算趋势。",color=InkSoft)
                else { InsightLine(assetTrend.map {it.second})
                assetTrend.forEach { (label,total,count) ->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {Text(label);Text(if(total==null) "未校准" else "¥${ledgerGroupedYuan(total)} · ${count}账户")}
                }
                }
            } }
            if(message.isNotBlank()) item { Text(message,color=BrandDeep) }
        }
    }
}

@Composable
fun NasManagementScreen(container: AppContainer, onDone: () -> Unit, onOpenPro: () -> Unit, onConnect: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val visual = kapiVisual()
    val client = remember(container) { kapi.ledger.pro.NasBackupClient(container.nasTlsTransport) }
    var snapshots by remember { mutableStateOf<List<kapi.ledger.pro.NasSnapshot>?>(null) }
    var snapshotError by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }
    var readingSnapshots by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var pendingBackup by rememberSaveable { mutableStateOf<String?>(null) }
    val busy = readingSnapshots || downloading
    val connected = container.tokenStore.isPaired
    val familyProfile by container.familyLinks.state.collectAsStateWithLifecycle()
    val pairingStatus = when {
        familyProfile.pendingPersonal != null -> "家庭账本加入待完成"
        connected -> "已配对 NAS"
        else -> "未连接 NAS"
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val token = pendingBackup
        pendingBackup = null
        if (token != null) scope.launch {
            if (uri == null) PendingDocumentExport.discard(context, token)
            else {
                downloading = true
                message = runCatching {
                    PendingDocumentExport.write(context, token, uri)
                    "NAS 完整备份已保存"
                }.getOrElse { "保存失败：${it.message}" }
                downloading = false
            }
        }
    }
    fun refresh() {
        readingSnapshots = true
        snapshotError = null
        scope.launch {
            runCatching { client.list(container.tokenStore.baseUrl, container.tokenStore.token) }
                .onSuccess { snapshots = it }
                .onFailure { snapshotError = it.message ?: "读取失败" }
            readingSnapshots = false
        }
    }
    LaunchedEffect(Unit) { if (connected) refresh() }

    KapiPageSurface {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            KapiScreenTitle("NAS 管理", onBack = onDone)
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = KapiPageMargin, end = KapiPageMargin, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    KapiPanel(Modifier.fillMaxWidth(), prominent = true) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(38.dp).clip(KapiActionShape).background(visual.raised),
                                    contentAlignment = Alignment.Center) {
                                    Icon(Icons.Filled.Dns, null, tint = visual.accent, modifier = Modifier.size(20.dp))
                                }
                                KapiSectionHeading("完整备份", pairingStatus, Modifier.weight(1f))
                            }
                            Text("完整备份包含设备授权信息，请妥善保存。恢复需在 NAS 的空数据目录进行；本页不会覆盖正在运行的账本。",
                                color = visual.secondary, style = MaterialTheme.typography.bodySmall)
                            if (!connected) {
                                KapiVisualAction(onClick = onConnect, modifier = Modifier.fillMaxWidth(),
                                    tone = KapiActionTone.Primary) { Text("先连接 NAS") }
                            } else {
                                KapiVisualAction(
                                    enabled = !busy && pendingBackup == null,
                                    onClick = {
                                        scope.launch {
                                            downloading = true
                                            message = ""
                                            runCatching {
                                                pendingBackup = PendingDocumentExport.stage(context,
                                                    client.download(container.tokenStore.baseUrl, container.tokenStore.token))
                                                save.launch("归账-NAS-完整备份.zip")
                                            }.onFailure { message = "下载失败：${it.message}" }
                                            downloading = false
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(), tone = KapiActionTone.Primary,
                                ) { Text(if (downloading) "正在下载 NAS 备份…" else "下载 NAS 完整备份") }
                                KapiVisualAction(
                                    onClick = {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW,
                                                Uri.parse(container.nasTlsTransport.panelUrl(container.tokenStore.baseUrl))))
                                        }.onFailure { message = "无法打开浏览器" }
                                    },
                                    modifier = Modifier.fillMaxWidth(), tone = KapiActionTone.Secondary,
                                ) { Text("打开 NAS 电脑面板") }
                            }
                            if (message.isNotBlank()) BookNotice(message, isError = message != "NAS 完整备份已保存")
                        }
                    }
                }
                if (connected) {
                    item {
                        val data = snapshots
                        KapiPanel(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                KapiSectionHeading("NAS 快照")
                                val label = when {
                                    readingSnapshots -> "正在读取 NAS 快照…"
                                    snapshotError != null -> if (data == null) "未能读取快照" else "无法刷新，以下是上次读取的结果"
                                    data == null -> "尚未读取快照"
                                    data.isEmpty() -> "NAS 暂无快照"
                                    else -> "已保留 ${data.size} 份快照"
                                }
                                BookNotice(label)
                                snapshotError?.let { BookNotice(it, isError = true) }
                                KapiVisualAction(onClick = ::refresh, enabled = !busy,
                                    tone = KapiActionTone.Utility, modifier = Modifier.fillMaxWidth()) { Text("刷新快照列表") }
                            }
                        }
                    }
                    items(snapshots.orEmpty(), key = { it.name }) { snapshot ->
                        KapiPanel(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(snapshot.name, style = MaterialTheme.typography.titleSmall, color = visual.ink)
                                val time = Instant.ofEpochMilli(snapshot.createdAt).atZone(ZoneId.systemDefault()).toLocalDateTime()
                                Text("${snapshot.size / 1024} KB · $time", color = visual.secondary,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AnnualBreakdown(year: Int, monthly: List<Totals>) {
    val labels = listOf("净支出", "结余")
    var selectedMetric by rememberSaveable(year) { mutableIntStateOf(0) }
    val v = kapiVisual()
    Text("$year 年收支趋势", style = MaterialTheme.typography.titleMedium)
    if (monthly.size != 12) {
        Text("正在汇总各月收支…", color = v.secondary)
        return
    }
    KapiSegments(labels, selectedMetric, { selectedMetric = it })
    val values = remember(monthly, selectedMetric) {
        monthly.map { if (selectedMetric == 0) it.expense else it.balance }
    }
    InsightLine(values, "$year 年每月${labels[selectedMetric]}")
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val longest = monthly.maxOf { maxOf(ledgerGroupedYuan(it.expense).length, ledgerGroupedYuan(it.balance).length) }
        val stacked = maxWidth.value < (68 + 17 * longest) * density.fontScale || density.fontScale >= 1.4f
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!stacked) Row(Modifier.fillMaxWidth()) {
                Text("月份", Modifier.width(48.dp), style=MaterialTheme.typography.labelMedium,color=v.secondary)
                labels.forEachIndexed { index, label ->
                    Text(label+"（元）", Modifier.weight(1f), textAlign=TextAlign.End,
                        style=MaterialTheme.typography.labelMedium,color=if (selectedMetric==index) v.accent else v.secondary)
                }
            }
            monthly.forEachIndexed { n,t ->
                val month = "${n+1}月"
                if (stacked) {
                    Text(month, style = MaterialTheme.typography.titleSmall)
                    listOf(t.expense,t.balance).forEachIndexed { index, value ->
                        Row(Modifier.fillMaxWidth()) {
                            Text(labels[index],color=v.secondary,style=MaterialTheme.typography.bodySmall)
                            Text(ledgerCurrencyAmount(value),Modifier.weight(1f),textAlign=TextAlign.End,
                                style=MoneyMedium,color=if(index==selectedMetric) v.accent else v.ink)
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Text(month,Modifier.width(48.dp),color=v.secondary,style=MaterialTheme.typography.bodyMedium)
                        listOf(t.expense,t.balance).forEachIndexed { index, value ->
                            Text(ledgerGroupedYuan(value),Modifier.weight(1f),textAlign=TextAlign.End,
                                style=MoneyMedium.copy(fontSize=14.sp,fontFeatureSettings="tnum",
                                    fontWeight=if(index==selectedMetric) FontWeight.SemiBold else FontWeight.Normal),
                                color=if(index==selectedMetric) v.accent else v.ink)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InsightLine(values: List<Long?>, description: String = "已校准账户净资产趋势") {
    val v = kapiVisual()
    val reduced = LocalKapiReducedMotion.current
    val reveal = remember(values, description, reduced) { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(reveal) { if (!reduced) reveal.animateTo(1f,tween(320)) }
    val (fractions, zero) = remember(values) {
        val present = values.filterNotNull()
        val low = present.minOrNull()?.toBigDecimal() ?: java.math.BigDecimal.ZERO
        val span = (present.maxOrNull()?.toBigDecimal() ?: low) - low
        fun fraction(value: Long) = if (span.signum()==0) .5f
            else (value.toBigDecimal()-low).divide(span,java.math.MathContext.DECIMAL64).toFloat()
        values.map { it?.let(::fraction) } to
            if (present.any { it < 0 } && present.any { it > 0 }) fraction(0) else null
    }
    Canvas(Modifier.fillMaxWidth().height(116.dp).padding(vertical=10.dp,horizontal=5.dp)
        .semantics { contentDescription = description }) {
        val step = size.width/(values.size-1).coerceAtLeast(1)
        for (i in 0..2) {
            val y = i*size.height/2
            drawLine(v.line.copy(alpha=.6f),androidx.compose.ui.geometry.Offset(0f,y),
                androidx.compose.ui.geometry.Offset(size.width,y),1.dp.toPx())
        }
        zero?.let {
            val y=size.height*(1-it)
            drawLine(v.secondary.copy(alpha=.65f),androidx.compose.ui.geometry.Offset(0f,y),
                androidx.compose.ui.geometry.Offset(size.width,y),1.dp.toPx(),
                pathEffect=androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(),4.dp.toPx())))
        }
        val path=Path()
        val radius=3.dp.toPx()
        clipRect(left=-radius, top=-radius, right=(size.width+radius)*reveal.value,bottom=size.height+radius) {
            fractions.forEachIndexed { index, fraction ->
                if (fraction==null) return@forEachIndexed
                val x=step*index
                val y=size.height*(1-fraction)
                if (fractions.getOrNull(index-1)!=null) path.lineTo(x,y) else path.moveTo(x,y)
                drawCircle(v.accent,radius,androidx.compose.ui.geometry.Offset(x,y))
            }
            drawPath(path,v.accent,style=Stroke(width=2.dp.toPx()))
        }
    }
    if (values.size == 12) BoxWithConstraints(Modifier.fillMaxWidth()) {
        val tick = if (LocalDensity.current.fontScale > 1.3f) 46.dp else 34.dp
        val width = maxWidth
        val labels = if (LocalDensity.current.fontScale > 1.3f) listOf(1, 6, 12) else listOf(1,4,7,10,12)
        labels.forEach { n ->
            val x = (5.dp + (width - 10.dp) * ((n-1)/11f) - tick/2).coerceIn(0.dp,(width-tick).coerceAtLeast(0.dp))
            Text("${n}月", Modifier.offset(x=x).width(tick), style=MaterialTheme.typography.labelSmall,
                textAlign=when (n) { 1 -> TextAlign.Start; 12 -> TextAlign.End; else -> TextAlign.Center },color=v.secondary)
        }
    }
}
