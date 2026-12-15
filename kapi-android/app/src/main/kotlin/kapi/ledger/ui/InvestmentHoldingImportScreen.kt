package kapi.ledger.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Collections
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import kapi.core.investment.HoldingCostReview
import kapi.core.investment.HoldingScreenshotParser
import kapi.core.investment.InvestmentTrade
import kapi.core.investment.Portfolio
import kapi.core.investment.FundNameMatcher
import kapi.core.investment.ExchangeInstrumentMatcher
import kapi.core.investment.Quote
import kapi.ledger.investment.ExchangeInstrumentRepository
import kapi.core.io.Money
import kapi.core.io.SmartBillParser
import kapi.ledger.AppContainer
import kapi.ledger.investment.InvestmentRepository
import kapi.ledger.investment.FundCatalogRepository
import kapi.ledger.llm.OcrRecognizer
import kapi.ledger.llm.ScreenshotLoader
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** Local or explicitly configured cloud recognition; both require review before saving. */
@Composable internal fun InvestmentHoldingImportScreen(c:AppContainer,accountId:String,onClose:()->Unit) {
    val context=LocalContext.current;val scope=rememberCoroutineScope()
    var candidates by remember {mutableStateOf<List<HoldingScreenshotParser.Candidate>>(emptyList())}
    var repoRows by remember {mutableStateOf<List<kapi.core.investment.ReverseRepoParser.Candidate>>(emptyList())}
    var groups by remember {mutableStateOf<List<kapi.core.investment.HoldingBatch.Group>?>(null)}
    var failures by remember {mutableStateOf<List<Pair<Int,String>>>(emptyList())}
    var busy by remember {mutableStateOf(false)};var progress by remember {mutableStateOf("")}
    var error by remember {mutableStateOf<String?>(null)};var raw by remember {mutableStateOf("")}
    var selectedUris by remember {mutableStateOf<List<android.net.Uri>>(emptyList())}
    var askCloud by remember {mutableStateOf(false)};var settingsOpen by remember {mutableStateOf(false)}
    var chooseSource by remember {mutableStateOf(false)};var job by remember {mutableStateOf<Job?>(null)}
    var generation by remember {mutableStateOf(0)}
    val cloudOnly=c.llmStore.load().cloudOnlyScreenshots
    DisposableEffect(Unit) {onDispose {job?.cancel()}}
    fun recognize(uris:List<android.net.Uri>,cloud:Boolean=c.llmStore.load().cloudOnlyScreenshots) {
        if(uris.isEmpty())return
        if(uris.size>1 && !c.proStore.allows("holding_batch")) {error="多张截图批量导入需要 Pro，仍可单张识别";return}
        if(uris.size>kapi.core.investment.HoldingBatch.MAX_IMAGES) {error="每批最多选择10张截图";return}
        job?.cancel();generation++;val current=generation
        selectedUris=uris;busy=true;error=null;candidates=emptyList();repoRows=emptyList();groups=null;failures=emptyList();raw=""
        job=scope.launch {
            val sources=mutableListOf<kapi.core.investment.HoldingBatch.Source>()
            val rejected=mutableListOf<Pair<Int,String>>();val summaries=mutableListOf<String>()
            try {
                for((i,uri) in uris.withIndex()) {
                    progress="${if(cloud) "云端" else "端侧"}识别 ${i+1}/${uris.size} 张…"
                    try {
                        val rows=if(cloud) kapi.ledger.llm.ScreenshotRecognition.cloudHoldings(context,uri,c.llmStore.load(),c.llmClient) else {
                            val result=OcrRecognizer.recognizeHoldings(context,uri)
                            summaries+="截图${i+1}\n"+result.rowText().ifBlank {result.text}
                            val repos=kapi.core.investment.ReverseRepoParser.parse(result.ocr.lines.map {HoldingScreenshotParser.Line(it.text,it.left,it.top,it.right,it.bottom)})
                            if(repos.isNotEmpty()) {
                                if(uris.size==1) {c.proStore.requireFeature("repo_management");repoRows=repos;return@launch}
                                error("这是逆回购截图，请从逆回购入口单独导入")
                            }
                            result.holdingCandidates()
                        }
                        require(rows.isNotEmpty()) {"没有识别到持仓，请选择包含名称、实际数量和成本的当前持仓页"}
                        sources+=kapi.core.investment.HoldingBatch.Source(i+1,rows)
                    } catch(e:CancellationException) {throw e}
                    catch(e:Exception) {
                        kapi.ledger.diagnostics.DiagnosticLog.w("HoldingImport","holding_import stage=image_error index=${i+1} type=${e.javaClass.simpleName}")
                        rejected+=(i+1) to (e.message ?: "识别失败，请重新选择")
                    }
                }
                if(current!=generation)return@launch
                raw=summaries.joinToString("\n\n");failures=rejected
                if(sources.isEmpty()) {error=rejected.joinToString("\n") {"截图${it.first}：${it.second}"};return@launch}
                if(uris.size==1)candidates=sources.single().candidates
                else groups=kapi.core.investment.HoldingBatch.groups(sources)
            } catch(e:CancellationException) {if(current==generation)error="已取消识别，请重新选择截图";throw e}
            catch(e:Exception) {error=e.message ?: "截图识别失败，请重新选择"}
            finally {if(current==generation)busy=false}
        }
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) {uris->recognize(uris)}
    val filePicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {uris->recognize(uris)}
    if(repoRows.isNotEmpty()) {FullPageDialog(onDismiss=onClose) {ReverseRepoScreen(c,accountId,onClose,repoRows)};return}
    FullPageDialog(onDismiss={if(!busy)onClose()}) {
        val batch=groups
        if(batch!=null) HoldingBatchReview(batch,failures,onBack={groups=null;candidates=emptyList()},onConfirm={
            candidates=it;groups=null
        })
        else {
        val reduced = LocalKapiReducedMotion.current
        AnimatedContent(targetState=candidates.takeIf {it.isNotEmpty()}?.let {it to raw},contentKey={it!=null},label="holding-ocr-step",
            transitionSpec={if (reduced) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None else (fadeIn(tween(200))+slideInHorizontally(tween(260)){it/10}) togetherWith
                (fadeOut(tween(140))+slideOutHorizontally(tween(220)){-it/12})},modifier=Modifier.fillMaxSize()) {review->
            if(review==null) DetailPage("截图识别持仓",{if(!busy)onClose()}) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding=PaddingValues(bottom=16.dp),
                    verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    item { FinancePanel(prominent=true, spacing=14.dp) {
                        Column(Modifier.fillMaxWidth().padding(top=12.dp),
                            horizontalAlignment=Alignment.CenterHorizontally,
                            verticalArrangement=Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.size(74.dp), contentAlignment=Alignment.Center) {
                                Box(Modifier.size(58.dp).rotate(-13f).background(BrandDeep.copy(alpha=.17f),RoundedCornerShape(18.dp)))
                                Box(Modifier.offset(3.dp,2.dp).size(56.dp).background(
                                    Brush.linearGradient(listOf(BrandDeep.copy(alpha=.78f), BrandDeep)), RoundedCornerShape(17.dp)),
                                    contentAlignment=Alignment.Center) {
                                    Icon(Icons.Filled.Collections, null, Modifier.size(30.dp), tint=kapiVisual().surface)
                                }
                            }
                            Text("导入已有投资持仓", style=MaterialTheme.typography.titleLarge, color=Ink)
                            Text("股票、ETF 和场外基金 · 每批最多 10 张", color=InkSoft,
                                textAlign=TextAlign.Center, style=MaterialTheme.typography.bodyMedium)
                            Text(if(cloudOnly) "仅云端模式 · 截图将发送到你配置的 AI 接口" else "默认在本机逐张识别",
                                style=MaterialTheme.typography.labelMedium, textAlign=TextAlign.Center, color=BrandDeep)
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(),color=BrandDeep)
                        error?.let { Text(it,color=ExpenseRed) }
                        AppPrimaryButton(enabled=!busy,modifier=Modifier.fillMaxWidth(),onClick={
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }) { Text(if(busy) progress else "选择持仓截图（可多选）") }
                        if (busy) AppTextButton(onClick={job?.cancel()},modifier=Modifier.fillMaxWidth()) { Text("取消识别") }
                        else {
                            AppTonalButton(onClick={filePicker.launch(arrayOf("image/*"))}, modifier=Modifier.fillMaxWidth()) { Text("从文件选择") }
                            if(selectedUris.isNotEmpty()) AppTextButton(onClick={askCloud=true},modifier=Modifier.fillMaxWidth()) { Text("用云端重新识别") }
                        }
                    } }
                    item { FinancePanel(spacing=8.dp) {
                        Text("核对后保存", color=Ink, style=MaterialTheme.typography.titleMedium)
                        Text("每批最多保存 20 项资产。重叠截图不会累加持仓，信息不一致时由你确认。", color=InkSoft, style=MaterialTheme.typography.bodyMedium)
                        Text("期初持仓不扣现金，也不计入日常支出。", style=MaterialTheme.typography.bodySmall,color=InkSoft)
                    } }
                }
            } else HoldingScreenshotReview(c,accountId,review.first,review.second,onClose,onReselect={chooseSource=true},
                onSavingChanged={busy=it},onCloud={askCloud=true},cloudError=error)
        }
        }
    }
    if(askCloud) FormDialog(onDismissRequest={askCloud=false},title={Text("用云端识别 ${selectedUris.size} 张截图？")},text={
        Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text("会逐张发送到你配置的 AI 服务，可能产生调用费用。识别后重新核对重复与冲突，不会自动入库。")
            AppTextButton(onClick={askCloud=false;settingsOpen=true}) {Text("配置云端接口")}
        }
    },confirmButton={DialogConfirmButton(onClick={askCloud=false;if(c.llmStore.load().isConfigured)recognize(selectedUris,true) else settingsOpen=true}) {Text("发送截图并识别")}},
        dismissButton={DialogDismissButton(onClick={askCloud=false}) {Text("取消")}})
    if(settingsOpen)FullPageDialog(onDismiss={settingsOpen=false}) {LlmSettingsScreen(c.llmStore,c.llmClient,onDone={settingsOpen=false})}
    if(chooseSource)FormDialog(onDismissRequest={chooseSource=false},title={Text("重新选择本批截图")},text={
        Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            SettingsChoiceRow("从相册多选","替换本批未保存的识别结果",false,{chooseSource=false;picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))})
            SettingsChoiceRow("从文件多选","替换本批未保存的识别结果",false,{chooseSource=false;filePicker.launch(arrayOf("image/*"))})
        }
    },confirmButton={DialogDismissButton(onClick={chooseSource=false}) {Text("取消")}})
}

