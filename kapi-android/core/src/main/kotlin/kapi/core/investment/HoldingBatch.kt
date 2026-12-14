package kapi.core.investment

import java.math.BigDecimal
import java.text.Normalizer

/** Snapshot overlap is never a buy: choose one snapshot, never add quantities or costs. */
object HoldingBatch {
    const val MAX_IMAGES=10
    const val MAX_ASSETS=20
    data class Source(val index:Int,val candidates:List<HoldingScreenshotParser.Candidate>)
    data class Item(val source:Int,val candidate:HoldingScreenshotParser.Candidate)
    data class Group(val id:Int,val items:List<Item>,val requiresChoice:Boolean,val nameOnly:Boolean) {
        val sources get()=items.map {it.source}.distinct()
        val name get()=items.first().candidate.name
    }
    private fun name(c:HoldingScreenshotParser.Candidate)=Normalizer.normalize(c.name,Normalizer.Form.NFKC)
        .replace(Regex("\\s+"),"").uppercase()
    private fun kind(c:HoldingScreenshotParser.Candidate)=if(c.market=="FUND") "FUND" else "EXCHANGE"
    private fun identity(c:HoldingScreenshotParser.Candidate):String? {
        val code=c.code?.trim()?.takeIf {it.matches(Regex("\\d{6}"))} ?: return null
        val market=if(c.market=="FUND") "FUND" else {
            val expected=ExchangeInstrumentMatcher.codeMarket(code) ?: return null
            if(c.market !in setOf("EXCHANGE",expected))return null
            expected
        }
        return "$market:$code"
    }
    private fun number(s:String?)=s?.let {runCatching {BigDecimal(it).stripTrailingZeros().toPlainString()}.getOrDefault(it)}
    private fun snapshot(c:HoldingScreenshotParser.Candidate)=listOf(number(c.quantity),c.costMinor,
        c.marketValueMinor,c.holdingProfitMinor,number(c.currentPrice),number(c.availableQuantity),c.importable)
    fun groups(sources:List<Source>):List<Group> {
        require(sources.size<=MAX_IMAGES && sources.map {it.index}.distinct().size==sources.size) {"每批最多选择10张截图"}
        require(sources.all {it.candidates.size<=20} && sources.sumOf {it.candidates.size}<=200)
        val items=sources.flatMap {s->s.candidates.map {Item(s.index,it)}}
        val named=items.filter {identity(it.candidate)!=null && name(it.candidate).isNotBlank()}
            .groupBy {kind(it.candidate)+":"+name(it.candidate)}
        val grouped=linkedMapOf<String,MutableList<Item>>()
        for((i,item) in items.withIndex()) {
            val c=item.candidate
            val namedKeys=named[kind(c)+":"+name(c)].orEmpty().mapNotNull {identity(it.candidate)}.distinct()
            val key=identity(c)?.let {"code:$it"} ?: if(name(c).isBlank()) "row:$i" else
                if(namedKeys.size==1) "code:${namedKeys.single()}" else "name:${kind(c)}:${name(c)}"
            grouped.getOrPut(key){mutableListOf()}+=item
        }
        return grouped.values.mapIndexed {i,rows->
            val reliable=rows.all {identity(it.candidate)!=null}
            Group(i,rows,rows.size>1 && (!reliable || rows.map {snapshot(it.candidate)}.distinct().size>1),!reliable)
        }
    }
    /** Choice is an item index; -1 explicitly means different identities, review separately. */
    fun resolve(groups:List<Group>,choices:Map<Int,Int>):List<HoldingScreenshotParser.Candidate> = groups.flatMap {g->
        val choice=if(g.requiresChoice) choices[g.id] ?: error("请确认 ${g.name} 的重复或冲突截图") else 0
        require(choice in g.items.indices || (choice==-1 && g.nameOnly)) {"请选择有效的持仓截图"}
        val rows=if(choice==-1) g.items else listOf(g.items[choice])
        rows.map {item->item.candidate.copy(warnings=((if(!g.requiresChoice)g.items.flatMap {it.candidate.warnings} else item.candidate.warnings)+
            "来源：截图${if(choice==-1) item.source else g.sources.joinToString("、")}"+
            if(g.items.size>1 && choice!=-1) listOf(if(g.requiresChoice) "已选择一份快照，不累加数量或成本" else "重叠持仓已合并，不累加数量或成本") else emptyList()).distinct())}
    }
}
