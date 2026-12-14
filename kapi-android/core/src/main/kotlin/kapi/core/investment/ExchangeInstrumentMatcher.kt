package kapi.core.investment

import kotlinx.serialization.json.*

/** Public security metadata only. Similar/truncated names always require explicit selection. */
object ExchangeInstrumentMatcher {
    data class Entry(val code:String,val name:String,val market:String,val kind:String)
    data class Result(val automatic:Entry?,val choices:List<Entry>)
    fun normalized(name:String)=FundNameMatcher.normalize(name).replace(Regex("^(?:XD|XR|DR)"),"")
    fun codeMarket(code:String):String?=when {
        code.matches(Regex("(?:60|68|50|51|52|53|56|58)\\d{4}"))->"SH"
        code.matches(Regex("(?:00|30|15|16)\\d{4}"))->"SZ"
        else->null
    }
    fun parse(body:String):List<Entry> {
        require(body.length<=500_000)
        val root=Json.parseToJsonElement(body).jsonObject.getValue("QuotationCodeTable").jsonObject
        require(root["Status"]?.jsonPrimitive?.int==0) {"证券名称服务暂不可用"}
        val data=root["Data"] as? JsonArray ?: return emptyList()
        return data.mapNotNull {r ->
            val o=r.jsonObject
            fun text(key:String)=o[key]?.jsonPrimitive?.contentOrNull.orEmpty()
            val code=text("Code");val market=when(text("MktNum")) {"0"->"SZ";"1"->"SH";else->return@mapNotNull null}
            if(!code.matches(Regex("\\d{6}")) || codeMarket(code)!=market || text("Classify") !in setOf("AStock","Fund")) return@mapNotNull null
            Entry(code,text("Name"),market,text("Classify"))
        }.distinctBy {it.market+it.code}.take(8)
    }
    fun match(name:String,code:String?,entries:List<Entry>):Result {
        val key=normalized(name)
        val eligible=entries.filter {code.isNullOrBlank() || it.code==code}
        val exact=eligible.filter {normalized(it.name)==key}
        val automatic=exact.singleOrNull()?.takeIf {key.length>=4 && !Regex("…|\\.{2,}").containsMatchIn(name)}
        return Result(automatic,eligible)
    }
}
