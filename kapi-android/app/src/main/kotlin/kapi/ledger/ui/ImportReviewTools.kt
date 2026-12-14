package kapi.ledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kapi.core.io.ImportReview
import kapi.core.io.SmartBillParser
import kapi.ledger.data.CategoryEntity
import kapi.ledger.data.LedgerImportExport

@Composable internal fun ImportIssueRepairScreen(parsed:SmartBillParser.Preview,mapping:Map<SmartBillParser.Field,Int>,
    onClose:()->Unit,onApply:(Int,Map<SmartBillParser.Field,String>)->Unit) {
    var editing by remember {mutableStateOf<Int?>(null)}
    var values by remember {mutableStateOf<Map<SmartBillParser.Field,String>>(emptyMap())}
    FullPageDialog(onDismiss=onClose) {
        DetailPage(if(editing==null) "修正错误行" else "修正第 ${editing} 行",{if(editing!=null) editing=null else onClose()}) {
            val row=editing
            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                item {SettingsPanel {
                    Text("仅修改本次导入预览",style=MaterialTheme.typography.titleMedium)
                    Text("原文件保持不变。修正后会重新检查金额、时间、收支和重复记录；不会直接入库，请重新核对所选账单与分类。",color=InkSoft)
                }}
                if(row==null) items(parsed.issues) {issue ->SettingsPanel {
                    Text("数据第 ${issue.row} 行 · ${issue.reason}",color=Ink)
                    if(issue.reason=="金额为零") Text("原文件金额为零，没有实际收支，可核对后跳过。",color=InkSoft)
                    if(issue.row in 1..parsed.table.records.size) AppTextButton(onClick={
                        values=ImportReview.editableFields.filter {it in mapping}.associateWith {f ->parsed.table.records[issue.row-1].getOrNull(mapping.getValue(f)).orEmpty()}
                        editing=issue.row
                    }) {Text("修正第 ${issue.row} 行")}
                }} else item {SettingsPanel {
                    values.keys.sortedBy {it.ordinal}.forEach {f ->
                        val original=parsed.table.records[row-1].getOrNull(mapping.getValue(f)).orEmpty()
                        if(f==SmartBillParser.Field.NATURE) {
                            Text("交易性质",style=MaterialTheme.typography.titleSmall)
                            listOf("" to "待核对","TRANSFER" to "账户划转（需填写转入账户）","IGNORE" to "不计收支","NORMAL" to "按普通收支导入（已人工核对）").forEach {(id,title)->
                                SettingsChoiceRow(title,"",values[f].orEmpty()==id,onClick={values=values+(f to id)})}
                            Text("退款按普通收入导入不会自动抵扣原消费；需关联原消费时请先跳过，在账本中处理。",color=InkSoft)
                        } else FormField(values[f].orEmpty(),{values=values+(f to it)},label={Text(f.label)},singleLine=true,
                            supportingText={Text("修改前：${original.ifBlank {"空"}}")})
                    }
                }}
            }
            if(row!=null) AppPrimaryButton(onClick={onApply(row,values)},modifier=Modifier.fillMaxWidth().padding(top=10.dp)) {Text("校验并重新预览")}
        }
    }
}

@Composable internal fun ImportCategoryMappingScreen(preview:LedgerImportExport.Preview,selected:Set<Int>,categories:List<CategoryEntity>,
    onClose:()->Unit,onApply:(Map<Int,String>)->Unit) {
    val groups=remember(preview,selected) {preview.candidates.indices.filter {i -> i in selected && preview.candidates[i].match in setOf(LedgerImportExport.Match.NEW,LedgerImportExport.Match.SUSPECTED) && preview.candidates[i].row.toAccount==null}
        .groupBy {i ->preview.candidates[i].row.direction to (preview.candidates[i].row.category ?: "未提供分类")}}
    var choices by remember {mutableStateOf<Map<Pair<String,String>,String>>(emptyMap())}
    var picking by remember {mutableStateOf<Pair<String,String>?>(null)}
    val names=categories.associateBy {it.id}
    fun name(id:String)=names[id]?.let {c ->listOfNotNull(c.parentId?.let {names[it]?.name},c.name).joinToString(" / ")} ?: "选择目标分类"
    FullPageDialog(onDismiss=onClose) {
        DetailPage("批量映射分类",onClose) {
            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                item {SettingsPanel {Text("按原分类统一调整",style=MaterialTheme.typography.titleMedium)
                    Text("只修改本次所选的新账单和疑似重复账单。同交易号重复和已删除记录保持原分类。",color=InkSoft)}}
                items(groups.keys.toList()) {key ->SettingsPanel {
                    Text("${key.second} · ${if(key.first=="INCOME") "收入" else "支出"} ${groups.getValue(key).size} 笔",style=MaterialTheme.typography.titleSmall)
                    val current=groups.getValue(key).mapNotNull {preview.candidates[it].categoryId}.distinct()
                    Text("当前匹配："+if(current.isEmpty()) "未分类" else current.take(4).joinToString("、",transform=::name),color=InkSoft)
                    AppTextButton(onClick={picking=key}) {Text(choices[key]?.let(::name) ?: "选择目标分类")}
                }}
            }
            val count=choices.keys.sumOf {groups[it]?.size ?: 0}
            AppPrimaryButton(enabled=count>0,onClick={onApply(choices.flatMap {(key,id)->groups.getValue(key).map {it to id}}.toMap())},modifier=Modifier.fillMaxWidth().padding(top=10.dp)) {Text("应用到 $count 笔预览")}
        }
    }
    picking?.let {key ->CategorySelectionSheet(onDismiss={picking=null}) {
        CategoryPickerContent(categories,key.first=="EXPENSE",choices[key],onSelect={choices=choices+(key to it.id);picking=null},onCreate={_,_,_->null},onClose={picking=null},allowCreate=false)
    }}
}
