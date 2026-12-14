package kapi.core.investment

import kotlinx.serialization.*
import kotlinx.serialization.json.*
import java.math.*
import java.time.*

@Serializable data class DividendAnnouncement(
    val symbol:String,val name:String,val recordDate:String,val exDate:String,val paymentDate:String?,
    val perUnit:String,val source:String,val sourceUrl:String,val reviewReason:String?=null,
) { val key get()="$symbol|$exDate" }
data class DividendMatch(val announcement:DividendAnnouncement,val draft:InvestmentDividend?,val reasons:List<String>,val existingId:String?=null,val ignored:Boolean=false)

/** Strict field parsing only: never execute downloaded scripts or infer a date/amount from prose. */
object DividendAnnouncements {
    private val json=Json {ignoreUnknownKeys=true}
    private fun text(s:String)=s.replace(Regex("<[^>]*>"),"").replace("&nbsp;"," ").replace("&#160;"," ").trim()
    private fun date(s:String)=s.take(10).also {require(LocalDate.parse(it).toString()==it)}
    fun fund(symbol:String,html:String):List<DividendAnnouncement> {
        require(PublicQuoteParser.validSymbol(symbol))
        val title=Regex("(?is)<title>(.*?)</title>").find(html)?.groupValues?.get(1)?.let(::text) ?: error("分红页面缺少证券标识")
        val code=symbol.substringAfter(':');require(title.contains("($code)")) {"分红页面代码不匹配"}
        val name=title.substringBefore("($code)").trim()
        val table=Regex("(?is)<table\\b[^>]*>.*?</table>").findAll(html).map {it.value}.firstOrNull {it.contains("权益登记日") && it.contains("除息日") && it.contains("分红")} ?: error("分红数据表格式已变化")
        if(table.contains("暂无分红")) return emptyList()
        val result=Regex("(?is)<tr\\b[^>]*>(.*?)</tr>").findAll(table).mapNotNull {row->
            val cells=Regex("(?is)<td\\b[^>]*>(.*?)</td>").findAll(row.value).map {text(it.groupValues[1])}.toList()
            if(cells.isEmpty())return@mapNotNull null
            require(cells.size==5) {"分红数据行格式已变化"}
            val unit=Regex("每(10|1)份派现金([0-9]+(?:\\.[0-9]{1,8})?)元").matchEntire(cells[3]) ?: error("分红单位无法确认，请核对公开页面")
            val per=BigDecimal(unit.groupValues[2]).divide(BigDecimal(unit.groupValues[1])).stripTrailingZeros().toPlainString()
            DividendAnnouncement(symbol,name,date(cells[1]),date(cells[2]),cells[4].takeIf {it!="---" && it!="--"}?.let(::date),per,"天天基金公开分红资料","https://fundf10.eastmoney.com/fhsp_$code.html",
                if(symbol.startsWith("FUND:")) "场外基金需确认采用现金分红，而非红利再投资" else null).also(::validate)
        }.toList()
        return unique(result)
    }
    fun stock(symbol:String,body:String):List<DividendAnnouncement> {
        require(PublicQuoteParser.validSymbol(symbol) && !symbol.startsWith("FUND:"))
        val root=json.parseToJsonElement(body).jsonObject
        require(root["success"]?.jsonPrimitive?.booleanOrNull!=false) {"分红服务未返回有效数据"}
        val rows=root["result"]?.jsonObject?.get("data")?.jsonArray ?: if(root["result"] is JsonNull) return emptyList() else error("分红数据缺失")
        fun JsonObject.str(k:String)=get(k)?.jsonPrimitive?.contentOrNull.orEmpty()
        return unique(rows.mapNotNull {value->
            val r=value.jsonObject
            require(r.str("SECURITY_CODE")==symbol.substringAfter(':') && r.str("SECUCODE")==symbol.substringAfter(':')+"."+symbol.substringBefore(':')) {"分红数据市场或代码不匹配"}
            if(r.str("ASSIGN_PROGRESS")!="实施分配" || r.str("EQUITY_RECORD_DATE").isBlank() || r.str("EX_DIVIDEND_DATE").isBlank())return@mapNotNull null
            val cash=r.str("PRETAX_BONUS_RMB").toBigDecimalOrNull() ?: return@mapNotNull null
            if(cash.signum()<=0)return@mapNotNull null
            val mixed=listOf("BONUS_RATIO","IT_RATIO").any {(r.str(it).toBigDecimalOrNull() ?: BigDecimal.ZERO).signum()>0}
            DividendAnnouncement(symbol,r.str("SECURITY_NAME_ABBR"),date(r.str("EQUITY_RECORD_DATE")),date(r.str("EX_DIVIDEND_DATE")),null,cash.divide(BigDecimal.TEN).stripTrailingZeros().toPlainString(),"东方财富公开分红资料","https://data.eastmoney.com/yjfp/"+(if(mixed) "#送转" else ""),
                if(mixed) "含送股或转增，需另行核对份额变动及税后净分红" else "股票公告为含税金额，请核对预计净分红和到账日").also(::validate)
        })
    }
    fun validate(a:DividendAnnouncement) {
        require(PublicQuoteParser.validSymbol(a.symbol) && a.name.isNotBlank() && a.name.length<=120)
        require(LocalDate.parse(a.recordDate)<=LocalDate.parse(a.exDate))
        a.paymentDate?.let {require(LocalDate.parse(it)>=LocalDate.parse(a.exDate))}
        require(a.perUnit.matches(Regex("[0-9]{1,6}(\\.[0-9]{1,10})?")) && BigDecimal(a.perUnit).signum()>0) {"每份分红金额无效"}
    }
    private fun unique(rows:List<DividendAnnouncement>):List<DividendAnnouncement> {
        require(rows.groupBy {it.key}.values.none {it.distinct().size>1}) {"同一除息日存在冲突公告，请核对来源"}
        return rows.distinct().sortedByDescending {it.exDate}
    }
    fun match(a:DividendAnnouncement,accountId:String,trades:List<InvestmentTrade>,existing:List<InvestmentDividend>,deleted:List<InvestmentDividend> = emptyList(),now:Long=System.currentTimeMillis()):DividendMatch {
        validate(a)
        val history=trades.filter {it.accountId==accountId && "${it.market}:${it.instrumentCode}"==a.symbol}.sortedBy {it.occurredAt}
        val old=existing.firstOrNull {it.accountId==accountId && it.symbol==a.symbol && (it.exDate==a.exDate || it.recordDate==a.recordDate)}
        if(deleted.any {it.accountId==accountId && it.symbol==a.symbol && (it.exDate==a.exDate || it.recordDate==a.recordDate)}) return DividendMatch(a,null,emptyList(),ignored=true)
        if(old!=null) {
            val changed=old.exDate!=a.exDate || old.announcementPerUnit?.let {BigDecimal(it).compareTo(BigDecimal(a.perUnit))!=0}==true || old.recordDate!=a.recordDate || old.paymentDate!=a.paymentDate
            return DividendMatch(a,null,if(changed) listOf("公告与已有计划不同，请核对原记录；不会覆盖已确认净额") else emptyList(),old.id,ignored=!changed)
        }
        if(history.isEmpty() || a.recordDate<Dividends.day(history.first().occurredAt))return DividendMatch(a,null,emptyList(),ignored=true)
        val reasons=mutableListOf<String>();a.reviewReason?.let(reasons::add)
        if(a.recordDate>=Dividends.day(now))reasons+="登记日尚未结束，请在登记日后核对最终份额"
        if(history.first().action=="OPENING" && a.recordDate<=Dividends.day(history.first().occurredAt))reasons+="登记日与期初快照重叠，需要核对权益份额"
        val legacyThrough=a.paymentDate?.let {LocalDate.parse(it).plusDays(14).toString()} ?: LocalDate.parse(a.exDate).plusDays(45).toString()
        if(history.any {it.action=="DIVIDEND" && Dividends.day(it.occurredAt)>=a.exDate && Dividends.day(it.occurredAt)<=legacyThrough})reasons+="该时段已有现金分红，请关联原记录并核对净额，不重复登记"
        val units=runCatching {Dividends.estimateQuantity(history,a.recordDate)}.getOrDefault("0")
        if(BigDecimal(units).signum()<=0)return DividendMatch(a,null,emptyList(),ignored=true)
        val total=BigDecimal(units).multiply(BigDecimal(a.perUnit)).movePointRight(2).setScale(0,RoundingMode.HALF_UP).longValueExact()
        if(total<=0)return DividendMatch(a,null,listOf("预计分红不足一分钱，请核对份额"))
        val market=a.symbol.substringBefore(':');val code=a.symbol.substringAfter(':')
        var draft=InvestmentDividend("new",accountId,code,history.last().name,market,a.recordDate,a.exDate,a.paymentDate,units,total,entitlementConfirmed=reasons.isEmpty(),announcementSource=a.source,announcementUrl=a.sourceUrl,announcementPerUnit=a.perUnit)
        draft=draft.copy(id=draft.importId())
        runCatching {Dividends.validateLedger(existing.filter {it.accountId==accountId}+draft,trades.filter {it.accountId==accountId})}.exceptionOrNull()?.let {reasons+=it.message ?: "已有分红需核对"}
        return DividendMatch(a,draft.copy(entitlementConfirmed=reasons.isEmpty()),reasons.distinct())
    }
}
