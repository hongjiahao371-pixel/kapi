@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package kapi.ledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kapi.core.io.AiImportAnalysis
import kapi.ledger.data.LedgerImportExport

@Composable
internal fun ImportAiReview(preview:LedgerImportExport.Preview,suggestions:List<AiImportAnalysis.Suggestion>,
    onClose:()->Unit,onApply:(Map<Int,String>)->Unit) {
    var checked by remember(suggestions) {mutableStateOf(suggestions.map {it.index}.toSet())}
    FullPageDialog(onDismiss=onClose) {
        DetailPage("核对 AI 分类",onClose) {
            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                item {SettingsPanel {
                    Text("${suggestions.size} 笔分类建议",style=MaterialTheme.typography.titleMedium)
                    Text("核对后采用建议，再确认导入账单。",color=InkSoft)
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {AppTextButton(onClick={checked=suggestions.map {it.index}.toSet()}){Text("全选建议")};AppTextButton(onClick={checked=emptySet()}){Text("取消全选建议")}}
                }}
                items(suggestions,key={it.index}) {s->
                    val row=preview.candidates[s.index].row
                    SettingsPanel {
                        Row {
                            Checkbox(s.index in checked,{checked=if(it) checked+s.index else checked-s.index})
                            Column(Modifier.weight(1f)) {
                                Text("第 ${s.index+1} 笔 · "+(row.merchant ?: row.note?.lineSequence()?.firstOrNull()?.take(48) ?: "账单"),style=MaterialTheme.typography.titleSmall)
                                Text("原分类："+(row.category ?: "未分类"),color=InkSoft)
                                Text("建议：${s.categoryName}",color=BrandDeep)
                                Text(s.reason,style=MaterialTheme.typography.bodySmall,color=InkSoft)
                            }
                        }
                    }
                }
            }
            AppPrimaryButton(enabled=checked.isNotEmpty(),onClick={onApply(suggestions.filter {it.index in checked}.associate {it.index to it.categoryId})},modifier=Modifier.fillMaxWidth().padding(top=10.dp)) {Text("采用 ${checked.size} 笔分类建议")}
        }
    }
}
