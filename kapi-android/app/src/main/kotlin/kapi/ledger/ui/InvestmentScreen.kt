package kapi.ledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import kapi.ledger.AppContainer
import kapi.ledger.data.*
import kapi.ledger.investment.InvestmentRepository
import kapi.core.investment.*
import kapi.core.io.Money
import kapi.core.io.SmartBillParser
import java.time.*
import kotlinx.coroutines.*
import kotlinx.serialization.*
import kotlinx.serialization.json.Json

@Composable fun InvestmentScreen(c:AppContainer,onDone:()->Unit) {
    val repo=remember(c) { InvestmentRepository(c) };val scope=rememberCoroutineScope()
    val accounts by observeManagedAccounts(c)
    val docs by c.db.syncDocumentDao().observe("investment_trade").collectAsState(initial=emptyList())
    val dividendDocs by c.db.syncDocumentDao().observe("investment_dividend").collectAsState(initial=emptyList())
    val manualDocs by c.db.syncDocumentDao().observe("investment_quote").collectAsState(initial=emptyList())
    val json=remember { Json { ignoreUnknownKeys=true } }
    val parsed=remember(docs) { runCatching { docs.filter { !it.deleted }.map { json.decodeFromString<InvestmentTrade>(it.payload) } } }
    val trades=parsed.getOrDefault(emptyList())
    val choices=accounts.filter { !it.deleted && it.kind=="INVESTMENT" && it.currency=="CNY" }
    var accountId by remember { mutableStateOf("") };LaunchedEffect(choices) { if(choices.none { it.id==accountId }) accountId=choices.firstOrNull()?.id.orEmpty() }
    var quotes by remember { mutableStateOf<Map<String,Quote>>(emptyMap()) };var error by remember { mutableStateOf<String?>(null) };var busy by remember { mutableStateOf(false) }
    var importHoldings by remember { mutableStateOf(false) };var add by remember { mutableStateOf(false) };var newAccount by remember { mutableStateOf(false) };var manualSymbol by remember { mutableStateOf<String?>(null) };var price by remember { mutableStateOf("") };var date by remember { mutableStateOf(LocalDate.now().toString()) }
    val localQuotes=remember(manualDocs) { manualDocs.filter { !it.deleted }.mapNotNull { runCatching { json.decodeFromString<Quote>(it.payload) }.getOrNull() }.associateBy { it.symbol } }
    val selectedTrades=trades.filter { it.accountId==accountId }
    val selectedDividends=remember(dividendDocs,accountId) {runCatching {dividendDocs.filter {!it.deleted}.map {json.decodeFromString<InvestmentDividend>(it.payload)}.filter {it.accountId==accountId}}}
    var dividendManager by remember {mutableStateOf(false)};var dividendClosing by remember {mutableStateOf(false)};var dividendSymbol by remember {mutableStateOf<String?>(null)}
    val valuationDay=investmentValuationDay()
    val calculation=remember(selectedTrades,quotes,localQuotes,selectedDividends,valuationDay) { runCatching { Portfolio.positions(selectedTrades,localQuotes+quotes,selectedDividends.getOrThrow()) } }
    val positions=calculation.getOrDefault(emptyList())
    val repoDocs by c.db.syncDocumentDao().observe("investment_repo").collectAsState(initial=emptyList())
    val repoCount=remember(repoDocs,accountId) {repoDocs.count { !it.deleted && runCatching {json.decodeFromString<ReverseRepo>(it.payload).accountId==accountId}.getOrDefault(false) }}
    var chosenSection by remember(accountId) {mutableStateOf<InvestmentSection?>(null)}
    val section=chosenSection ?: InvestmentSection.entries.firstOrNull {kind ->
        if(kind==InvestmentSection.REPO) repoCount>0 else positions.any {InvestmentSections.kind(it.symbol)==kind}
    } ?: InvestmentSection.STOCK
    var requestJob by remember { mutableStateOf<Job?>(null) };var requestGeneration by remember { mutableIntStateOf(0) }
    fun fetch(force:Boolean) { if(selectedTrades.isEmpty() || (force && busy)) return
        val symbols=selectedTrades.map { "${it.market}:${it.instrumentCode}" }.distinct()
        val generation=++requestGeneration;requestJob?.cancel();busy=true;error=null
        requestJob=scope.launch {
        runCatching { repo.quotes(symbols,force) }
            .onSuccess { if(generation==requestGeneration) quotes=quotes+it.associateBy { it.symbol } }
            .onFailure { if(it !is CancellationException && generation==requestGeneration) error=it.message }
        if(generation==requestGeneration) busy=false
    } }
    LaunchedEffect(accountId,selectedTrades.map { it.id },valuationDay) { fetch(false) }
    val sections = InvestmentSection.entries.filter { kind ->
        kind != InvestmentSection.OTHER || positions.any { InvestmentSections.kind(it.symbol) == kind }
    }
    val displayed = section.takeIf { it in sections } ?: InvestmentSection.STOCK
    val reduced = LocalKapiReducedMotion.current
    DetailPage("投资持仓",onDone) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                if (choices.isNotEmpty()) AccountPickerField("投资账户", choices, accountId, compact = true) { accountId = it }
                else Text("我的投资账户", style = MaterialTheme.typography.titleMedium, color = Ink)
            }
            KapiIconAction(onClick = { newAccount = true }) {
                Icon(Icons.Filled.Add, "新增投资账户", tint = BrandDeep)
            }
        }
        Spacer(Modifier.height(10.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val split = maxWidth < 312.dp || LocalDensity.current.fontScale > 1.12f || sections.size > 4
            val rows = if (split) sections.chunked((sections.size + 1) / 2) else listOf(sections)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                rows.forEach { row ->
                    KapiSegments(row.map { it.title }, row.indexOf(displayed),
                        onSelect = { chosenSection = row[it] })
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        AnimatedContent(displayed, modifier = Modifier.weight(1f), transitionSpec = {
            val dir = if (targetState.ordinal > initialState.ordinal) 1 else -1
            val duration = if (reduced) 0 else 260
            ((fadeIn(tween(duration)) + slideInHorizontally(tween(duration)) { dir * it / 10 }) togetherWith
                (fadeOut(tween(if (reduced) 0 else 140)) + slideOutHorizontally(tween(duration)) { -dir * it / 14 }))
                .using(null)
        }, label = "investment-section") { shown ->
        val visiblePositions=positions.filter {InvestmentSections.kind(it.symbol)==shown}
        val visibleTrades=selectedTrades.filter {InvestmentSections.kind("${it.market}:${it.instrumentCode}")==shown}
        val summary=runCatching {InvestmentSections.summary(visiblePositions)}
        if (choices.isEmpty()) {
            FinanceEmpty("还没有投资账户", "点右上角的加号新增账户，再导入持仓或记录交易。")
        } else if (shown == InvestmentSection.REPO) {
            key(accountId) { ReverseRepoScreen(c,accountId,onDone,embedded=true) }
        } else key(accountId,shown) { LazyColumn(Modifier.fillMaxSize().testTag("positions"), verticalArrangement=Arrangement.spacedBy(12.dp)) {
            if (visiblePositions.isNotEmpty()) item {
                summary.getOrNull()?.let { total ->
                    FinancePanel(prominent = true, spacing = 10.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${shown.title}汇总", style=MaterialTheme.typography.titleMedium, color=Ink)
                                Text(if (LocalDensity.current.fontScale > 1.22f) "参考市值 · ${total.count} 项" else "参考市值 · ${total.count} 项持仓", style=MaterialTheme.typography.bodySmall, color=InkSoft)
                            }
                            AppTonalButton(enabled = !busy, onClick = { fetch(true) },
                                contentPadding = PaddingValues(horizontal=12.dp, vertical=8.dp)) {
                                Icon(Icons.Filled.Refresh, null, Modifier.size(17.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(when { busy -> "读取行情…"
                                    LocalDensity.current.fontScale > 1.22f -> "刷新行情"
                                    else -> "刷新每日行情" }, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        Text(investmentAmount(total.value),
                            style = MoneyLarge, color = Ink)
                        FinanceMetricPair(
                            first = { FinanceMetric("持仓成本", investmentAmount(total.cost)) },
                            second = { FinanceMetric("含分红总收益", investmentAmount(total.totalReturn), profitTint(total.totalReturn)) })
                        if (total.missing > 0) Text("${total.missing} 项缺少报价，暂不合计市值和盈亏", color=InkSoft)
                        ExpandableHelp("收益明细") {
                            total.unrealized?.let { FinanceMetric("价格盈亏", investmentAmount(it)) }
                            FinanceMetricPair(
                                first = { FinanceMetric("应收分红", investmentAmount(total.receivable)) },
                                second = { FinanceMetric("已到账分红", investmentAmount(total.paidDividends)) })
                            FinanceMetric("已实现收益（含已到账分红）", investmentAmount(total.realized))
                        }
                    }
                }
                summary.exceptionOrNull()?.let { Text("汇总需核对：${it.message}", color=ExpenseRed) }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FinanceMetricPair(first = {
                        AppPrimaryButton(enabled = !busy && accountId.isNotBlank(), onClick={add=true},
                            modifier = Modifier.fillMaxWidth()) { Text("记录交易") }
                    }, second = {
                        AppTonalButton(enabled = !busy && accountId.isNotBlank(), onClick={importHoldings=true},
                            modifier = Modifier.fillMaxWidth()) { Text("截图识别持仓") }
                    })
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween) {
                        if (selectedTrades.isNotEmpty() || selectedDividends.getOrDefault(emptyList()).isNotEmpty()) {
                            AppTextButton(enabled = accountId.isNotBlank(), onClick = {
                                dividendSymbol=null; dividendManager=true
                            }) { Text("分红管理") }
                        }
                        if (visibleTrades.isNotEmpty() && visiblePositions.isEmpty()) {
                            AppTextButton(enabled=!busy, onClick={fetch(true)}) { Text(if(busy) "读取行情…" else "刷新每日行情") }
                        }
                    }
                }
            }
            val calculationError=calculation.exceptionOrNull()?.message ?: parsed.exceptionOrNull()?.message
            if(error!=null || calculationError!=null) item { Text(error ?: calculationError.orEmpty(),color=ExpenseRed) }
            if (visiblePositions.isEmpty() && calculationError == null) item {
                val icon = when (shown) {
                    InvestmentSection.STOCK -> Icons.Filled.ShowChart
                    InvestmentSection.ETF -> Icons.Filled.PieChart
                    else -> Icons.Filled.AccountBalance
                }
                FinancePanel(spacing=8.dp) {
                    Icon(icon, null, Modifier.size(32.dp), tint = BrandDeep)
                    KapiSectionHeading("暂无${shown.title}持仓", "记录买入或导入持仓截图，查看成本与参考市值。")
                }
            }
            items(visiblePositions,key={it.symbol}) { p -> FinancePanel(spacing=12.dp) {
                FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(p.name, style=MaterialTheme.typography.titleMedium, color=Ink, modifier=Modifier.alignByBaseline())
                    Text(p.symbol, color=InkSoft, style=MaterialTheme.typography.bodySmall, modifier=Modifier.alignByBaseline())
                }
                FinanceMetricPair(
                    first = { FinanceMetric("参考市值", investmentAmount(p.valueMinor)) },
                    second = { FinanceMetric("持有份额 / 股数", p.quantity) })
                FinanceMetricPair(
                    first = { FinanceMetric("持仓成本", investmentAmount(p.costMinor)) },
                    second = { FinanceMetric("含分红总收益", investmentAmount(p.totalReturnMinor), profitTint(p.totalReturnMinor)) })
                if (p.receivableDividendMinor != 0L || p.paidDividendMinor != 0L)
                    Text("应收分红 ${investmentAmount(p.receivableDividendMinor)} · 已到账分红 ${investmentAmount(p.paidDividendMinor)}",
                        color=InkSoft, style=MaterialTheme.typography.bodySmall)
                if(p.dividendQuotePending)Text("行情日期早于除息日，等待除息后的报价再合计收益",color=ExpenseRed,style=MaterialTheme.typography.bodySmall)
                AppTextButton(onClick={dividendSymbol=p.symbol;dividendManager=true}){Text("登记 / 查看分红")}
                p.quote?.let { q -> Text("${q.date ?: "尚无日期"} · ${q.source}",style=MaterialTheme.typography.bodySmall,color=InkSoft);q.error?.let { Text(it,color=ExpenseRed,style=MaterialTheme.typography.bodySmall) } }
                ExpandableHelp("成本与收益明细") {
                    p.unrealizedMinor?.let {Text("价格盈亏 ${investmentAmount(it)}",color=InkSoft)}
                    Text("总收益包含价格盈亏、已实现收益和应收分红；已到账分红已包含在已实现收益中，不再另加。历史已含期初成本的分红不重复加总。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                    Text("已实现收益（含已到账分红） ${investmentAmount(p.realizedMinor)}",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                    HoldingScreenshotParser.average(p.costMinor,p.quantity)?.let { Text("平均持仓成本 ¥$it / 份或股",color=InkSoft,style=MaterialTheme.typography.bodySmall) }
                    selectedTrades.firstOrNull { it.action=="OPENING" && "${it.market}:${it.instrumentCode}"==p.symbol }?.let { opening -> Text("期初持仓 · ${opening.costNote.ifBlank { "成本经核对" }}；快照前的买卖、分红未还原。",style=MaterialTheme.typography.bodySmall,color=InkSoft) }
                    p.quote?.price?.let {Text("当前净值 / 收盘价 ¥$it",color=InkSoft,style=MaterialTheme.typography.bodySmall)}
                }
                AppTextButton(onClick={error=null;manualSymbol=p.symbol;price=p.quote?.price.orEmpty();date=p.quote?.date ?: LocalDate.now().toString()}) { Text("手动更新净值 / 收盘价") }
            } }
            item {
                Column {
                    Text("买卖本金只计资产变动，不计日常收支。", color=InkSoft, style=MaterialTheme.typography.bodySmall)
                    ExpandableHelp("行情与持仓说明") {
                        Text("打开时通过手机获取公开净值和收盘价，15 分钟内复用缓存。按市场和代码分组，ETF 联接基金归入场外基金。实际持有数量以你的记录为准。",
                            color=InkSoft, style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if(visibleTrades.isNotEmpty()) item { Text("${shown.title}交易记录",style=MaterialTheme.typography.titleMedium) }
            items(visibleTrades.sortedByDescending { it.occurredAt },key={it.id}) { t -> SettingsPanel {
                Text("${t.name} · ${if(t.action=="OPENING") "期初持仓" else TRADE_ACTIONS[t.action]}",style=MaterialTheme.typography.titleSmall)
                Text(if(t.action=="OPENING") "${t.quantity} 份/股 · 期初成本 ${investmentAmount(t.cashMinor)}（已含核对费用）" else "${t.quantity} 份/股 · ${investmentAmount(t.cashMinor)} · 手续费 ${investmentAmount(t.feeMinor)}",color=InkSoft)
                Text(Instant.ofEpochMilli(t.occurredAt).atZone(ZoneId.systemDefault()).toLocalDateTime().toString(),style=MaterialTheme.typography.bodySmall,color=InkSoft)
                AppTextButton(onClick={scope.launch { runCatching { repo.archive(t) }.onFailure { error=it.message } }}) { Text("撤销记录",color=ExpenseRed) }
            } }
        } }
        }
    }
    if(newAccount) AccountEditorScreen(c,null,initialKind="INVESTMENT") { newAccount=false }
    if(importHoldings) InvestmentHoldingImportScreen(c,accountId) { importHoldings=false }
    if(dividendManager) FullPageDialog(onDismiss={dividendClosing=true},closing=dividendClosing,onClosed={dividendManager=false;dividendClosing=false}) {DividendScreen(c,accountId,{dividendClosing=true},dividendSymbol)}
    if(add) InvestmentTradeEditor(repo,accountId,{add=false})
    manualSymbol?.let { symbol -> FormDialog(onDismissRequest={ manualSymbol=null },title={Text("更新报价")},text={Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
        FormField(price,{price=it},label={Text("每份净值 / 每股价格")},singleLine=true)
        FormField(date,{date=it},label={Text("实际报价日期 · 年-月-日")},singleLine=true)
        error?.let {Text(it,color=ExpenseRed)}
    }},confirmButton={DialogConfirmButton(onClick={scope.launch { runCatching { repo.manual(Quote(symbol,price,date,"手动报价")) }.onSuccess { quotes=quotes-symbol;manualSymbol=null }.onFailure { error=it.message } }}) {Text("保存")}},dismissButton={DialogDismissButton(onClick={manualSymbol=null}) {Text("取消")}}) }
}
internal fun investmentAmount(amount: Long?) =
    amount?.let {
        val yuan = java.math.BigDecimal.valueOf(it, 2)
        "¥ " + String.format(java.util.Locale.ROOT, "%,.2f", yuan)
    } ?: "待更新"

@Composable private fun profitTint(amount: Long?): Color = when {
    amount == null || amount == 0L -> InkSoft
    amount > 0L -> IncomeGreen
    else -> ExpenseRed
}

internal val TRADE_ACTIONS=linkedMapOf("BUY" to "买入","SELL" to "卖出","DIVIDEND" to "现金分红","SPLIT" to "份额拆分")
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun InvestmentTradeEditor(repo:InvestmentRepository,accountId:String,onClose:()->Unit) {
    var action by remember {mutableStateOf("BUY")};var market by remember {mutableStateOf("FUND")}
    var code by remember {mutableStateOf("")};var name by remember {mutableStateOf("")};var units by remember {mutableStateOf("")};var cash by remember {mutableStateOf("")};var fee by remember {mutableStateOf("0")}
    var date by remember {mutableStateOf(LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")))}
    var busy by remember {mutableStateOf(false)};var error by remember {mutableStateOf<String?>(null)};val scope=rememberCoroutineScope()
    FullPageDialog(onDismiss={if(!busy)onClose()}) {
        DetailPage("记录投资交易",{if(!busy)onClose()}) {
            Column(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp)) {item {SettingsPanel(spacing=12.dp) {
                    val actions = TRADE_ACTIONS.filterKeys { it != "DIVIDEND" }.toList()
                    KapiSegments(actions.map { it.second }, actions.indexOfFirst { it.first == action },
                        onSelect = { action = actions[it].first })
                    Text("交易市场", color = InkSoft, style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {listOf("FUND" to "基金","SH" to "沪市 / ETF","SZ" to "深市 / ETF").forEach {(key,label)->ChoiceChip(market==key,{market=key},{Text(label)})}}
                    FormField(code,{code=it},label={Text("六位代码")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    FormField(name,{name=it},label={Text("基金 / 股票名称")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    if(action!="DIVIDEND") FormField(units,{units=it},label={Text(if(action=="SPLIT") "增加的份额" else "实际确认份额 / 股数")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    if(action!="SPLIT") {FormField(cash,{cash=it},label={Text("成交金额 / 分红金额（不含手续费）")},singleLine=true,modifier=Modifier.fillMaxWidth());FormField(fee,{fee=it},label={Text("手续费（元）")},singleLine=true,modifier=Modifier.fillMaxWidth())}
                    FormField(date,{date=it},label={Text("实际交易时间 · 年-月-日 时:分:秒")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    Text("这里记录已完成的投资，不会向券商下单。买入本金、卖出回款和分红与日常收支分开。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                }} }
                error?.let {Text(it,color=ExpenseRed)}
                AppPrimaryButton(shape=MaterialTheme.shapes.medium,enabled=!busy && code.isNotBlank() && name.isNotBlank() &&
                    (action=="DIVIDEND" || units.isNotBlank()) && (action=="SPLIT" || (cash.isNotBlank() && fee.isNotBlank())),
                    onClick={if(busy) return@AppPrimaryButton;busy=true;error=null;scope.launch {runCatching {withContext(Dispatchers.IO) {
                    val minor=if(action=="SPLIT")0 else SmartBillParser.parseMoney(cash) ?: error("成交金额无效")
                    val f=if(action=="SPLIT")0 else SmartBillParser.parseMoney(fee) ?: error("手续费无效")
                    val at=SmartBillParser.parseTime(date,ZoneId.systemDefault()) ?: error("交易日期无效")
                    repo.save(InvestmentTrade(java.util.UUID.randomUUID().toString(),accountId,code.trim(),name.trim(),market,action=action,quantity=if(action=="DIVIDEND")"0" else units.trim(),cashMinor=minor,feeMinor=f,occurredAt=at))
                }}.onSuccess {onClose()}.onFailure {error=it.message};busy=false}},modifier=Modifier.fillMaxWidth().padding(top=10.dp).heightIn(min=48.dp)) {Text(if(busy)"保存中…" else "保存记录")}
            }
        }
    }
}
