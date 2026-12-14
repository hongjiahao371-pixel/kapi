package kapi.ledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.*
import kapi.ledger.AppContainer
import kapi.ledger.investment.DividendRepository
import kapi.core.investment.*
import kapi.core.io.Money
import kapi.core.io.SmartBillParser
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.serialization.json.Json
import java.time.*
import java.time.format.DateTimeFormatter

@Composable internal fun investmentValuationDay():String {
    var day by remember {mutableStateOf(Dividends.today())}
    LifecycleResumeEffect(Unit) {day=Dividends.today();onPauseOrDispose {}}
    LaunchedEffect(day) {
        val next=LocalDate.parse(day).plusDays(1).atStartOfDay(Dividends.zone).toInstant().toEpochMilli()
        delay((next-System.currentTimeMillis()).coerceAtLeast(1000));day=Dividends.today()
    }
    return day
}
private fun dividendTime(at:Long)=Instant.ofEpochMilli(at).atZone(Dividends.zone).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
@Composable internal fun DividendScreen(c:AppContainer,accountId:String,onClose:()->Unit,initialSymbol:String?=null) {
    val documents by c.db.syncDocumentDao().observe("investment_dividend").collectAsState(initial=emptyList())
    val tradeDocs by c.db.syncDocumentDao().observe("investment_trade").collectAsState(initial=emptyList())
    val json=remember {Json {ignoreUnknownKeys=true}}
    val parsed=remember(documents) {runCatching {documents.filter {!it.deleted}.map {json.decodeFromString<InvestmentDividend>(it.payload).also(Dividends::validate)}}}
    val rows=parsed.getOrDefault(emptyList()).filter {it.accountId==accountId}
    val trades=remember(tradeDocs,accountId) {tradeDocs.filter {!it.deleted}.mapNotNull {runCatching {json.decodeFromString<InvestmentTrade>(it.payload)}.getOrNull()}.filter {it.accountId==accountId}}
    val scope=rememberCoroutineScope();val repo=remember(c){DividendRepository(c)}
    var editing by remember {mutableStateOf<InvestmentDividend?>(null)};var editor by remember {mutableStateOf(false)};var closing by remember {mutableStateOf(false)}
    var receiving by remember {mutableStateOf<InvestmentDividend?>(null)};var deleting by remember {mutableStateOf<InvestmentDividend?>(null)}
    var net by remember {mutableStateOf("")};var at by remember {mutableStateOf("")};var busy by remember {mutableStateOf(false)};var error by remember {mutableStateOf<String?>(null)}
    val uri=LocalUriHandler.current
    var refresh by remember {mutableStateOf<DividendRepository.AnnouncementRefresh?>(null)}
    var checking by remember {mutableStateOf(false)};var suggestion by remember {mutableStateOf<DividendMatch?>(null)}
    suspend fun fetchAnnouncements() {checking=true;runCatching {repo.refreshAnnouncements(accountId)}.onSuccess {refresh=it;error=null}.onFailure {error=it.message};checking=false}
    LaunchedEffect(accountId) {if(c.proStore.allows("dividend_announcements")) fetchAnnouncements()}
    val valuationDay=investmentValuationDay()
    val now=remember(valuationDay,documents){System.currentTimeMillis()}
    DetailPage("分红管理",onClose) {
        LazyColumn(verticalArrangement=Arrangement.spacedBy(12.dp)) {
            item {SettingsPanel(spacing=10.dp) {
                Text("登记 → 除息应收 → 到账",style=MaterialTheme.typography.titleMedium)
                Text("登记份额经核对后，除息日开始计入应收；到账时应收转为已到账分红，含分红总收益只计一次。",color=InkSoft)
                Text("不生成日常收入，不修改现金余额。到账后若现金校准早于到账时间，请核对剩余现金。",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                Text("Pro 可按持仓代码检查公开分红资料，免费版可手动登记。明确的场内 ETF 现金分红自动登记；税额、分红方式或权益份额待核对时，请先确认。不会自动确认到账。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                AppSecondaryButton(enabled=!checking,onClick={scope.launch {fetchAnnouncements()}}){Text(if(checking) "正在查询分红公告…" else "刷新分红公告")}
                refresh?.let {Text("已检查 ${it.checked} 只 · 自动登记 ${it.added} 笔 · 待核对 ${it.reviews.size} 笔",color=InkSoft,style=MaterialTheme.typography.bodySmall)}
                AppPrimaryButton(enabled=trades.isNotEmpty() && !checking,onClick={editing=null;suggestion=null;editor=true}){Text("新增分红计划")}
            }}
            (error ?: parsed.exceptionOrNull()?.message)?.let {item {Text(it,color=ExpenseRed)}}
            refresh?.issues?.forEach {issue->item {Text(issue,color=InkSoft,style=MaterialTheme.typography.bodySmall)}}
            items(refresh?.reviews.orEmpty().filter {m->m.existingId!=null || rows.none {it.symbol==m.announcement.symbol && it.exDate==m.announcement.exDate}},key={"review|"+it.announcement.key}) {m->SettingsPanel(spacing=8.dp) {
                val a=m.announcement
                Text("${a.name} · 公告待核对",style=MaterialTheme.typography.titleMedium)
                Text("${a.symbol} · 登记 ${a.recordDate} · 除息 ${a.exDate}",color=InkSoft)
                Text("公告每份 / 每股 ¥${a.perUnit}"+(a.paymentDate?.let {" · 预计到账 $it"} ?: ""),color=InkSoft)
                Text(m.reasons.joinToString("；"),color=InkSoft,style=MaterialTheme.typography.bodySmall)
                AppTextButton(onClick={runCatching {uri.openUri(a.sourceUrl)}}){Text("查看公开来源")}
                if(m.draft!=null || m.existingId!=null)AppSecondaryButton(enabled=!checking,onClick={editing=rows.firstOrNull {it.id==m.existingId}?.let {old->old.copy(recordDate=a.recordDate,exDate=a.exDate,paymentDate=a.paymentDate,announcementSource=a.source,announcementUrl=a.sourceUrl,announcementPerUnit=a.perUnit,entitlementConfirmed=old.entitlementConfirmed && old.recordDate==a.recordDate)};suggestion=m;editor=true}) {Text(if(m.existingId!=null) "核对原分红" else "核对并登记")}
            }}
            if(rows.isEmpty())item {SettingsPanel {Text("暂无分红计划")}}
            items(rows.sortedByDescending {it.exDate},key={it.id}) {d->SettingsPanel(spacing=8.dp) {
                Text("${d.name} · ${Dividends.status(d,now)}",style=MaterialTheme.typography.titleMedium)
                Text("${d.symbol} · 登记份额 ${d.entitledQuantity}",color=InkSoft)
                Text("登记日 ${d.recordDate} · 除息日 ${d.exDate}",color=InkSoft)
                d.paymentDate?.let {Text("预计到账 $it",color=InkSoft)}
                Text(if(d.receivedAt==null) "预计净分红 ¥${Money.toYuan(d.expectedNetMinor)}" else "已到账净分红 ¥${Money.toYuan(d.actualNetMinor!!)}",color=BrandDeep)
                d.receivedAt?.let {Text("到账 ${dividendTime(it)}",color=InkSoft)}
                d.announcementSource?.let {Text("来源：$it · 每份 / 每股 ¥${d.announcementPerUnit.orEmpty()}",color=InkSoft,style=MaterialTheme.typography.bodySmall)}
                if(d.includedInOpening)Text("已含在期初成本中，不再增加本笔投资收益",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                if(d.legacyTradeId!=null)Text("已关联原现金分红，只计一次",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    AppTextButton(enabled=!busy,onClick={editing=d;suggestion=null;editor=true}){Text(if(d.entitlementConfirmed) "修改分红" else "核对登记份额")}
                    if(d.receivedAt==null && d.entitlementConfirmed)AppTextButton(enabled=!busy && d.exDate<=Dividends.today(),onClick={receiving=d;net=Money.toYuan(d.expectedNetMinor);at=dividendTime(System.currentTimeMillis());error=null}){Text("确认分红到账")}
                    AppTextButton(enabled=!busy,onClick={deleting=d}){Text("删除计划",color=ExpenseRed)}
                }
            }}
        }
    }
    if(editor)FullPageDialog(onDismiss={closing=true},closing=closing,onClosed={editor=false;closing=false;editing=null}) {
        DividendEditor(c,accountId,trades,editing,initialSymbol,suggestion){
            closing=true
        }
    }
    receiving?.let {d->FormDialog(onDismissRequest={if(!busy)receiving=null},title={Text("核对分红到账")},text={Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text("应收将转为实际净分红，不重复增加收益，不往现金余额再加一笔。若已记过现金分红，请在修改分红中关联原记录。",color=InkSoft)
        FormField(net,{net=it},label={Text("实际净分红（元）")},singleLine=true,modifier=Modifier.semantics {contentDescription="分红实际净额"})
        FormField(at,{at=it},label={Text("实际到账时间 · 北京时间")},singleLine=true,modifier=Modifier.semantics {contentDescription="分红到账时间"})
        error?.let {Text(it,color=ExpenseRed)}
    }},confirmButton={DialogConfirmButton(enabled=!busy,onClick={busy=true;scope.launch {runCatching {repo.receive(d.id,SmartBillParser.parseMoney(net) ?: error("净分红金额无效"),SmartBillParser.parseTime(at,Dividends.zone) ?: error("到账时间无效"))}.onSuccess {receiving=null;error=null}.onFailure {error=it.message};busy=false}}){Text("确认到账")}},dismissButton={DialogDismissButton(enabled=!busy,onClick={receiving=null}){Text("取消")}})}
    deleting?.let {d->FormDialog(onDismissRequest={deleting=null},title={Text("删除这笔分红计划？")},text={Text("该笔应收和分红收益将移除。关联的原现金分红及账户现金余额保持原样。")},confirmButton={DialogConfirmButton(enabled=!busy,onClick={busy=true;scope.launch {runCatching {repo.remove(d)}.onSuccess {deleting=null}.onFailure {error=it.message};busy=false}}){Text("确认删除")}},dismissButton={DialogDismissButton(onClick={deleting=null}){Text("取消")}})}
}

@Composable private fun DividendEditor(c:AppContainer,accountId:String,trades:List<InvestmentTrade>,old:InvestmentDividend?,initialSymbol:String?,suggestion:DividendMatch?,onClose:()->Unit) {
    val seed=old ?: suggestion?.draft
    val choices=remember(trades){trades.distinctBy {"${it.market}:${it.instrumentCode}"}}
    var symbol by remember {mutableStateOf(seed?.symbol ?: initialSymbol ?: choices.firstOrNull()?.let {"${it.market}:${it.instrumentCode}"}.orEmpty())}
    val security=choices.firstOrNull {"${it.market}:${it.instrumentCode}"==symbol}
    var picking by remember {mutableStateOf(false)};var linking by remember {mutableStateOf(false)}
    var record by remember {mutableStateOf(seed?.recordDate ?: Dividends.today())};var ex by remember {mutableStateOf(seed?.exDate ?: Dividends.today())};var payment by remember {mutableStateOf(seed?.paymentDate.orEmpty())}
    var quantity by remember {mutableStateOf(seed?.entitledQuantity ?: "")};var expected by remember {mutableStateOf(seed?.expectedNetMinor?.let(Money::toYuan).orEmpty())};var unit by remember {mutableStateOf(seed?.announcementPerUnit.orEmpty())}
    var confirmed by remember {mutableStateOf(old?.entitlementConfirmed ?: false)};var included by remember {mutableStateOf(old?.includedInOpening ?: false)}
    var legacy by remember {mutableStateOf(old?.legacyTradeId)};var actual by remember {mutableStateOf(old?.actualNetMinor?.let(Money::toYuan).orEmpty())};var received by remember {mutableStateOf(old?.receivedAt?.let(::dividendTime).orEmpty())}
    var busy by remember {mutableStateOf(false)};var error by remember {mutableStateOf<String?>(null)};val scope=rememberCoroutineScope()
    val legacyChoices=trades.filter {it.action=="DIVIDEND" && "${it.market}:${it.instrumentCode}"==symbol}
    DetailPage(if(old==null) "登记分红计划" else "修改分红",{if(!busy)onClose()}) {
        Column(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                item {SettingsPanel(spacing=10.dp) {
                    AppSecondaryButton(enabled=old==null,onClick={picking=true}){Text(security?.name ?: "选择分红证券")}
                    Text(symbol,color=InkSoft)
                    Text("按已公布的方案填写日期和预计净分红。未来计划可先保存，登记日后再核对并锁定份额。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                    suggestion?.let {Text("来源：${it.announcement.source}；"+it.reasons.joinToString("；"),color=InkSoft,style=MaterialTheme.typography.bodySmall)}
                    FormField(record,{record=it;confirmed=false},label={Text("权益登记日 · 年-月-日")},singleLine=true,modifier=Modifier.semantics {contentDescription="分红登记日"})
                    FormField(ex,{ex=it},label={Text("除息日 · 年-月-日")},singleLine=true,modifier=Modifier.semantics {contentDescription="分红除息日"})
                    FormField(payment,{payment=it},label={Text("预计到账日（可选）")},singleLine=true)
                    FormField(quantity,{quantity=it;confirmed=false},label={Text("登记日享有分红的份额 / 股数")},singleLine=true,modifier=Modifier.semantics {contentDescription="分红登记份额"})
                    AppTextButton(onClick={runCatching {Dividends.estimateQuantity(trades.filter {"${it.market}:${it.instrumentCode}"==symbol},record)}.onSuccess {quantity=it;confirmed=false}.onFailure {error=it.message}}){Text("按登记日记录估算份额")}
                    FormField(unit,{unit=it},label={Text("每份 / 每股净分红（可选，用于计算）")},singleLine=true)
                    if(unit.isNotBlank())AppTextButton(onClick={runCatching {java.math.BigDecimal(quantity).multiply(java.math.BigDecimal(unit)).movePointRight(2).setScale(0,java.math.RoundingMode.HALF_UP).longValueExact()}.onSuccess {expected=Money.toYuan(it)}.onFailure {error="请核对份额和每份净分红"}}){Text("计算预计净分红")}
                    FormField(expected,{expected=it},label={Text("预计净分红总额（元）")},singleLine=true,modifier=Modifier.semantics {contentDescription="分红预计净额"})
                    Row {Checkbox(confirmed,{confirmed=it},modifier=Modifier.semantics {contentDescription="分红份额已核对"});Text("登记日份额已核对并锁定",modifier=Modifier.weight(1f))}
                    Row {Checkbox(included,{included=it},enabled=legacy==null);Text("本笔历史分红已体现在期初成本中，不再增加收益",modifier=Modifier.weight(1f),color=InkSoft)}
                    if(legacyChoices.isNotEmpty())AppTextButton(onClick={linking=true}){Text(if(legacy==null) "关联已有现金分红（避免重复）" else "已关联原现金分红 · 更换")}
                    if(old?.receivedAt!=null || legacy!=null) {
                        FormField(actual,{actual=it},enabled=legacy==null,label={Text("已到账实际净分红（元）")},singleLine=true,modifier=Modifier.semantics {contentDescription="分红已到账净额"})
                        FormField(received,{received=it},enabled=legacy==null,label={Text("实际到账时间 · 北京时间")},singleLine=true)
                    }
                }}
                error?.let {item {Text(it,color=ExpenseRed)}}
            }
            AppPrimaryButton(enabled=!busy && security!=null,modifier=Modifier.fillMaxWidth().padding(vertical=10.dp),onClick={busy=true;scope.launch {runCatching {
                val s=security ?: error("请选择证券")
                val d=InvestmentDividend(old?.id ?: "new",accountId,s.instrumentCode,s.name,s.market,record.trim(),ex.trim(),payment.trim().ifBlank {null},quantity.trim(),SmartBillParser.parseMoney(expected) ?: error("预计净分红无效"),
                    if(old?.receivedAt!=null || legacy!=null) SmartBillParser.parseMoney(actual) ?: error("实际净分红无效") else null,
                    if(old?.receivedAt!=null || legacy!=null) SmartBillParser.parseTime(received,Dividends.zone) ?: error("到账时间无效") else null,legacy,included,confirmed,seed?.announcementSource,seed?.announcementUrl,seed?.announcementPerUnit)
                DividendRepository(c).save(if(old==null)d.copy(id=d.importId()) else d,creating=old==null)
            }.onSuccess {onClose()}.onFailure {error=it.message};busy=false}}){Text(if(busy) "保存中…" else "保存分红计划")}
        }
    }
    if(picking)FormDialog(onDismissRequest={picking=false},title={Text("选择分红证券")},text={LazyColumn(Modifier.heightIn(max=320.dp)) {items(choices,key={it.id}) {s->AppTextButton(onClick={symbol="${s.market}:${s.instrumentCode}";quantity="";confirmed=false;legacy=null;picking=false}){Text("${s.name} · ${s.instrumentCode}")}}}},confirmButton={DialogDismissButton(onClick={picking=false}){Text("取消")}})
    if(linking)FormDialog(onDismissRequest={linking=false},title={Text("关联已登记的现金分红")},text={LazyColumn(Modifier.heightIn(max=320.dp)) {
        item {AppTextButton(onClick={legacy=null;linking=false;if(old?.receivedAt==null){actual="";received=""}}){Text("不关联")}}
        items(legacyChoices,key={it.id}) {t->AppTextButton(onClick={legacy=t.id;actual=Money.toYuan(t.cashMinor-t.feeMinor);received=dividendTime(t.occurredAt);included=false;confirmed=true;linking=false}){Text("${dividendTime(t.occurredAt)} · ¥${Money.toYuan(t.cashMinor-t.feeMinor)}")}}
    }},confirmButton={DialogDismissButton(onClick={linking=false}){Text("取消")}})
}
