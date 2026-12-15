package kapi.ledger.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import kapi.core.investment.*
import kapi.core.io.Money
import kapi.core.io.SmartBillParser
import kapi.ledger.AppContainer
import kapi.ledger.investment.ReverseRepoRepository
import kapi.ledger.llm.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.decodeFromString
import java.time.LocalDate

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun ReverseRepoScreen(c:AppContainer,accountId:String,onClose:()->Unit,
    initial:List<ReverseRepoParser.Candidate> = emptyList(), embedded:Boolean=false) {
    val repo=remember(c){ReverseRepoRepository(c)};val scope=rememberCoroutineScope();val ctx=LocalContext.current
    val docs by c.db.syncDocumentDao().observe("investment_repo").collectAsState(initial=emptyList())
    val parsed=remember(docs) {runCatching {docs.filter {!it.deleted}.map {Json.decodeFromString<ReverseRepo>(it.payload).also(ReverseRepos::validate)}.filter {it.accountId==accountId}}}
    val records=parsed.getOrDefault(emptyList())
    var rows by remember {mutableStateOf(initial)};var editing by remember {mutableStateOf<ReverseRepo?>(null)}
    var editor by remember {mutableStateOf(initial.isNotEmpty())};var error by remember {mutableStateOf<String?>(null)}
    var editorClosing by remember {mutableStateOf(false)}
    var busy by remember {mutableStateOf(false)};var uri by remember {mutableStateOf<android.net.Uri?>(null)}
    var removing by remember(accountId) { mutableStateOf<ReverseRepo?>(null) }
    var cloudAsk by remember {mutableStateOf(false)};var settling by remember {mutableStateOf<ReverseRepo?>(null)}
    var actual by remember {mutableStateOf("")};var settledDate by remember {mutableStateOf("")}
    fun read(image:android.net.Uri,cloud:Boolean) {busy=true;error=null;scope.launch {
        try {
            c.proStore.requireFeature("repo_management")
            rows=if(cloud) {
                val config=c.llmStore.load();require(config.isConfigured){"请先在大模型识别中配置接口、模型和 API Key"}
                val data=withContext(Dispatchers.IO){ScreenshotLoader.load(ctx,image,2400)}
                c.llmClient.recognizeReverseRepos(config,data.base64,data.mimeType)
            } else {
                val ocr=OcrRecognizer.recognizeHoldings(ctx,image).ocr
                ReverseRepoParser.parse(ocr.lines.map {HoldingScreenshotParser.Line(it.text,it.left,it.top,it.right,it.bottom)})
            }
            require(rows.isNotEmpty()) {"未读出逆回购单笔记录，请选包含品种、日期、本金和到期收益的清晰截图；也可手动填写或使用云端"}
            editing=null;editor=true
        }catch(e:CancellationException){throw e}catch(e:Exception){error=e.message}finally {busy=false}
    }}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {it?.let {image->uri=image;read(image,c.llmStore.load().cloudOnlyScreenshots)}}
    val content:@Composable ()->Unit = {
        LazyColumn(Modifier.testTag("reverseRepos"), verticalArrangement=Arrangement.spacedBy(12.dp)) {
            if (records.isNotEmpty()) item {
                val sum = ReverseRepos.summary(records)
                FinancePanel(prominent = true, spacing = 12.dp) {
                    Text("已确认到账收益", color = InkSoft, style = MaterialTheme.typography.labelMedium)
                    Text(investmentAmount(sum.confirmedInterest), color = Ink, style = MoneyLarge)
                    FinanceMetricPair(
                        first = { FinanceMetric("未确认本金", investmentAmount(sum.pendingPrincipal)) },
                        second = { FinanceMetric("预计收益", investmentAmount(sum.expectedInterest)) })
                    Text("到期待核对收益  ${investmentAmount(sum.maturedExpected)}", color = BrandDeep,
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
            item { SettingsPanel(spacing=10.dp) {
                Text("本金与收益分开记录",style=MaterialTheme.typography.titleMedium)
                Text("不计日常收支，不修改现金余额。到期后请核对实际到账金额。",color=InkSoft,style=MaterialTheme.typography.bodyMedium)
                Text(if(c.llmStore.load().cloudOnlyScreenshots) "仅云端模式，选图将发送到你配置的 AI 接口。" else "默认本机识别，看不清时可选择云端。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                AppPrimaryButton(modifier=Modifier.fillMaxWidth(),enabled=!busy,onClick={picker.launch(arrayOf("image/*"))}) {Text(if(busy) "识别中…" else "选择逆回购截图")}
                AppTonalButton(modifier=Modifier.fillMaxWidth(),enabled=!busy,onClick={rows=emptyList();editing=null;editor=true}){Text("手动新增逆回购")}
                uri?.let {image->AppTextButton(enabled=!busy,onClick={cloudAsk=true}) {Text("用云端重新识别")}}
            }}
            (error ?: parsed.exceptionOrNull()?.message)?.let {item {Text(it,color=ExpenseRed)}}
            items(records.sortedWith(compareByDescending<ReverseRepo>{it.tradeDate}.thenBy{it.id}),key={it.id}) {r->SettingsPanel(spacing=8.dp) {
                Text("${r.name} · ${ReverseRepos.status(r)}",style=MaterialTheme.typography.titleMedium)
                Text("本金 ${investmentAmount(r.principalMinor)} · 年化 ${r.ratePercent}%")
                Text("交易 ${r.tradeDate} · 可用 ${r.availableDate}",color=InkSoft)
                r.withdrawableDate?.let {Text("可取 $it",color=InkSoft)}
                Text(if(r.settledDate==null) "预计到期收益 ${investmentAmount(r.expectedInterestMinor)}" else "实际收益 ${investmentAmount(r.actualInterestMinor!!)} · ${r.settledDate}",color=BrandDeep)
                if(r.reference.isNotBlank())Text("流水标记：${r.reference}",color=InkSoft)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween) {
                    AppTextButton(enabled=!busy,onClick={editing=r;rows=emptyList();editor=true}){Text("修改记录")}
                    if(r.settledDate==null)AppTextButton(enabled=!busy && r.availableDate<=LocalDate.now().toString(),onClick={settling=r;actual=Money.toYuan(r.expectedInterestMinor);settledDate=r.availableDate;error=null}){Text("确认到期到账")}
                    AppTextButton(enabled=!busy,onClick={removing=r}){Text("删除",color=ExpenseRed)}
                }
            }}
        }
    }
    if(!embedded) DetailPage("逆回购记录",onClose) {content()} else content()
    removing?.let { target ->
        FormDialog(onDismissRequest={removing=null}, title={Text("删除逆回购记录？")},
            text={Text("${target.tradeDate} · ${target.name}\n本金 ${investmentAmount(target.principalMinor)}。删除后将重新汇总持仓与收益。")},
            confirmButton={DialogConfirmButton(onClick={
                removing=null
                if (!busy && target in records) {
                    busy=true
                    scope.launch {
                        try {repo.remove(target)}
                        catch (e:CancellationException) {throw e}
                        catch (e:Exception) {error=e.message}
                        finally {busy=false}
                    }
                } else error="记录已更新，请重新核对"
            }) { Text("确认删除") }},
            dismissButton={DialogDismissButton(onClick={removing=null}) {Text("取消")}})
    }
    if(cloudAsk) FormDialog(onDismissRequest={cloudAsk=false},title={Text("发送截图到云端？")},text={Text("所选图片会发送到已配置的 AI 接口，可能产生调用费用；结果仍需核对后保存。")},confirmButton={DialogConfirmButton(onClick={cloudAsk=false;uri?.let {read(it,true)}}){Text("发送并识别")}},dismissButton={DialogDismissButton(onClick={cloudAsk=false}){Text("取消")}})
    if(editor)FullPageDialog(onDismiss={editorClosing=true},closing=editorClosing,onClosed={editor=false;editorClosing=false;rows=emptyList();editing=null}) {
        ReverseRepoEditor(c,accountId,rows,editing) {editorClosing=true}
    }
    settling?.let {r->FormDialog(onDismissRequest={if(!busy)settling=null},title={Text("核对到期到账")},text={Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text("仅更新这一笔投资记录，不新增收入账单，不再加一遍返还本金。请填写扣除费用后的实际收益。",color=InkSoft)
        FormField(actual,{actual=it},label={Text("实际净收益（元，可为负）")},singleLine=true)
        FormField(settledDate,{settledDate=it},label={Text("实际到账日 · 年-月-日")},singleLine=true)
        error?.let {Text(it,color=ExpenseRed)}
    }},confirmButton={DialogConfirmButton(enabled=!busy,onClick={busy=true;scope.launch {try {repo.settle(r.id,SmartBillParser.parseMoney(actual) ?: error("收益金额无效"),settledDate);settling=null;error=null}catch(e:Exception){error=e.message}finally{busy=false}}}){Text("确认到账")}},dismissButton={DialogDismissButton(enabled=!busy,onClick={settling=null}){Text("取消")}})}
}

internal data class RepoReviewRow(val selected:Boolean=true,val market:String="SZ",val term:String="1",val trade:String="",val available:String="",val withdraw:String="",val principal:String="",val rate:String="",val interest:String="",val reference:String="",val warnings:List<String> = emptyList())
@Composable internal fun ReverseRepoEditor(c:AppContainer,accountId:String,candidates:List<ReverseRepoParser.Candidate>,old:ReverseRepo?,onClose:()->Unit) {
    var screenshotDate by remember {mutableStateOf(LocalDate.now().toString())}
    val relativeDates=old==null && candidates.any {it.availableRelative!=null || it.withdrawableRelative!=null}
    val rows=remember {mutableStateListOf<RepoReviewRow>().apply {addAll(if(old!=null) listOf(RepoReviewRow(market=old.market,term=old.termDays.toString(),trade=old.tradeDate,available=old.availableDate,withdraw=old.withdrawableDate.orEmpty(),principal=Money.toYuan(old.principalMinor),rate=old.ratePercent,interest=Money.toYuan(old.expectedInterestMinor),reference=old.reference)) else candidates.map {original->val it=ReverseRepoParser.resolveDates(original,screenshotDate);RepoReviewRow(market=it.market,term=it.termDays.toString(),trade=it.tradeDate.orEmpty(),available=it.availableDate.orEmpty(),withdraw=it.withdrawableDate.orEmpty(),principal=it.principalMinor?.let(Money::toYuan).orEmpty(),rate=it.ratePercent.orEmpty(),interest=it.interestMinor?.let(Money::toYuan).orEmpty(),warnings=it.warnings)}.ifEmpty {listOf(RepoReviewRow())})}}
    var confirmed by remember {mutableStateOf(false)};var busy by remember {mutableStateOf(false)};var error by remember {mutableStateOf<String?>(null)};var ask by remember {mutableStateOf(false)};val scope=rememberCoroutineScope()
    var actualInput by remember {mutableStateOf(old?.actualInterestMinor?.let(Money::toYuan).orEmpty())}
    var settledInput by remember {mutableStateOf(old?.settledDate.orEmpty())}
    val focus=LocalFocusManager.current;val keyboard=LocalSoftwareKeyboardController.current
    fun update(i:Int,r:RepoReviewRow){rows[i]=r;confirmed=false}
    fun records():List<ReverseRepo> {
        if(relativeDates)ReverseRepos.date(screenshotDate)
        return rows.filter {it.selected}.map {r->
        val record=ReverseRepo(old?.id ?: "new",accountId,r.market,r.term.toIntOrNull() ?: error("期限无效"),r.trade.trim(),r.available.trim(),r.withdraw.trim().ifBlank {null},
            SmartBillParser.parseMoney(r.principal) ?: error("本金金额无效"),r.rate.trim(),SmartBillParser.parseMoney(r.interest) ?: error("到期收益无效"),
            if(old?.settledDate!=null) SmartBillParser.parseMoney(actualInput) ?: error("实际净收益无效") else null,
            if(old?.settledDate!=null) settledInput.trim() else null,r.reference.trim(),if(candidates.isEmpty()) "用户核对" else "券商截图到期收益，经用户核对")
        ReverseRepos.validate(record)
        record.copy(id=old?.id ?: record.importId())
    }.also {require(it.isNotEmpty()) {"请选择至少一笔"}}
    }
    DetailPage(if(old==null) "核对逆回购记录" else "修改逆回购",{if(!busy)onClose()}) {
        Column(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                item {SettingsPanel(spacing=10.dp) {
                    Text("${rows.size} 笔待核对记录",style=MaterialTheme.typography.titleMedium)
                    if(relativeDates) FormField(screenshotDate,{value->
                        screenshotDate=value;confirmed=false
                        candidates.forEachIndexed {index,candidate->
                            val resolved=ReverseRepoParser.resolveDates(candidate,value)
                            rows[index]=rows[index].copy(
                                available=if(candidate.availableRelative!=null)resolved.availableDate.orEmpty() else rows[index].available,
                                withdraw=if(candidate.withdrawableRelative!=null)resolved.withdrawableDate.orEmpty() else rows[index].withdraw,
                                warnings=resolved.warnings)
                        }
                    },label={Text("截图日期 · 相对日期换算基准")},supportingText={Text("明天、后天以截图当天为准；旧截图请修改此日期")},singleLine=true,enabled=!busy)

                    Text("按行保存，不导入月汇总。本金不是支出，预计到期收益也不是已到账收入。1 天期不等于实际计息 1 天，请保留券商显示的收益。",color=InkSoft)
                }}
                itemsIndexed(rows) {i,r->SettingsPanel(spacing=10.dp) {
                    Row {Text("记录 ${i+1}",modifier=Modifier.weight(1f));Checkbox(r.selected,{update(i,r.copy(selected=it))},enabled=!busy)}
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {listOf("SH" to "沪市","SZ" to "深市").forEach {(key,label)->ChoiceChip(r.market==key,{update(i,r.copy(market=key))},{Text(label)},enabled=!busy)}}
                    FormField(r.term,{update(i,r.copy(term=it))},label={Text("名义期限（天）")},singleLine=true)
                    FormField(r.trade,{update(i,r.copy(trade=it))},label={Text("交易日 · 年-月-日")},singleLine=true)
                    FormField(r.available,{update(i,r.copy(available=it))},label={Text("资金可用日 · 年-月-日")},singleLine=true)
                    FormField(r.withdraw,{update(i,r.copy(withdraw=it))},label={Text("可取日（可选，填绝对日期）")},singleLine=true)
                    FormField(r.principal,{update(i,r.copy(principal=it))},label={Text("本金（元）")},singleLine=true)
                    FormField(r.rate,{update(i,r.copy(rate=it))},label={Text("年化利率（%）")},singleLine=true)
                    FormField(r.interest,{update(i,r.copy(interest=it))},label={Text("券商显示的到期收益（元）")},singleLine=true)
                    FormField(r.reference,{update(i,r.copy(reference=it))},label={Text("流水标记（可选，同日同额多笔用于区分）")},singleLine=true)
                    r.warnings.forEach {Text(it,color=InkSoft,style=MaterialTheme.typography.bodySmall)}
                }}
                if(old?.settledDate!=null) item {SettingsPanel(spacing=10.dp) {
                    FormField(actualInput,{actualInput=it;confirmed=false},label={Text("已到账实际净收益（元）")},singleLine=true)
                    FormField(settledInput,{settledInput=it;confirmed=false},label={Text("实际到账日 · 年-月-日")},singleLine=true)
                }}
                item {Row {Checkbox(confirmed,{confirmed=it},enabled=!busy,modifier=Modifier.semantics {contentDescription="逆回购核对确认"});Text("已逐笔核对本金、日期、利率和到期收益；不修改账户现金余额。",modifier=Modifier.weight(1f),color=InkSoft)}}
                error?.let {item {Text(it,color=ExpenseRed)}}
            }
            AppPrimaryButton(modifier=Modifier.fillMaxWidth().padding(vertical=12.dp),enabled=confirmed && !busy,onClick={try {records();focus.clearFocus();keyboard?.hide();ask=true;error=null}catch(e:Exception){error=e.message}}){Text(if(busy) "保存中…" else "保存逆回购记录")}
        }
    }
    if(ask)FormDialog(onDismissRequest={if(!busy)ask=false},title={Text("保存已核对的逆回购？")},text={Text("重复记录会被拦截，任一行有误时整批不写入。本金不会记成支出，到账收益不会重复入账。")},confirmButton={DialogConfirmButton(enabled=!busy,onClick={busy=true;scope.launch {try {ReverseRepoRepository(c).save(records(),importing=old==null);onClose()}catch(e:Exception){error=e.message;ask=false}finally{busy=false}}}){Text("确认保存")}},dismissButton={DialogDismissButton(enabled=!busy,onClick={ask=false}){Text("取消")}})
}