@Composable private fun HoldingBatchReview(groups:List<kapi.core.investment.HoldingBatch.Group>,failures:List<Pair<Int,String>>,onBack:()->Unit,onConfirm:(List<HoldingScreenshotParser.Candidate>)->Unit) {
    val choices=remember(groups) {mutableStateMapOf<Int,Int>()}
    var sameScope by remember(groups) {mutableStateOf(false)}
    var skipped by remember(groups) {mutableStateOf(false)};var error by remember(groups) {mutableStateOf<String?>(null)}
    DetailPage("核对批量截图",onBack) {
        Column(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                item {SettingsPanel(spacing=10.dp) {Text("重叠持仓只保留一份快照",style=MaterialTheme.typography.titleMedium);Text("不同账户或快照日期请分批导入。数量、成本或报价不同，选择采用哪一张；证券身份仍需在下一步核对。",color=InkSoft)
                    Row(verticalAlignment=Alignment.CenterVertically) {Checkbox(sameScope,{sameScope=it},modifier=Modifier.semantics {contentDescription="批量同一账户日期确认"});Text("已确认本批属于同一投资账户、同一快照日期")}
                }}
                if(failures.isNotEmpty())item {SettingsPanel(spacing=10.dp) {
                    Text("以下截图未导入",color=ExpenseRed)
                    failures.forEach {Text("截图${it.first}：${it.second}",style=MaterialTheme.typography.bodySmall)}
                    Row(verticalAlignment=Alignment.CenterVertically) {Checkbox(skipped,{skipped=it},modifier=Modifier.semantics {contentDescription="批量跳过失败截图"});Text("已核对失败图片，仅继续成功项目")}
                }}
                itemsIndexed(groups) {_,g->SettingsPanel(spacing=10.dp) {
                    Text(g.name.ifBlank {"名称待核对"},style=MaterialTheme.typography.titleMedium)
                    Text("来自截图${g.sources.joinToString("、")}",color=InkSoft)
                    if(!g.requiresChoice)Text(if(g.items.size>1) "一致的重叠持仓已合并" else "独立持仓，下一步核对")
                    else {
                        Text(if(g.nameOnly) "名称相同但身份未确定，请确认" else "同一代码的数据不一致，请选择一份快照",color=ExpenseRed)
                        g.items.forEachIndexed {i,item->val p=item.candidate
                            SettingsChoiceRow("采用截图${item.source}这一项",holdingBatchSummary(p),choices[g.id]==i,{choices[g.id]=i;error=null})
                        }
                        if(g.nameOnly)SettingsChoiceRow("这是不同资产，分别核对","下一步必须填写不同的代码和市场，同一资产不能重复保存",choices[g.id]==-1,{choices[g.id]=-1;error=null})
                    }
                }}
                error?.let {item {Text(it,color=ExpenseRed)}}
            }
            HoldingPageAction("继续核对持仓",sameScope && groups.all {!it.requiresChoice || choices.containsKey(it.id)} && (failures.isEmpty() || skipped)) {
                try {onConfirm(kapi.core.investment.HoldingBatch.resolve(groups,choices))}catch(e:Exception){error=e.message}
            }
        }
    }
}

