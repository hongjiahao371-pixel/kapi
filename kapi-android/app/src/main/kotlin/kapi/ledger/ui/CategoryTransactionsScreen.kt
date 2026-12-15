package kapi.ledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kapi.core.finance.Finance
import kapi.ledger.data.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun CategoryTransactionsScreen(vm:LedgerViewModel, categoryId:String?, name:String, from:Long, until:Long, onBack:()->Unit) {
    val all by vm.allRows.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val originals=remember(all) { all.associate {it.id to it.financeEntry()} }
    val rows=remember(all,categoryId,from,until) {
        val ids=Finance.categoryEntries(all.filter {it.occurredAt>=from && it.occurredAt<until}.map {it.financeEntry()},categoryId,originals).map {it.id}.toSet()
        all.filter {it.id in ids}.sortedByDescending {it.occurredAt}
    }
    var selected by remember { mutableStateOf<TxnEntity?>(null) }
    val zone=ZoneId.systemDefault()
    val timestamp=DateTimeFormatter.ofPattern("MM月dd日 HH:mm:ss")
    val date=DateTimeFormatter.ofPattern("yyyy.MM.dd")
    val v = kapiVisual()
    KapiFinanceDetail(name+"明细", onBack) {
        LazyColumn(contentPadding=PaddingValues(bottom=16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            item { FinancePanel(prominent = true, spacing = 7.dp) {
                Text("${Instant.ofEpochMilli(from).atZone(zone).format(date)} — ${Instant.ofEpochMilli(until-1).atZone(zone).format(date)}",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                Text("净支出", style = MaterialTheme.typography.labelMedium, color = v.secondary)
                Text("¥ ${ledgerGroupedYuan(rows.netTotals(all).expense)}",style=MoneyLarge,color=v.ink)
                Text("${rows.size} 笔记录 · 关联退款会冲减支出",color=InkSoft,style=MaterialTheme.typography.bodySmall)
            } }
            if(rows.isEmpty()) item { FinanceEmpty("这个周期没有该分类的记录", "返回统计可切换时间范围。") }
            items(rows,key={it.id}) { row ->
                KapiTapSurface(onClick={selected=row}, modifier=Modifier.fillMaxWidth(), shape=KapiPanelShape,
                    fill=v.surface, onClickLabel="打开账单") {
                    Row(Modifier.fillMaxWidth().padding(16.dp),verticalAlignment=Alignment.CenterVertically) {
                        CategoryArtwork(name,categories.firstOrNull {it.id==categoryId}?.icon)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f), verticalArrangement=Arrangement.spacedBy(3.dp)) {
                            Text(row.merchant ?: row.note?.lineSequence()?.firstOrNull() ?: name,maxLines=1,overflow=TextOverflow.Ellipsis,color=Ink)
                            Text(Instant.ofEpochMilli(row.occurredAt).atZone(zone).format(timestamp),color=InkSoft,style=MaterialTheme.typography.bodySmall)
                            Text(accounts.firstOrNull {it.id==row.accountId}?.name ?: "账户",color=InkSoft,style=MaterialTheme.typography.bodySmall)
                        }
                        val refund=Finance.isRefund(row.financeEntry(),originals)
                        Text((if(refund) "+" else "−")+"¥ "+ledgerGroupedYuan(row.amountMinor),color=if(refund) IncomeGreen else ExpenseRed)
                    }
                }
            }
        }
    }
    selected?.let {row -> TransactionEditDialog(row,vm,onDismiss={selected=null}) }
}
