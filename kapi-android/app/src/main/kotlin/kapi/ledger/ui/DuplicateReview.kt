package kapi.ledger.ui

import kapi.ledger.data.TxnEntity
import kapi.core.sync.SyncNamespace
import kapi.core.llm.Money
import kotlinx.serialization.json.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun TxnEntity.accountPath(names:Map<String,String>):String =
    (names[accountId] ?: accountId) + (toAccountId?.let { " → " + (names[it] ?: it) } ?: "")

internal fun TxnEntity.reviewText(names:Map<String,String>):String {
    val evidence=runCatching { Json.parseToJsonElement(timeEvidenceJson.orEmpty()).jsonObject["source"]?.jsonPrimitive?.content }.getOrNull()
    val at=Instant.ofEpochMilli(occurredAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
    val origin=when(evidence) { "USER" -> "用户确认时间"; "CREATION" -> "订单创建时间";else -> when(source){
        "MANUAL" -> "手动记录"; "SYNC" -> "同步记录"; "LOCAL_FALLBACK" -> "本机识别";else -> "导入或识别"
    }}
    return listOf(merchant.orEmpty(), "¥"+Money.toYuanDisplay(amountMinor),at,accountPath(names),origin,"编号末尾 "+id.takeLast(8),note.orEmpty().take(50)).filter {it.isNotBlank()}.joinToString(" · ")
}

// Compare only within one owner and ledger. Distinct known order IDs cannot be collapsed by a weak key.
internal fun reviewPeers(rows:List<TxnEntity>, authors:Map<String,String>): Map<String,TxnEntity> {
    val index=mutableMapOf<List<Any>,TxnEntity>()
    val peers=mutableMapOf<String,TxnEntity>()
    for (t in rows.sortedBy { it.id }) {
        if(t.deleted || t.toAccountId!=null || t.refundOfId!=null || t.amountMinor<=0 || t.occurredAt<=0)continue
        val author=if(SyncNamespace.isFamilyId(t.ledgerId)) authors[t.id]?.takeIf { it.isNotBlank() } ?: continue else ""
        val scope=listOf<Any>(t.ledgerId,author,t.direction)
        val key=t.externalKey?.takeIf { it.isNotBlank() }?.let {scope+listOf("order",it)}
            ?: t.merchant?.trim()?.takeIf {it.isNotBlank() && t.accountId.isNotBlank()}?.let {
                scope+listOf("detail",it.lowercase(),t.accountId,t.amountMinor,t.occurredAt/1000)
            } ?: continue
        val base=index.getOrPut(key){t}
        if(base.id!=t.id) {
            peers.putIfAbsent(base.id,t)
            peers[t.id]=base
        }
    }
    return peers
}
