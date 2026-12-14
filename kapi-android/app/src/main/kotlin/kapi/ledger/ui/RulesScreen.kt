@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package kapi.ledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kapi.ledger.AppContainer
import kapi.ledger.auto.PersonalCategoryLearning
import kapi.ledger.auto.PersonalLearnedCategory
import kapi.ledger.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun RulesScreen(container: AppContainer, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val scope=rememberCoroutineScope()
    val learner=remember(container) {PersonalCategoryLearning(container.db)}
    val ledger by container.bookSelection.selected.collectAsState()
    var rows by remember {mutableStateOf<List<PersonalLearnedCategory>>(emptyList())}
    var rules by remember {mutableStateOf<List<CategoryRuleEntity>>(emptyList())}
    var categories by remember {mutableStateOf<List<CategoryEntity>>(emptyList())}
    var showEdit by remember {mutableStateOf(false)}
    var editing by remember {mutableStateOf<CategoryRuleEntity?>(null)}
    var reset by remember {mutableStateOf<PersonalLearnedCategory?>(null)}
    var error by remember {mutableStateOf<String?>(null)}
    var busy by remember {mutableStateOf(false)}
    fun action(block: suspend ()->Unit) {scope.launch {
        busy=true;error=null
        runCatching {withContext(Dispatchers.IO) {block()}}.onFailure {error=it.message ?: "操作未完成"}
        busy=false
    }}
    LaunchedEffect(container,ledger) {
        combine(container.db.txnDao().observeAllActive(),container.db.categoryDao().observeForLedger(ledger),
            container.db.categoryRuleDao().observeForLedger(ledger),container.db.merchantLearningControlDao().observe(ledger)) {_,c,r,_ -> c to r}
            .collect {(c,r) ->
                categories=c.filter {!it.deleted};rules=r
                rows=withContext(Dispatchers.IO) {learner.list(ledger)}
            }
    }
    DetailPage("分类规则",onDone,modifier) {
        LazyColumn(verticalArrangement=Arrangement.spacedBy(12.dp)) {
            item {SettingsPanel(spacing=6.dp) {
                Text("让归类更符合你的习惯",style=MaterialTheme.typography.titleMedium,color=Ink)
                Text("指定商户或消费内容的分类，也可从你的人工归类中学习。新建组合规则需要 Pro；已有规则仍可修改、启停。",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                ExpandableHelp("分类学习说明") {
                    Text("自定义规则优先；最近三笔不同支付的人工归类一致时优先采用。近期归类改变但尚未一致时请核对候选；长期习惯仍需至少三笔且占比达到 80%。收入、支出分别学习，自动猜测和 AI 导入结果不参与。",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                    Text("停用学习后仍可用内置规则匹配；这里管理当前账本的分类习惯。",style=MaterialTheme.typography.bodySmall,color=InkFaint)
                }
            }}
            error?.let {msg ->item {Text(msg,color=ExpenseRed)}}
            item {Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                Text("自定义规则",style=MaterialTheme.typography.titleMedium,color=Ink)
                AppTextButton(enabled=!busy,onClick={editing=null;showEdit=true}) {Text("添加规则")}
            }}
            if(rules.isEmpty()) item {Text("为商户或消费内容指定分类，匹配时优先采用。",color=InkSoft,style=MaterialTheme.typography.bodySmall)}
            items(rules,key={it.id}) {rule ->SettingsPanel(spacing=6.dp) {
                Text(when(rule.kind) {"COMPOSITE" -> "组合条件全部匹配";"MERCHANT_EXACT" -> "商户完全匹配";"MERCHANT" -> "商户包含";else -> "消费内容包含"},color=InkFaint,style=MaterialTheme.typography.labelSmall)
                Text(ruleDescription(rule,container),color=Ink,style=MaterialTheme.typography.titleSmall)
                Text("→ "+categoryNameOf(categories,rule.categoryId),color=if(rule.enabled) BrandDeep else InkSoft)
                Text(if(rule.enabled) "已启用" else "已停用",color=InkFaint,style=MaterialTheme.typography.labelSmall)
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    AppTextButton(enabled=!busy,onClick={editing=rule;showEdit=true}) {Text("修改")}
                    AppTextButton(enabled=!busy,onClick={action {container.repository.setCategoryRuleEnabled(rule.id,!rule.enabled)}}) {Text(if(rule.enabled) "停用规则" else "启用规则")}
                    AppTextButton(enabled=!busy,onClick={action {container.repository.deleteCategoryRule(rule.id)}}) {Text("删除规则",color=ExpenseRed)}
                }
            }}
            item {Text("商户分类学习",style=MaterialTheme.typography.titleMedium,color=Ink)}
            if(rows.isEmpty()) item {SettingsPanel {Text("还没有学习记录",color=InkSoft);Text("手动修改账单分类后，这里会显示学习进度。",color=InkFaint,style=MaterialTheme.typography.bodySmall)}}
            items(rows,key={it.direction+":"+it.merchant}) {row ->SettingsPanel(spacing=6.dp) {
                Text(row.merchant,color=Ink,style=MaterialTheme.typography.titleSmall)
                Text("${if(row.direction=="INCOME") "收入" else "支出"} · ${row.count} 笔有效人工样本",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                Text(when { !row.enabled -> "已停用学习";row.categoryId!=null -> "已学会 → "+categoryNameOf(categories,row.categoryId);else -> row.reason.ifBlank {"等待人工归类样本"}},color=if(row.categoryId!=null) BrandDeep else InkSoft,style=MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    AppTextButton(enabled=!busy,onClick={
                        editing=rules.firstOrNull {it.kind=="MERCHANT_EXACT" && it.pattern==row.merchant && categories.any {c->c.id==it.categoryId && c.kind==row.direction}}
                            ?: CategoryRuleEntity("",ledger,"MERCHANT_EXACT",row.merchant,row.categoryId.orEmpty(),0)
                        showEdit=true
                    }) {Text("修改归类")}
                    AppTextButton(enabled=!busy,onClick={action {learner.setEnabled(ledger,row.merchant,row.direction,!row.enabled)}},
                        modifier=Modifier.semantics {contentDescription="切换学习："+row.merchant+":"+row.direction}) {Text(if(row.enabled) "停用学习" else "启用学习")}
                    AppTextButton(enabled=!busy,onClick={reset=row}) {Text("重新学习")}
                }
            }}
        }
    }
    if(showEdit) RuleEditDialog(container,categories,editing,{showEdit=false},busy,error) {kind,pattern,cat ->
        action {container.repository.upsertCategoryRule(kind,pattern,cat,editing?.id?.takeIf {it.isNotBlank()});showEdit=false}
    }
    reset?.let {row ->FormDialog(onDismissRequest={reset=null},title={Text("重新学习这个商户？")},
        text={Text("保留已有账单和分类，但不再把这些账单作为“${row.merchant}”的学习样本。从今后的新账单重新积累人工确认；自定义规则仍优先采用。",color=InkSoft)},
        confirmButton={DialogConfirmButton(enabled=!busy,onClick={action {learner.reset(ledger,row.merchant,row.direction);reset=null}}) {Text("重新学习")}},
        dismissButton={DialogDismissButton(onClick={reset=null}) {Text("取消")}})}
}

private fun categoryNameOf(categories: List<CategoryEntity>, id: String): String {
    val c=categories.firstOrNull {it.id==id} ?: return "选择有效分类"
    val parent=c.parentId?.let {pid->categories.firstOrNull {it.id==pid}}
    return (if(c.kind=="INCOME") "收入 · " else "支出 · ")+(parent?.name?.plus("/") ?: "")+c.name
}

private fun ruleDescription(rule:CategoryRuleEntity,container:AppContainer):String =
    if(rule.kind!="COMPOSITE") rule.pattern else kapi.core.auto.CategoryIntelligence.decode(rule.pattern)?.conditions?.joinToString(" · ") {c->
        when(c.field) {"MERCHANT" -> "商户${if(c.op=="EXACT") "为" else "包含"}：${c.value}";"PRODUCT" -> "商品包含：${c.value}";"ACCOUNT" -> "指定账户";else -> if(c.value=="INCOME") "收入" else "支出"}
    } ?: "条件需要修正"

@Composable
private fun RuleEditDialog(container:AppContainer,categories:List<CategoryEntity>,initial:CategoryRuleEntity?,onDismiss:()->Unit,
    busy:Boolean,error:String?,onSave:(String,String,String)->Unit) {
    val scope=rememberCoroutineScope()
    val decoded=remember(initial) {initial?.takeIf {it.kind=="COMPOSITE"}?.let {kapi.core.auto.CategoryIntelligence.decode(it.pattern)?.conditions}.orEmpty()}
    var kind by remember(initial) {mutableStateOf(initial?.kind ?: "MERCHANT")}
    var pattern by remember(initial) {mutableStateOf(initial?.takeUnless{it.kind=="COMPOSITE"}?.pattern.orEmpty())}
    var merchant by remember(initial) {mutableStateOf(decoded.firstOrNull{it.field=="MERCHANT"}?.value.orEmpty())}
    var exact by remember(initial) {mutableStateOf(decoded.firstOrNull{it.field=="MERCHANT"}?.op=="EXACT")}
    var product by remember(initial) {mutableStateOf(decoded.firstOrNull{it.field=="PRODUCT"}?.value.orEmpty())}
    var account by remember(initial) {mutableStateOf(decoded.firstOrNull{it.field=="ACCOUNT"}?.value.orEmpty())}
    var accounts by remember {mutableStateOf<List<AccountEntity>>(emptyList())}
    var picked by remember(initial) {mutableStateOf(initial?.categoryId?.takeIf{id->categories.any{it.id==id}})}
    var income by remember(initial) {mutableStateOf(categories.firstOrNull{it.id==picked}?.kind=="INCOME")}
    var choosing by remember {mutableStateOf(false)}
    var choosingAccount by remember {mutableStateOf(false)}
    var preview by remember {mutableStateOf<List<TxnEntity>?>(null)}
    var previewBusy by remember {mutableStateOf(false)}
    LaunchedEffect(container,categories) {accounts=withContext(Dispatchers.IO) {container.db.accountDao().allForPush().filter {!it.deleted && !it.hidden && it.availableIn(categories.firstOrNull()?.ledgerId ?: LedgerRepository.DEFAULT_LEDGER_ID)}}}
    LaunchedEffect(kind,pattern,merchant,product,account,exact,income) {preview=null}
    val combination=buildList {
        if(merchant.isNotBlank()) add(kapi.core.auto.CategoryIntelligence.Condition("MERCHANT",if(exact) "EXACT" else "CONTAINS",merchant.trim()))
        if(product.isNotBlank()) add(kapi.core.auto.CategoryIntelligence.Condition("PRODUCT","CONTAINS",product.trim()))
        if(account.isNotBlank()) add(kapi.core.auto.CategoryIntelligence.Condition("ACCOUNT","EXACT",account))
        add(kapi.core.auto.CategoryIntelligence.Condition("DIRECTION","EXACT",if(income) "INCOME" else "EXPENSE"))
    }
    val wire=if(kind=="COMPOSITE") runCatching {kapi.core.auto.CategoryIntelligence.encode(combination)}.getOrNull() else pattern.takeIf{it.isNotBlank()}
    FormDialog(onDismissRequest={if(!busy) onDismiss()},title={Text(if(initial?.id?.isNotBlank()==true) "修改分类规则" else "添加分类规则",color=Ink)},
        text={Column(Modifier.heightIn(max=520.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            error?.let{Text(it,color=ExpenseRed,style=MaterialTheme.typography.bodySmall)}
            FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf("MERCHANT" to "商户包含","MERCHANT_EXACT" to "精确商户","KEYWORD" to "消费内容","COMPOSITE" to "组合条件").forEach{(value,label)->
                    ChoiceChip(selected=kind==value,onClick={if(!busy)kind=value},label={Text(label,style=MaterialTheme.typography.labelMedium,maxLines=1)})
                }
            }
            if(kind=="COMPOSITE") {
                Text("填写的条件必须全部满足，空项不参与匹配。",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                FormField(value=merchant,onValueChange={merchant=it.take(120)},singleLine=true,enabled=!busy,placeholder={Text("商户名称（可选）")},modifier=Modifier.fillMaxWidth())
                ChoiceChip(selected=exact,onClick={exact=!exact},label={Text(if(exact) "商户完全匹配" else "商户包含以上文字")})
                FormField(value=product,onValueChange={product=it.take(120)},singleLine=true,enabled=!busy,placeholder={Text("商品或消费内容（可选）")},modifier=Modifier.fillMaxWidth())
                SettingsChoiceRow(accounts.firstOrNull{it.id==account}?.name ?: "不限账户","付款或收款账户",account.isNotEmpty(),onClick={choosingAccount=true},trailing={Text("›",color=InkSoft)})
                if(account.isNotEmpty()) AppTextButton(onClick={account=""}) {Text("取消账户条件")}
            } else {
                Text(if(kind=="MERCHANT_EXACT") "商户名称完全相同时匹配。" else "匹配内容忽略大小写；收入与支出分别处理。",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                FormField(value=pattern,onValueChange={pattern=it.take(120)},singleLine=true,enabled=!busy,placeholder={Text("填写商户或消费内容")},modifier=Modifier.fillMaxWidth())
            }
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                ChoiceChip(selected=!income,onClick={if(!busy){income=false;picked=null}},label={Text("支出")})
                ChoiceChip(selected=income,onClick={if(!busy){income=true;picked=null}},label={Text("收入")})
            }
            SettingsChoiceRow(picked?.let{categoryNameOf(categories,it)} ?: "选择分类",if(income) "收入分类" else "支出分类",picked!=null,onClick={if(!busy)choosing=true},trailing={Text("›",color=InkSoft)})
            AppTextButton(enabled=wire!=null && !previewBusy,onClick={scope.launch {
                previewBusy=true
                val requested=wire
                val r=kapi.core.auto.CategoryIntelligence.Rule("preview",kind,requested!!,picked.orEmpty(),if(income) "INCOME" else "EXPENSE")
                val found=withContext(Dispatchers.IO){container.db.txnDao().allNotDeleted().filter{it.ledgerId==(categories.firstOrNull()?.ledgerId ?: LedgerRepository.DEFAULT_LEDGER_ID) && it.toAccountId==null &&
                    kapi.core.auto.CategoryIntelligence.matches(r,kapi.core.auto.CategoryIntelligence.Input(it.merchant,kapi.core.auto.CategoryRules.importText(it.note),it.direction,it.accountId))}}
                if(wire==requested) preview=found
                previewBusy=false
            }}) {Text(if(previewBusy) "预览中…" else "预览匹配账单")}
            preview?.let {rows->Text("匹配 ${rows.size} 笔已有账单。保存规则只影响之后的新识别，不修改这些账单。",style=MaterialTheme.typography.bodySmall,color=InkSoft)}
        }},confirmButton={DialogConfirmButton(enabled=!busy && picked!=null && wire!=null,onClick={picked?.let{onSave(kind,wire!!,it)}}){Text("保存")}},dismissButton={DialogDismissButton(onClick=onDismiss){Text("取消")}})
    if(choosing) CategorySelectionSheet(onDismiss={choosing=false}) {
        CategoryPickerContent(categories,!income,picked,onSelect={picked=it.id;choosing=false},onCreate={_,_,_->null},onClose={choosing=false},allowCreate=false)
    }
    if(choosingAccount) FormDialog(onDismissRequest={choosingAccount=false},title={Text("账户条件")},text={Column(Modifier.heightIn(max=350.dp).verticalScroll(rememberScrollState())){
        accounts.forEach{a->AppTextButton(onClick={account=a.id;choosingAccount=false}){Text(a.name)}}
    }},confirmButton={DialogDismissButton(onClick={choosingAccount=false}){Text("关闭")}})
}
