@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package kapi.ledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kapi.core.io.SmartBillParser
import kapi.core.io.Money
import kapi.core.io.AiImportAnalysis
import kapi.ledger.container
import kapi.ledger.llm.ImportAiService
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kapi.ledger.data.LedgerImportExport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ImportPreviewScreen(initial: LedgerImportExport.Preview, transfer: LedgerImportExport, deviceId:String, onClose:()->Unit, onComplete:(String)->Unit) {
    var preview by remember(initial) { mutableStateOf(initial) }
    var selected by remember(initial) { mutableStateOf(preview.candidates.indices.filter { preview.candidates[it].match==LedgerImportExport.Match.NEW }.toSet()) }
    var fallback by remember { mutableStateOf("") }
    var unmatched by remember { mutableStateOf(false) }
    var preserveCategories by remember { mutableStateOf(initial.parsed?.table?.source?.let(SmartBillParser::allowsCategoryPreservation)==true) }
    var acknowledgeOmissions by remember(preview.parsed?.issues) {mutableStateOf(false)}
    var busy by remember { mutableStateOf(false) }; var error by remember { mutableStateOf<String?>(null) }
    var confirmSelectAll by remember { mutableStateOf(false) }
    var fieldAiConsent by remember {mutableStateOf(false)}
    var mappingOpen by remember { mutableStateOf(initial.candidates.isEmpty() && initial.parsed!=null) }; val scope=rememberCoroutineScope()
    var mapping by remember { mutableStateOf(initial.parsed?.table?.mapping.orEmpty()) }
    val container=LocalContext.current.container
    var config by remember {mutableStateOf(container.llmStore.load())}
    var aiMode by remember {mutableStateOf(false)}
    var aiSettingsOpen by remember {mutableStateOf(false)}
    var aiReviewOpen by remember {mutableStateOf(false)}
    var advice by remember {mutableStateOf<Map<Int,AiImportAnalysis.Suggestion>>(emptyMap())}
    var attempted by remember {mutableStateOf<Set<Int>>(emptySet())}
    var progress by remember {mutableStateOf(0 to 0)}
    var aiStatus by remember {mutableStateOf<String?>(null)}
    var aiJob by remember {mutableStateOf<Job?>(null)}
    var localPreview by remember(initial) {mutableStateOf(initial)}
    var repairOpen by remember {mutableStateOf(false)}
    var categoryMappingOpen by remember {mutableStateOf(false)}
    var importCategories by remember {mutableStateOf<List<kapi.ledger.data.CategoryEntity>>(emptyList())}
    var rememberMappings by remember {mutableStateOf(true)}
    val previewListState=androidx.compose.foundation.lazy.rememberLazyListState()
    DisposableEffect(Unit) {onDispose {aiJob?.cancel()}}
    val eligible=preview.candidates.indices.filter {i -> i in selected && i !in attempted && preview.candidates[i].categoryId==null &&
        preview.candidates[i].row.toAccount==null && preview.candidates[i].match in setOf(LedgerImportExport.Match.NEW,LedgerImportExport.Match.SUSPECTED)}
    LaunchedEffect(preview.ledgerId) {importCategories=withContext(Dispatchers.IO){container.db.categoryDao().allForPush().filter{!it.deleted && it.ledgerId==preview.ledgerId}}}
    fun close() {if(aiJob?.isActive==true) {aiJob?.cancel();onClose()} else if(!busy) onClose()}
    FullPageDialog(onDismiss={close()}) {
        DetailPage("核对导入", { close() }) {
            Column(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.weight(1f),state=previewListState,verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    item {
                        SettingsPanel {
                            Text(preview.parsed?.sourceName ?: "归账备份",style=MaterialTheme.typography.titleMedium)
                            val incomes=preview.candidates.filter { it.row.direction=="INCOME" && it.row.toAccount==null }.sumOf { it.row.amountMinor }
                            val expenses=preview.candidates.filter { it.row.direction=="EXPENSE" && it.row.toAccount==null }.sumOf { it.row.amountMinor }
                            Text("识别 ${preview.candidates.size} 笔 · 已选 ${selected.size} 笔",color=InkSoft)
                            preview.parsed?.let {Text("原文件 ${kapi.core.io.ImportReview.sourceRecords(it)} 条记录 · 已手工修正 ${preview.repairedRows.size} 行",style=MaterialTheme.typography.bodySmall,color=InkSoft)}
                            Text("重复 ${preview.candidates.count { it.match==LedgerImportExport.Match.DUPLICATE }} 笔 · 疑似重复 ${preview.candidates.count { it.match==LedgerImportExport.Match.SUSPECTED }} 笔 · 已删除可恢复 ${preview.candidates.count { it.match==LedgerImportExport.Match.DELETED }} 笔",color=InkSoft)
                            Text("识别支出 ¥${Money.toYuan(expenses)} · 收入 ¥${Money.toYuan(incomes)}",color=InkSoft)
                            val selectedTotals=kapi.core.io.ImportReview.totals(preview.candidates.map {if(it.match==LedgerImportExport.Match.DELETED) it.existing?.row ?: it.row else it.row},selected)
                            Text("本次所选支出 ¥${Money.toYuan(selectedTotals.second)} · 收入 ¥${Money.toYuan(selectedTotals.first)}",color=BrandDeep)
                            Text("先本地识别，确认后才写入当前账本。疑似重复默认不勾选。",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                            if(preview.parsed?.table?.source==kapi.core.io.BankPdfTable.SOURCE) Text("银行明细未提供商户，请核对分类并选择实际银行卡账户。与微信、支付宝相近的支付记录需核对是否同一笔。",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                            if(preview.candidates.any {it.match==LedgerImportExport.Match.DELETED}) Text("勾选已删除账单会恢复原记录，保留原账户、分类和修改；不会再建一笔。",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                            preview.parsed?.let { p ->
                                p.checks.forEach {Text(it,style=MaterialTheme.typography.bodySmall,color=InkSoft)}
                                Text(kapi.core.io.ImportIntelligence.profile(p.table),style=MaterialTheme.typography.bodySmall,color=InkSoft)
                                Text("未付款 ${p.unpaid} · 中性交易 ${p.neutral} · 文件内重复 ${p.duplicates} · 待修正 ${p.issues.size}",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                                p.table.sheetReports.forEach {s ->Text("「${s.name}」${s.records} 行 · ${s.status}",style=MaterialTheme.typography.bodySmall,color=InkSoft)}
                                AppTextButton(onClick={ mappingOpen=!mappingOpen }) { Text(if(mappingOpen) "收起字段匹配" else "调整字段匹配") }
                            }
                        }
                    }
                    item {
                        SettingsPanel(spacing=10.dp) {
                            Text("导入分析",style=MaterialTheme.typography.titleMedium)
                            AppTextButton(enabled=!busy && selected.isNotEmpty(),onClick={scope.launch {
                                busy=true;error=null
                                try {importCategories=withContext(Dispatchers.IO) {transfer.importCategories()};categoryMappingOpen=true}
                                catch(e:Exception) {error=e.message}
                                finally {busy=false}
                            }}) {Text("批量映射分类")}
                            Row {Checkbox(rememberMappings,{rememberMappings=it},enabled=!busy);Text(if(container.proStore.allows("import_templates")) "成功入库后记住分类与字段匹配" else "记住分类匹配（保存字段模板需要 Pro）",Modifier.padding(top=10.dp))}
                            SettingsChoiceRow("本地匹配","离线使用商户规则和历史分类，默认开启",!aiMode,onClick={
                                if(!busy || aiJob?.isActive==true) {aiJob?.cancel();aiMode=false;preview=localPreview;advice=emptyMap();attempted=emptySet();aiStatus=null}
                            })
                            SettingsChoiceRow("AI 辅助分类","为尚未匹配的账单提供分类建议，由你核对采用",aiMode,onClick={if(!busy) aiMode=true})
                            if(aiMode) {
                                Text("沿用云端识别设置；仅在点击分析后，将所选待匹配账单的商户、交易内容和原分类发送给你配置的 AI 服务。可能产生服务商调用费用。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                                Text(if(config.isConfigured) "模型：${config.model} · ${runCatching {java.net.URI(config.baseUrl).host}.getOrNull() ?: "已配置接口"}" else "还没有配置 AI 接口",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                                AppTextButton(enabled=!busy,onClick={aiSettingsOpen=true}) {Text(if(config.isConfigured) "修改 AI 配置" else "配置 AI 接口")}
                                if(aiJob?.isActive==true) {
                                    LinearProgressIndicator(modifier=Modifier.fillMaxWidth())
                                    Text("已分析 ${progress.first} / ${progress.second} 笔",color=InkSoft)
                                    AppTextButton(onClick={aiJob?.cancel();aiStatus="已取消 AI 分析，本地结果已保留"}) {Text("取消 AI 分析")}
                                } else {
                                    AppTextButton(enabled=!busy && config.isConfigured && eligible.isNotEmpty(),onClick={
                                        val input=eligible.associateWith {preview.candidates[it].row}
                                        busy=true;error=null;aiStatus=null
                                        aiJob=scope.launch {
                                            try {
                                                val plan=withContext(Dispatchers.IO) {AiImportAnalysis.plan(input,transfer.aiCategoryOptions())}
                                                val result=ImportAiService(container.llmClient).analyze(plan,config) {done,total->progress=done to total}
                                                advice=advice+result.suggestions.associateBy {it.index};attempted=attempted+result.attempted
                                                aiStatus="本次分析 ${result.attempted.size} 笔，提供 ${result.suggestions.size} 笔建议"+(if(plan.remainingRows>0) "；其余可继续分批分析" else "")+(result.error?.let {"。$it"} ?: "")
                                            } catch(e:CancellationException) {throw e}
                                            catch(_:Exception) {aiStatus="AI 分析未完成，本地结果已保留。请检查配置或重试。"}
                                            finally {busy=false}
                                        }
                                    }) {Text(if(attempted.isEmpty()) "开始 AI 分析（${eligible.size} 笔待匹配）" else "继续 AI 分析（${eligible.size} 笔待匹配）")}
                                    if(eligible.isEmpty() && advice.isEmpty()) Text("所选账单已匹配，或没有明确的 AI 建议；可以继续本地导入。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                                }
                                aiStatus?.let {Text(it,color=InkSoft,style=MaterialTheme.typography.bodySmall)}
                                if(advice.isNotEmpty()) AppTextButton(enabled=!busy,onClick={aiReviewOpen=true}) {Text("核对 AI 建议（${advice.size} 笔）")}
                                if(preview.approvedAiCategories.isNotEmpty()) Text("已采用 ${preview.approvedAiCategories.size} 笔 AI 分类，其余沿用本地匹配。",color=BrandDeep,style=MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    if(mappingOpen) item {
                        SettingsPanel {
                            val table=preview.parsed!!.table
                            Text("AI 可建议列匹配，金额和时间仍从原文件读取；采用后请重新预览。",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                            AppTextButton(enabled=!busy,onClick={fieldAiConsent=true}) {Text("AI 建议字段匹配")}
                            SmartBillParser.Field.entries.forEach { field ->
                                ImportColumnPicker(field.label,table.headers,mapping[field]) { index -> mapping=if(index==null) mapping-field else mapping+(field to index) }
                            }
                            AppTextButton(enabled=!busy,onClick={ scope.launch {
                                busy=true; error=null
                                runCatching { withContext(Dispatchers.IO) { transfer.preview(SmartBillParser.preview(table,mapping)).copy(fileName=preview.fileName) } }
                                    .onSuccess { preview=it.copy(fileName=preview.fileName,repairedRows=preview.repairedRows);localPreview=preview;selected=it.candidates.indices.filter {i->it.candidates[i].match==LedgerImportExport.Match.NEW}.toSet();advice=emptyMap();attempted=emptySet(); mappingOpen=false; unmatched=false }.onFailure { error=it.message }
                                busy=false
                            } }) { Text("重新识别并预览") }
                        }
                    }
                    if(preview.candidates.any { it.accountId==null && it.match in setOf(LedgerImportExport.Match.NEW,LedgerImportExport.Match.SUSPECTED) }) item {
                        SettingsPanel {
                            Text("未匹配的支付账户",style=MaterialTheme.typography.titleSmall)
                            val hints=preview.candidates.filter {it.accountId==null}.mapNotNull {it.row.account}.distinct().take(5)
                            hints.forEach {raw ->val names=kapi.core.io.ImportIntelligence.accountCandidates(raw,preview.accounts.map {it.name})
                                if(names.isNotEmpty()) Text("$raw · 候选：${names.joinToString("、")}（请核对选择）",color=InkSoft,style=MaterialTheme.typography.bodySmall)}
                            Text(preview.candidates.filter { it.accountId==null }.map { it.row.account ?: "文件未提供账户" }.distinct().joinToString("、"),color=InkSoft)
                            AccountPickerField("统一记入账户（请确认）",preview.accounts.filter { it.currency=="CNY" },fallback) { fallback=it }
                        }
                    }
                    if(preview.unresolvedCategories>0) item {
                        SettingsPanel {
                            if(preview.parsed?.table?.source?.let(SmartBillParser::allowsCategoryPreservation)==true) {
                                Row {Checkbox(preserveCategories,{preserveCategories=it;unmatched=false});Text(if(preview.approvedAiCategories.isEmpty()) "保留原分类，导入时创建缺少的分类" else "其余账单保留原分类，导入时创建缺少的分类",Modifier.padding(top=10.dp))}
                                Text("${preview.unresolvedCategories} 笔账单涉及 ${preview.missingCategoryCount} 种新分类；确认导入后才创建。",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                            }
                            if(!preserveCategories || preview.candidates.any {it.classification?.needsReview==true && it.categoryId==null}) Row { Checkbox(unmatched,{ unmatched=it }); Text("${preview.unresolvedCategories} 笔分类未匹配，允许保留为未分类",Modifier.padding(top=10.dp)) }
                        }
                    }
                    preview.parsed?.let { p -> if(p.issues.isNotEmpty()) item {
                        SettingsPanel {
                            Text("这些行不会导入",color=ExpenseRed)
                            p.issues.take(20).forEach { Text((if(it.row==0) "" else "数据第 ${it.row} 行：")+it.reason,style=MaterialTheme.typography.bodySmall,color=InkSoft) }
                            if(p.issues.size>20) Text("另有 ${p.issues.size-20} 行，可在修正页面查看全部",color=InkSoft)
                            AppTextButton(enabled=!busy,onClick={repairOpen=true}) {Text("修正错误行（${p.issues.size}）")}
                            Row {Checkbox(acknowledgeOmissions,{acknowledgeOmissions=it},modifier=Modifier.semantics {contentDescription="确认已核对未导入内容"});Text("已核对未导入的内容，仅导入所选账单",Modifier.padding(top=10.dp))}
                        }
                    } }
                    itemsIndexed(preview.candidates) { i,c ->
                        SettingsPanel {
                            Row {
                                Checkbox(i in selected,{ checked -> selected=if(checked) selected+i else selected-i },enabled=!busy && c.match!=LedgerImportExport.Match.DUPLICATE)
                                Column(Modifier.weight(1f)) {
                                    Text(c.row.merchant ?: c.row.category ?: c.row.note?.lineSequence()?.firstOrNull()?.take(48) ?: "账单",style=MaterialTheme.typography.titleSmall)
                                    Text((if(c.row.direction=="EXPENSE") "−" else "+")+"¥"+Money.toYuan(c.row.amountMinor),color=if(c.row.direction=="EXPENSE") ExpenseRed else IncomeGreen)
                                    Text(java.time.Instant.ofEpochMilli(c.row.occurredAt).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime().toString().replace('T',' '),style=MaterialTheme.typography.bodySmall,color=InkSoft)
                                    Text("${c.categoryName ?: c.row.category ?: "未分类"} · ${preview.accounts.firstOrNull { it.id==c.accountId }?.name ?: "需选择账户"}",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                                    c.classification?.let {decision->
                                        Text("分类依据：${decision.reason}",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                                        if(c.match!=LedgerImportExport.Match.DUPLICATE && c.row.toAccount==null) FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                            decision.candidates.mapNotNull {option->importCategories.firstOrNull{it.id==option.categoryId && it.kind==c.row.direction}}.forEach {candidate->
                                                ChoiceChip(selected=c.categoryId==candidate.id,onClick={scope.launch{busy=true;runCatching {
                                                    preview=withContext(Dispatchers.IO){transfer.applyCategories(preview,mapOf(i to candidate.id))}
                                                    localPreview=withContext(Dispatchers.IO){transfer.applyCategories(localPreview,mapOf(i to candidate.id))}
                                                }.onFailure{error=it.message};busy=false}},label={Text(candidate.name)})
                                            }
                                        }
                                    }
                                    if(i in preview.approvedAiCategories) Text("已采用 AI 分类建议",style=MaterialTheme.typography.bodySmall,color=BrandDeep)
                                    if(i in preview.manualCategories) Text("已采用手工分类映射",style=MaterialTheme.typography.bodySmall,color=BrandDeep)
                                    c.row.note?.let {Text(it,style=MaterialTheme.typography.bodySmall,color=InkSoft,maxLines=4,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)}
                                    if(c.row.excludeFromBudget) Text("不计预算 · 仍计入收支与余额",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                                    if(c.row.toAccount!=null) Text("划转至 ${c.row.toAccount}",color=InkSoft)
                                    if(c.match!=LedgerImportExport.Match.NEW) Text(when(c.match) {
                                        LedgerImportExport.Match.DUPLICATE -> "账单已存在，跳过重复"
                                        LedgerImportExport.Match.DELETED -> "已删除，可勾选恢复原账单"
                                        else -> "疑似重复，请核对后选择"
                                    },color=ExpenseRed,style=MaterialTheme.typography.bodySmall)
                                    c.existing?.let { old ->
                                        Text(old.reason,style=MaterialTheme.typography.bodySmall,color=InkSoft)
                                        val time=java.time.Instant.ofEpochMilli(old.row.occurredAt).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime().toString().replace('T',' ')
                                        Text("已有${if(old.deleted) "（已删除）" else ""}：${old.row.merchant ?: old.row.note ?: "无商户"} · ¥${Money.toYuan(old.row.amountMinor)}",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                                        Text("$time · ${old.row.account ?: "未指定账户"}"+(if(old.count>1) " · 共 ${old.count} 笔候选" else ""),style=MaterialTheme.typography.bodySmall,color=InkSoft)
                                    }
                                }
                            }
                        }
                    }
                }
                FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    AppTextButton(enabled=!busy,onClick={
                        if(preview.candidates.any {it.match==LedgerImportExport.Match.SUSPECTED || it.match==LedgerImportExport.Match.DELETED}) confirmSelectAll=true
                        else selected=preview.candidates.indices.filter {preview.candidates[it].match!=LedgerImportExport.Match.DUPLICATE}.toSet()
                    }) { Text("全选可导入") }
                    AppTextButton(enabled=!busy,onClick={selected=preview.candidates.indices.filter {preview.candidates[it].match==LedgerImportExport.Match.NEW}.toSet()}) {Text("仅选新账单")}
                    AppTextButton(enabled=!busy,onClick={selected=emptySet()}) {Text("取消全选")}
                }
                Text("已选 ${selected.size} 笔 · 恢复 ${selected.count {preview.candidates[it].match==LedgerImportExport.Match.DELETED}} 笔",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                error?.let { Text(it,color=ExpenseRed,modifier=Modifier.padding(8.dp)) }
                val selectedAccountsReady=selected.all { i ->
                    val c=preview.candidates[i]
                    c.match in setOf(LedgerImportExport.Match.DUPLICATE,LedgerImportExport.Match.DELETED) ||
                        (c.accountId!=null || preview.accounts.any {it.id==fallback && it.currency=="CNY"})
                }
                AppPrimaryButton(enabled=!busy && selected.isNotEmpty() && selectedAccountsReady && (preview.parsed?.issues.isNullOrEmpty() || acknowledgeOmissions),modifier=Modifier.fillMaxWidth().padding(vertical=10.dp),onClick={
                    scope.launch {
                        busy=true;error=null
                        val result=withContext(Dispatchers.IO) { transfer.commit(preview,selected,fallback.takeIf { it.isNotBlank() },deviceId,unmatched,preserveCategories,rememberMappings) }
                        when(result) { is LedgerImportExport.ImportResult.Ok -> onComplete("新增 ${result.added} 笔，恢复 ${result.restored} 笔；交易号重复 ${result.skipped} 笔、疑似重复 ${result.skippedExisting} 笔未导入"+(if(result.skippedBroken>0) "；另有 ${result.skippedBroken} 项无法迁移，请保留原文件" else ""))
                            is LedgerImportExport.ImportResult.Failed -> error=result.why }
                        busy=false
                    }
                }) { Text(if(busy) "正在导入…" else "确认导入 ${selected.size} 笔") }
            }
        }
    }
    if(fieldAiConsent) FormDialog(onDismissRequest={fieldAiConsent=false},title={Text("分析表头与字段形状？")},
        text={Text("只发送表头和前五行的字段形状（日期、正负金额、文本等），不发送原始单元格、金额、时间或账户值。使用已配置的 AI 服务，可能产生费用。建议不会直接入库。")},
        confirmButton={DialogConfirmButton(onClick={fieldAiConsent=false;scope.launch {
            busy=true;error=null
            try {val fresh=container.llmStore.load();require(fresh.isConfigured) {"请先在大模型识别设置中配置 AI 接口"}
                val proposed=container.llmClient.analyzeImportFields(fresh,preview.parsed!!.table)
                mapping=proposed+preview.parsed!!.table.mapping.filterKeys {it in setOf(SmartBillParser.Field.NATURE,SmartBillParser.Field.ACCOUNT,SmartBillParser.Field.TO_ACCOUNT) && it !in proposed}
                mappingOpen=true
            }catch(e:Exception){error=e.message}finally{busy=false}
        }}) {Text("发送并分析")}},dismissButton={DialogDismissButton(onClick={fieldAiConsent=false}) {Text("取消")}})
    if(repairOpen && preview.parsed!=null) ImportIssueRepairScreen(preview.parsed!!,mapping,{repairOpen=false}) {row,changes ->scope.launch {
        busy=true;error=null
        try {
            val current=preview
            val repaired=withContext(Dispatchers.IO) {transfer.preview(kapi.core.io.ImportReview.repair(current.parsed!!.table,row,changes,mapping.takeIf {it!=current.parsed.table.mapping}))}
            preview=repaired.copy(fileName=current.fileName,repairedRows=current.repairedRows+row);localPreview=preview
            selected=preview.candidates.indices.filter {preview.candidates[it].match==LedgerImportExport.Match.NEW}.toSet()
            advice=emptyMap();attempted=emptySet();unmatched=false;repairOpen=false
            previewListState.scrollToItem(0)
        } catch(e:Exception) {error=e.message;repairOpen=false}
        finally {busy=false}
    }}
    if(categoryMappingOpen) ImportCategoryMappingScreen(preview,selected,importCategories,{categoryMappingOpen=false}) {choices ->scope.launch {
        busy=true;error=null
        try {
            preview=withContext(Dispatchers.IO) {transfer.applyCategories(preview,choices)}
            localPreview=withContext(Dispatchers.IO) {transfer.applyCategories(localPreview,choices)}
            categoryMappingOpen=false
        } catch(e:Exception) {error=e.message;categoryMappingOpen=false}
        finally {busy=false}
    }}
    if(aiReviewOpen) ImportAiReview(preview,advice.values.sortedBy {it.index},{aiReviewOpen=false}) {choices ->
        scope.launch {
            busy=true;error=null
            try {preview=withContext(Dispatchers.IO) {transfer.approveAiCategories(preview,choices)};aiReviewOpen=false}
            catch(e:Exception) {error=e.message;aiReviewOpen=false}
            finally {busy=false}
        }
    }
    if(aiSettingsOpen) FullPageDialog(onDismiss={aiSettingsOpen=false;config=container.llmStore.load()}) {
        LlmSettingsScreen(container.llmStore,container.llmClient,onDone={aiSettingsOpen=false;config=container.llmStore.load()})
    }
    if(confirmSelectAll) FormDialog(onDismissRequest={confirmSelectAll=false},title={Text("全选可导入账单？")},
        text={Text("将包含 ${preview.candidates.count {it.match==LedgerImportExport.Match.SUSPECTED}} 笔疑似重复和 ${preview.candidates.count {it.match==LedgerImportExport.Match.DELETED}} 笔已删除账单。确认入库时会新增所选疑似重复、恢复所选已删除账单；仍存在的同交易号记录会跳过。")},
        confirmButton={DialogConfirmButton(onClick={selected=preview.candidates.indices.filter {preview.candidates[it].match!=LedgerImportExport.Match.DUPLICATE}.toSet();confirmSelectAll=false}) {Text("全选并核对")}},
        dismissButton={DialogDismissButton(onClick={confirmSelectAll=false}) {Text("取消")}})
}

@Composable private fun ImportColumnPicker(label:String,headers:List<String>,selected:Int?,onSelect:(Int?)->Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        AppTextButton(onClick={ expanded=true }) { Text("$label：${selected?.let { headers.getOrNull(it) } ?: "不使用"}") }
        DropdownMenu(expanded,{ expanded=false }) {
            DropdownMenuItem(text={ Text("不使用") },onClick={ onSelect(null);expanded=false })
            headers.forEachIndexed { i,s -> DropdownMenuItem(text={ Text("${i+1}. $s") },onClick={ onSelect(i);expanded=false }) }
        }
    }
}
