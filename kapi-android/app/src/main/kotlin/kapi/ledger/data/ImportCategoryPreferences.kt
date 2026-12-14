package kapi.ledger.data

import android.content.Context
import org.json.JSONObject

/** Device-local category choices, learned only after a confirmed successful import. */
class ImportCategoryPreferences(context:Context) {
    private val prefs=context.getSharedPreferences("import-category-mapping-v1",Context.MODE_PRIVATE)
    fun format(ledger:String,table:kapi.core.io.SmartBillParser.Table):Map<kapi.core.io.SmartBillParser.Field,Int>? = runCatching {
        val raw=prefs.getString("format:$ledger:"+kapi.core.io.ImportIntelligence.formatKey(table),null) ?: return null
        kapi.core.io.ImportFieldAI.parse(raw,table)+table.mapping.filterKeys {it==kapi.core.io.SmartBillParser.Field.NATURE}
    }.getOrNull()
    fun rememberFormat(ledger:String,table:kapi.core.io.SmartBillParser.Table) {
        val map=table.mapping.filterKeys {it !in setOf(kapi.core.io.SmartBillParser.Field.NATURE,kapi.core.io.SmartBillParser.Field.TIME_EVIDENCE)}
        val payload=JSONObject().put("mapping",JSONObject(map.mapKeys {it.key.name})).toString()
        if(runCatching{kapi.core.io.ImportFieldAI.parse(payload,table)}.isFailure)return
        val key="format:$ledger:"+kapi.core.io.ImportIntelligence.formatKey(table)
        val old=prefs.all.keys.filter {it.startsWith("format:") && it!=key}.sorted()
        val e=prefs.edit();old.take((old.size-127).coerceAtLeast(0)).forEach(e::remove);e.putString(key,payload).apply()
    }
    fun load(ledger:String):Map<String,String> = runCatching {
        val data=JSONObject(prefs.getString(ledger,"{}") ?: "{}")
        data.keys().asSequence().take(2000).associateWith {data.getString(it)}
    }.getOrDefault(emptyMap())
    fun remember(ledger:String,rules:Map<String,String>) {
        if(rules.isEmpty()) return
        val data=JSONObject();(load(ledger)+rules).entries.toList().takeLast(2000).forEach {(key,id)->data.put(key,id)}
        prefs.edit().putString(ledger,data.toString()).apply()
    }
}
