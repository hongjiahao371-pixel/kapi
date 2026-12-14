package kapi.ledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
    @Composable fun investmentHeader(current:InvestmentSection) {
        Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
            SettingsPanel(spacing=12.dp) {
                Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
                    Text("我的投资账户", style=MaterialTheme.typography.titleMedium, modifier=Modifier.weight(1f))
                    AppTextButton(onClick={newAccount=true}) { Text("新增投资账户") }
                }
                if(choices.isNotEmpty()) {
                    AccountPickerField("投资账户",choices,accountId) { accountId=it }
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        if(current!=InvestmentSection.REPO) AppPrimaryButton(enabled=!busy && accountId.isNotBlank(),onClick={add=true}) { Text("记录交易") }
                        if(current!=InvestmentSection.REPO) AppSecondaryButton(enabled=!busy && accountId.isNotBlank(),onClick={importHoldings=true}) { Text("截图识别持仓") }
                        if(current!=InvestmentSection.REPO) AppTextButton(enabled=accountId.isNotBlank() && (selectedTrades.isNotEmpty() || selectedDividends.getOrDefault(emptyList()).isNotEmpty()),onClick={dividendSymbol=null;dividendManager=true}){Text("分红管理")}
                    }
                }
                Text("买卖本金作为资产变动，独立于日常收支。",style=MaterialTheme.typography.bodySmall,color=InkSoft)
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                InvestmentSection.entries.filter {it!=InvestmentSection.OTHER || positions.any {p->InvestmentSections.kind(p.symbol)==it}}.forEach {kind->
                    ChoiceChip(current==kind,{chosenSection=kind},{Text(kind.title)})
                }
            }
        }
    }
    DetailPage("投资持仓",onDone) {
        AnimatedContent(section,transitionSpec={fadeIn(tween(180)) togetherWith fadeOut(tween(120))},label="investment-section") {shown->
        val visiblePositions=positions.filter {InvestmentSections.kind(it.symbol)==shown}
        val visibleTrades=selectedTrades.filter {InvestmentSections.kind("${it.market}:${it.instrumentCode}")==shown}
        val summary=runCatching {InvestmentSections.summary(visiblePositions)}
        if(shown==InvestmentSection.REPO) ReverseRepoScreen(c,accountId,onDone,embeddedHeader={investmentHeader(shown)})
        else key(shown) { LazyColumn(verticalArrangement=Arrangement.spacedBy(12.dp)) {
            item {investmentHeader(shown)}
            item {Column {
                if(visibleTrades.isNotEmpty()) AppTextButton(enabled=!busy,onClick={fetch(true)}) {Text(if(busy) "读取行情…" else "刷新每日行情")}
                ExpandableHelp("行情与持仓说明") {
                    Text("手机直接获取公开净值和收盘价，无需连接 NAS；打开页面时更新，15 分钟内复用缓存。按市场和代码分组，ETF 联接基金属于场外基金；无法确定的证券单列。",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                }
            }}
            if(visiblePositions.isNotEmpty()) item {SettingsPanel(spacing=8.dp) {
                Text("${shown.title}汇总",style=MaterialTheme.typography.titleMedium)
                summary.getOrNull()?.let {total->
                    Text(total.value?.let {"参考市值 ¥${Money.toYuan(it)}"} ?: "参考市值待更新",style=MaterialTheme.typography.headlineSmall)
                    Text("持仓成本 ¥${Money.toYuan(total.cost)} · ${total.count} 项持仓",color=InkSoft)
                    Text(total.totalReturn?.let {"含分红总收益 ¥${Money.toYuan(it)}"} ?: "含分红总收益待更新",color=total.totalReturn?.let {if(it>=0) IncomeGreen else ExpenseRed} ?: InkSoft)
                    total.unrealized?.let {Text("价格盈亏 ¥${Money.toYuan(it)}",color=InkSoft)}
                    Text("应收分红 ¥${Money.toYuan(total.receivable)} · 已到账分红 ¥${Money.toYuan(total.paidDividends)}",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                    Text("已实现收益（含已到账分红）¥${Money.toYuan(total.realized)}",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                    if(total.missing>0)Text("${total.missing} 项缺少报价，暂不合计市值和盈亏",color=InkSoft)
                }
                summary.exceptionOrNull()?.let {Text("汇总需核对：${it.message}",color=ExpenseRed)}
            }}
            val calculationError=calculation.exceptionOrNull()?.message ?: parsed.exceptionOrNull()?.message
            if(error!=null || calculationError!=null) item { Text(error ?: calculationError.orEmpty(),color=ExpenseRed) }
            if(visiblePositions.isEmpty()) item { SettingsPanel(spacing=8.dp) {
                Text("暂无${shown.title}持仓",style=MaterialTheme.typography.titleMedium,color=Ink)
                Text(if(choices.isEmpty()) "先新增投资账户，再记录买入或导入持仓截图。" else "记录买入或识别持仓截图，查看成本与参考市值。行情无法获知你实际买了多少。",style=MaterialTheme.typography.bodySmall,color=InkSoft)
            } }
            items(visiblePositions,key={it.symbol}) { p -> SettingsPanel(spacing=8.dp) {
                Text(p.name,style=MaterialTheme.typography.titleMedium,color=Ink)
                Text(p.symbol,color=InkSoft,style=MaterialTheme.typography.bodySmall)
                Text("参考市值",style=MaterialTheme.typography.labelMedium,color=InkSoft)
                Text(p.valueMinor?.let { "¥${Money.toYuan(it)}" } ?: "尚未获取",style=MaterialTheme.typography.headlineSmall,color=Ink)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("持有份额 / 股数",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                        Text(p.quantity,color=Ink,style=MaterialTheme.typography.bodyLarge)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("持仓成本",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                        Text("¥${Money.toYuan(p.costMinor)}",color=Ink,style=MaterialTheme.typography.bodyLarge)
                    }
                }
                Text(p.totalReturnMinor?.let {"含分红总收益 ¥${Money.toYuan(it)}"} ?: "含分红总收益待更新",color=p.totalReturnMinor?.let {if(it>=0) IncomeGreen else ExpenseRed} ?: InkSoft,style=MaterialTheme.typography.titleSmall)
                Text("应收分红 ¥${Money.toYuan(p.receivableDividendMinor)} · 已到账分红 ¥${Money.toYuan(p.paidDividendMinor)}",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                if(p.dividendQuotePending)Text("行情日期早于除息日，等待除息后的报价再合计收益",color=ExpenseRed,style=MaterialTheme.typography.bodySmall)
                AppTextButton(onClick={dividendSymbol=p.symbol;dividendManager=true}){Text("登记 / 查看分红")}
                p.quote?.let { q -> Text("${q.date ?: "尚无日期"} · ${q.source}",style=MaterialTheme.typography.bodySmall,color=InkSoft);q.error?.let { Text(it,color=ExpenseRed,style=MaterialTheme.typography.bodySmall) } }
                ExpandableHelp("成本与收益明细") {
                    p.unrealizedMinor?.let {Text("价格盈亏 ¥${Money.toYuan(it)}",color=InkSoft)}
                    Text("总收益包含价格盈亏、已实现收益和应收分红；已到账分红已包含在已实现收益中，不再另加。历史已含期初成本的分红不重复加总。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                    Text("已实现收益（含已到账分红） ¥${Money.toYuan(p.realizedMinor)}",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                    HoldingScreenshotParser.average(p.costMinor,p.quantity)?.let { Text("平均持仓成本 ¥$it / 份或股",color=InkSoft,style=MaterialTheme.typography.bodySmall) }
                    selectedTrades.firstOrNull { it.action=="OPENING" && "${it.market}:${it.instrumentCode}"==p.symbol }?.let { opening -> Text("期初持仓 · ${opening.costNote.ifBlank { "成本经核对" }}；快照前的买卖、分红未还原。",style=MaterialTheme.typography.bodySmall,color=InkSoft) }
                    p.quote?.price?.let {Text("当前净值 / 收盘价 ¥$it",color=InkSoft,style=MaterialTheme.typography.bodySmall)}
                }
                AppTextButton(onClick={error=null;manualSymbol=p.symbol;price=p.quote?.price.orEmpty();date=p.quote?.date ?: LocalDate.now().toString()}) { Text("手动更新净值 / 收盘价") }
            } }
            if(visibleTrades.isNotEmpty()) item { Text("${shown.title}交易记录",style=MaterialTheme.typography.titleMedium) }
            items(visibleTrades.sortedByDescending { it.occurredAt },key={it.id}) { t -> SettingsPanel {
                Text("${t.name} · ${if(t.action=="OPENING") "期初持仓" else TRADE_ACTIONS[t.action]}",style=MaterialTheme.typography.titleSmall)
                Text(if(t.action=="OPENING") "${t.quantity} 份/股 · 期初成本 ¥${Money.toYuan(t.cashMinor)}（已含核对费用）" else "${t.quantity} 份/股 · ¥${Money.toYuan(t.cashMinor)} · 手续费 ¥${Money.toYuan(t.feeMinor)}",color=InkSoft)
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
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {TRADE_ACTIONS.filterKeys {it!="DIVIDEND"}.forEach {(key,label)->ChoiceChip(action==key,{action=key},{Text(label)})}}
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