private fun holdingBatchSummary(p:HoldingScreenshotParser.Candidate):String {
    val market=when(p.market) {"FUND"->"场外基金";"SH"->"沪市";"SZ"->"深市";else->"沪深待核对"}
    return "${p.name} · $market · 代码 ${p.code ?: "待补"}\n"+
        "实际 ${p.quantity ?: "待补"} · 可用 ${p.availableQuantity ?: "未显示"}\n"+
        "成本 ${p.costMinor?.let(Money::toYuan) ?: "待补"} · 现价 ${p.currentPrice ?: "未显示"}\n"+
        "市值 ${p.marketValueMinor?.let(Money::toYuan) ?: "未显示"} · 盈亏 ${p.holdingProfitMinor?.let(Money::toYuan) ?: "未显示"}"
}

internal data class HoldingReviewRow(
    val selected:Boolean=true,val name:String,val code:String,val quantity:String,val cost:String,
    val basis:String,val warnings:List<String>,val editedCost:Boolean=false,
    val identitySource:String="",
    val market:String="FUND",val quotePrice:String?=null,
    val costChoice:String="",val extraFee:String="",
)

@Composable internal fun HoldingScreenshotReview(
    c:AppContainer,accountId:String,candidates:List<HoldingScreenshotParser.Candidate>,raw:String,
    onClose:()->Unit,onReselect:()->Unit={},onSavingChanged:(Boolean)->Unit={},
    onCloud:(()->Unit)?=null,cloudError:String?=null,
) {
    val context=LocalContext.current
    val repo=remember(c) { InvestmentRepository(c) };val scope=rememberCoroutineScope()
    val focus=LocalFocusManager.current;val keyboard=LocalSoftwareKeyboardController.current
    fun finishInput() { focus.clearFocus();keyboard?.hide() }
    val rows=remember(candidates) { mutableStateListOf<HoldingReviewRow>().apply { addAll(candidates.map {
        HoldingReviewRow(selected=it.importable,name=it.name,code=it.code.orEmpty(),quantity=it.quantity.orEmpty(),
            costChoice=if(it.market!="FUND" && HoldingCostReview.needsReview(it.costMinor,it.marketValueMinor,it.holdingProfitMinor)) "" else HoldingCostReview.KEEP,
            cost=it.costMinor?.let(Money::toYuan).orEmpty(),basis=it.costBasis,warnings=it.warnings,market=it.market,quotePrice=it.currentPrice)
    }) } }
    var day by remember { mutableStateOf(LocalDate.now().toString()) }
    var confirmed by remember { mutableStateOf(false) }
    var askSave by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) };var error by remember { mutableStateOf<String?>(null) }
    var showRaw by remember { mutableStateOf(false) }
    var catalog by remember { mutableStateOf<FundNameMatcher.Catalog?>(null) }
    var matching by remember {mutableStateOf(false)}
    var matchError by remember {mutableStateOf<String?>(null)}
    val matches=remember(candidates) {mutableStateListOf<FundNameMatcher.Result?>().apply {addAll(candidates.map {null})}}
    var chooser by remember {mutableStateOf<Int?>(null)}
    var chosen by remember {mutableStateOf<FundNameMatcher.Entry?>(null)}
    val exchangeMatches=remember(candidates) {mutableStateListOf<ExchangeInstrumentMatcher.Result?>().apply {addAll(candidates.map {null})}}
    var exchangeChooser by remember {mutableStateOf<Int?>(null)}
    var exchangeChosen by remember {mutableStateOf<ExchangeInstrumentMatcher.Entry?>(null)}
    fun update(index:Int,row:HoldingReviewRow) { rows[index]=row;confirmed=false;error=null }
    fun applyIdentity(index:Int,fund:FundNameMatcher.Entry,source:String) {
        update(index,rows[index].copy(name=fund.name,code=fund.code,identitySource=source,
            warnings=rows[index].warnings.filterNot {it.contains("六位代码") || it.contains("基金名称被截断") || it.contains("名称需核对")}))
    }
    fun applyExchange(index:Int,entry:ExchangeInstrumentMatcher.Entry,source:String) {
        update(index,rows[index].copy(name=entry.name,code=entry.code,market=entry.market,identitySource=source,
            warnings=rows[index].warnings.filterNot {it.contains("六位代码")}))
    }
    fun resolve(refresh:Boolean=false,index:Int?=null) {
        scope.launch {
            matching=true;matchError=null
            val snapshot=rows.toList()
            try {
                val data=if(snapshot.any {it.market=="FUND"}) {
                    if(refresh) FundCatalogRepository.refresh(context) else FundCatalogRepository.load(context)
                } else null
                val results=withContext(Dispatchers.Default) {
                    val matcher=data?.let {FundNameMatcher(it.entries)}
                    snapshot.mapIndexed {i,row -> if((index==null || index==i) && row.market=="FUND") matcher?.match(row.name,row.code.takeIf {it.isNotBlank()}) else null}
                }
                catalog=data
                results.forEachIndexed {i,result ->
                    if(result!=null && rows.getOrNull(i)?.name==snapshot[i].name && rows.getOrNull(i)?.code==snapshot[i].code) {
                        matches[i]=result
                        result.automatic?.let {applyIdentity(i,it,"完整名称唯一匹配")}
                        if(index==i && result.automatic==null && result.choices.isNotEmpty()) {chosen=null;chooser=i}
                    }
                }
                snapshot.forEachIndexed {i,row ->
                    if(row.market!="FUND" && row.selected && (index==null || index==i)) {
                        val result=ExchangeInstrumentRepository.match(row.name,row.code.takeIf {it.isNotBlank()})
                        if(rows.getOrNull(i)?.name==row.name && rows[i].code==row.code) {
                            exchangeMatches[i]=result
                            result.automatic?.let {applyExchange(i,it,"证券完整名称唯一匹配")}
                            if(result.automatic==null && index==i && result.choices.isNotEmpty()) {exchangeChooser=i;exchangeChosen=null}
                        }
                    }
                }
            } catch(e:CancellationException) {throw e}
            catch(e:Exception) {matchError=e.message ?: "名称库暂不可用，可手动填写代码"}
            finally {matching=false}
        }
    }
    LaunchedEffect(candidates) {confirmed=false;askSave=false;resolve()}
    fun editIdentity(index:Int,row:HoldingReviewRow,nameChanged:Boolean) {
        matches[index]=null;exchangeMatches[index]=null
        val changed=if(nameChanged && rows[index].identitySource in setOf("完整名称唯一匹配","已确认名称库候选","证券完整名称唯一匹配","已确认证券候选"))
            row.copy(code="",identitySource="") else row.copy(identitySource="用户填写，请核对")
        update(index,changed.copy(quotePrice=null,market=if(changed.market!="FUND") ExchangeInstrumentMatcher.codeMarket(changed.code) ?: "EXCHANGE" else "FUND"))
    }
    fun reviewed():List<InvestmentTrade> {
        val at=SmartBillParser.parseTime(day,ZoneId.systemDefault()) ?: error("快照日期无效，请填写年-月-日")
        require(at<=System.currentTimeMillis()) { "快照日期不能在未来" }
        return rows.mapIndexedNotNull { index,row ->
            if(!row.selected) return@mapIndexedNotNull null
            val baseCost=SmartBillParser.parseMoney(row.cost) ?: error("${row.name.ifBlank { "基金" }} 的成本无效，请填写元金额")
            val result=if(row.market=="FUND") null else HoldingCostReview.resolve(baseCost,candidates[index].marketValueMinor,candidates[index].holdingProfitMinor,
                row.costChoice,if(row.extraFee.isBlank()) 0 else SmartBillParser.parseMoney(row.extraFee) ?: error("请填写已核实的费用"),
                if(row.editedCost) "用户核对并填写成本；截图原始成本 ¥${candidates[index].costMinor?.let(Money::toYuan) ?: "未识别"}；${row.basis}" else row.basis)
            val cost=result?.costMinor ?: baseCost
            require(row.market=="FUND" || ExchangeInstrumentMatcher.codeMarket(row.code.trim())==row.market) {"请为 ${row.name} 核对证券代码及沪市/深市"}
            InvestmentTrade(UUID.randomUUID().toString(),accountId,row.code.trim(),row.name.trim(),row.market,
                action="OPENING",quantity=row.quantity.trim(),cashMinor=cost,occurredAt=at,
                costNote=result?.note ?: if(row.editedCost) "用户核对并填写成本" else row.basis).also(Portfolio::validate)
        }.also {
            require(it.isNotEmpty()) {"请选择至少一项持仓"}
            require(it.size<=kapi.core.investment.HoldingBatch.MAX_ASSETS) {"每批最多保存20项资产，请取消部分勾选后分批导入"}
            require(it.map {t->"${t.market}:${t.instrumentCode}"}.distinct().size==it.size) {"所选持仓的代码重复，请取消重复项目的勾选；数量与成本不会相加"}
        }
    }
    DetailPage("核对持仓识别",{if(!busy) onClose()}) {
        Column(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(bottom=16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                item { SettingsPanel(spacing=10.dp) {
                    Text("识别到 ${rows.size} 项投资记录",style=MaterialTheme.typography.titleMedium)
                    Text("平均成本是当前持仓总成本除以份额，不代表第一次买入价格。请逐项核对。",style=MaterialTheme.typography.bodyMedium,color=InkSoft)
                    Text(if(matching) "匹配名称与代码…" else if(rows.any {it.market!="FUND"}) "股票与场内 ETF 使用沪深证券代码；仅向公开名称服务查询证券名称或代码，不发送截图、股数和金额。" else catalog?.let {"天天基金名称库 · ${it.updatedAt} · 本机匹配"} ?: "名称库准备中",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                    Text(if(rows.any {it.market!="FUND"}) "完整证券名称唯一匹配后填入市场与代码；简称、近似名称和除权除息前缀需要选择候选确认。" else "完整名称唯一匹配会填入代码；近似名称、截断名称和份额类别不明时，请选择候选确认。",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                    AppTextButton(enabled=!busy && !matching,onClick={finishInput();resolve(refresh=true)}) {Text(if(rows.any {it.market!="FUND"}) "重新匹配证券代码" else "更新基金名称库")}
                    matchError?.let {Text(it,color=ExpenseRed,style=MaterialTheme.typography.bodySmall)}
                    FormField(day,{day=it;confirmed=false},label={Text("持仓快照日期")},supportingText={Text("年-月-日，以截图对应的日期为准")},singleLine=true,enabled=!busy)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        AppTextButton(enabled=!busy,onClick={finishInput();onReselect()}) { Text("重新选择截图") }
                        AppTextButton(enabled=!busy,onClick={finishInput();showRaw=true}) { Text("查看识别原文") }
                    }
                    onCloud?.let {AppTextButton(enabled=!busy,onClick={finishInput();it()}) {Text(if(c.llmStore.load().cloudOnlyScreenshots) "用云端重新识别" else "端侧不清楚？用云端重新识别")}}
                    cloudError?.let {Text(it,color=ExpenseRed,style=MaterialTheme.typography.bodySmall)}
                } }
                itemsIndexed(rows) { index,row -> SettingsPanel(spacing=10.dp) {
                    Row(verticalAlignment=Alignment.CenterVertically) { Text(if(row.market=="FUND") "基金 ${index+1}" else "证券 ${index+1}",modifier=Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                        Checkbox(checked=row.selected,onCheckedChange={update(index,row.copy(selected=it))},enabled=!busy,modifier=Modifier.semantics { contentDescription="选择${if(row.market=="FUND") "基金" else "证券"} ${index+1}" }) }
                    FormField(row.name,{editIdentity(index,row.copy(name=it),true)},label={Text(if(row.market=="FUND") "基金名称" else "证券名称")},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth())
                    if(row.identitySource.isNotBlank()) Text("名称代码：${row.identitySource}",color=BrandDeep,style=MaterialTheme.typography.bodySmall)
                    else matches[index]?.let {Text(it.message,color=InkSoft,style=MaterialTheme.typography.bodySmall)}
                    AppTextButton(enabled=!busy && !matching,onClick={finishInput();resolve(index=index)},modifier=Modifier.semantics {contentDescription="匹配${if(row.market=="FUND") "基金" else "证券"} ${index+1}"}) {Text("按名称匹配代码")}
                    if(row.market!="FUND") {
                        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                            listOf("SH" to "沪市","SZ" to "深市").forEach {(market,label)->
                                ChoiceChip(selected=row.market==market,onClick={update(index,row.copy(market=market))},label={Text(label)},enabled=!busy)
                            }
                        }
                        exchangeMatches[index]?.takeIf {it.automatic==null && row.identitySource!="已确认证券候选"}?.let {result ->
                            Text(if(result.choices.isEmpty()) "没有可靠证券候选，请手动填写代码及市场" else "证券简称可能不完整，请选择候选确认",color=InkSoft)
                            if(result.choices.isNotEmpty()) AppTextButton(enabled=!busy,onClick={exchangeChooser=index;exchangeChosen=null}) {Text("确认证券候选")}
                        }
                        candidates[index].availableQuantity?.let {Text("截图可用 $it，实际持仓 ${candidates[index].quantity.orEmpty()}，采用实际持仓",color=InkSoft,style=MaterialTheme.typography.bodySmall)}
                        row.quotePrice?.let {Text("截图现价 ¥$it，按核对日期保存为参考报价；刷新后以公开收盘价为准",color=InkSoft,style=MaterialTheme.typography.bodySmall)}
                    }
                    candidates[index].marketValueMinor?.let { Text("截图持仓市值 ¥${Money.toYuan(it)}",style=MaterialTheme.typography.bodyMedium,color=InkSoft) }
                    candidates[index].holdingProfitMinor?.let { Text("${if(row.market=="FUND") "截图持有收益" else "券商显示盈亏（供核对）"} ¥${Money.toYuan(it)}",style=MaterialTheme.typography.bodyMedium,color=InkSoft) }
                    FormField(row.code,{editIdentity(index,row.copy(code=it),false)},label={Text(if(row.market=="FUND") "六位基金代码" else "六位证券代码")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth())
                    FormField(row.quantity,{update(index,row.copy(quantity=it,costChoice="",extraFee=""))},label={Text(if(row.market=="FUND") "实际持有份额" else "实际持仓股数 / 份额")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth().semantics {contentDescription="持仓数量 ${index+1}"})
                    FormField(row.cost,{update(index,row.copy(cost=it,editedCost=true,costChoice="",extraFee=""))},label={Text("持仓总成本（元）")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth().semantics {contentDescription="持仓成本 ${index+1}"})
                    val minor=SmartBillParser.parseMoney(row.cost)
                    HoldingScreenshotParser.average(minor,row.quantity)?.let { Text("填写成本对应均价 ¥$it / 份（未另加费用）",style=MaterialTheme.typography.titleSmall,color=BrandDeep) }
                    Text(if(row.editedCost) "成本依据：用户修改，请核对" else "成本依据：${row.basis}",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                    if(row.market!="FUND") {
                        Text("手续费与成本口径核对",style=MaterialTheme.typography.titleSmall)
                        val broker=HoldingCostReview.impliedCost(candidates[index].marketValueMinor,candidates[index].holdingProfitMinor)
                        if(broker!=null && minor!=null) {
                            Text("市值减券商盈亏得到成本 ¥${Money.toYuan(broker)}，与当前填写成本相差 ¥${Money.toYuan(broker-minor)}。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                        }
                        Text("差额可能包含舍入、已实现收益、分红或费用，不能仅凭差额认定手续费。请选择成本口径；已包含的费用不要再加。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                        SettingsChoiceRow("保留当前填写成本","含已计入成本的费用；也可先手动修正上方成本",row.costChoice==HoldingCostReview.KEEP,{update(index,row.copy(costChoice=HoldingCostReview.KEEP,extraFee=""))})
                        if(broker!=null && c.proStore.allows("investment_review")) SettingsChoiceRow("采用券商盈亏口径","总成本 ¥${Money.toYuan(broker)}，差额已含，不再另加费用",row.costChoice==HoldingCostReview.BROKER,{update(index,row.copy(cost=if(row.cost.isBlank()) Money.toYuan(broker) else row.cost,editedCost=row.editedCost || row.cost.isBlank(),costChoice=HoldingCostReview.BROKER,extraFee=""))})
                        if(row.costChoice==HoldingCostReview.KEEP && c.proStore.allows("investment_review")) FormField(row.extraFee,{update(index,row.copy(extraFee=it))},label={Text("另加已核实且未计入的费用（元，可留空）")},supportingText={Text("只在期初成本中加入一次，不生成支出，不扣现金。")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth())
                        val reviewed=runCatching {HoldingCostReview.resolve(requireNotNull(minor),candidates[index].marketValueMinor,candidates[index].holdingProfitMinor,row.costChoice,
                            if(row.extraFee.isBlank()) 0 else requireNotNull(SmartBillParser.parseMoney(row.extraFee)),row.basis)}.getOrNull()
                        if(reviewed!=null) Text("保存后的期初总成本 ¥${Money.toYuan(reviewed.costMinor)}（费用已含）",color=BrandDeep,style=MaterialTheme.typography.titleSmall)
                        else Text("请完成成本口径与费用核对后保存。",color=ExpenseRed,style=MaterialTheme.typography.bodySmall)
                    }
                    row.warnings.forEach { Text(it,color=InkSoft,style=MaterialTheme.typography.bodySmall) }
                    if(row.cost=="0" || minor==0L) Text("成本为零，请确认是否确实无成本取得。",color=ExpenseRed)
                } }
                item { Row(verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(confirmed,{confirmed=it},enabled=!busy,modifier=Modifier.semantics { contentDescription="已核对持仓信息" })
                    Text("我已核对名称、代码、份额、成本与费用，理解这是持仓快照。",color=InkSoft,style=MaterialTheme.typography.bodyMedium,modifier=Modifier.weight(1f))
                } }
                error?.let { item { Text(it,color=ExpenseRed) } }
            }
            val complete=runCatching { reviewed() }.isSuccess
            val duplicateCodes=rows.filter {it.selected && it.code.matches(Regex("\\d{6}"))}.groupBy {it.market+":"+it.code}.values.any {it.size>1}
            if(duplicateCodes)Text("所选持仓代码重复，请取消重复项目的勾选；不会累加数量。",color=ExpenseRed)
            if(!complete && rows.any {it.selected}) Text("请补齐所选资产的代码、市场、份额和成本后保存。",style=MaterialTheme.typography.bodySmall,color=InkSoft)
            HoldingPageAction(if(busy) "保存中…" else "保存期初持仓",!busy && !matching && confirmed && complete) {
                try { reviewed();finishInput();askSave=true;error=null } catch(e:Exception) { error=e.message }
            }
        }
    }
    chooser?.let {index ->
        FormDialog(onDismissRequest={chooser=null;chosen=null},title={Text("确认基金名称与代码")},text={
            Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text("识别名称：${rows[index].name}")
                Text("请核对完整名称和 A/C 等份额类别。这里只更新名称与代码，份额和成本仍需核对。")
                matches[index]?.choices?.forEach {choice ->
                    SettingsChoiceRow(choice.fund.name,"${choice.fund.code} · ${choice.fund.type}",chosen?.code==choice.fund.code,{chosen=choice.fund})
                }
            }
        },confirmButton={DialogConfirmButton(enabled=chosen!=null,onClick={
            chosen?.let {applyIdentity(index,it,"已确认名称库候选")};chooser=null;chosen=null
        }) {Text("使用该基金")}},dismissButton={DialogDismissButton(onClick={chooser=null;chosen=null}) {Text("取消")}})
    }
    if(showRaw) FormDialog(onDismissRequest={showRaw=false},title={Text("截图识别原文")},text={Text(raw)},
        confirmButton={DialogConfirmButton(onClick={showRaw=false}) { Text("关闭") }})
    exchangeChooser?.let {index -> FormDialog(onDismissRequest={exchangeChooser=null},title={Text("确认证券名称与代码")},text={
        Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text("截图名称：${rows[index].name}。简称、除权除息前缀和近似名称需要你核对。")
            exchangeMatches[index]?.choices?.forEach {entry ->SettingsChoiceRow(entry.name,"${entry.code} · ${if(entry.market=="SH") "沪市" else "深市"}",exchangeChosen==entry,{exchangeChosen=entry})}
        }
    },confirmButton={DialogConfirmButton(enabled=exchangeChosen!=null,onClick={exchangeChosen?.let {applyExchange(index,it,"已确认证券候选")};exchangeChooser=null}) {Text("使用该证券")}},dismissButton={DialogDismissButton(onClick={exchangeChooser=null}) {Text("取消")}}) }
    if(askSave) FormDialog(onDismissRequest={askSave=false},title={Text("保存已核对的持仓？")},text={Text("保存 ${rows.count { it.selected }} 项资产的期初份额和成本，不扣减现金，不计入日常支出。已有相同代码的投资记录会拦截，防止重复增加持仓。")},
        confirmButton={DialogConfirmButton(onClick={askSave=false;busy=true;onSavingChanged(true);scope.launch {
            try {
                val trades=reviewed();val selected=rows.filter {it.selected}
                val prices=trades.mapIndexedNotNull {i,t ->selected[i].quotePrice?.let {price ->Quote("${t.market}:${t.instrumentCode}",price,day,"截图报价（用户核对）",System.currentTimeMillis())}}
                repo.importHoldings(trades,prices);onClose()
            }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) { error=e.message ?: "保存失败，请重试" }
            finally { busy=false;onSavingChanged(false) }
        }}) { Text("确认保存") }},dismissButton={DialogDismissButton(onClick={askSave=false}) { Text("取消") }})
}

/** Settings editors share the same fixed action height, corner radius and press feedback. */
@Composable private fun HoldingPageAction(label:String,enabled:Boolean,onClick:()->Unit) {
    AppPrimaryButton(onClick=onClick,enabled=enabled,shape=MaterialTheme.shapes.medium,
        modifier=Modifier.fillMaxWidth().padding(top=10.dp).heightIn(min=48.dp)) { Text(label) }
}
