package kapi.core.investment

import java.math.BigDecimal

/** Uses geometry to exclude month totals, and never derives cash or interest from nominal term. */
object ReverseRepoParser {
    data class Candidate(val market:String,val termDays:Int,val tradeDate:String?=null,val availableDate:String?=null,
        val withdrawableDate:String?=null,val principalMinor:Long?=null,val ratePercent:String?=null,val interestMinor:Long?=null,
        val warnings:List<String> = emptyList(),val availableRelative:String?=null,val withdrawableRelative:String?=null)
    private val product=Regex("([沪深滬])市\\s*(\\d{1,3})\\s*[天无夭]期")
    private val token=Regex("今天|明天|后天|\\d{4}[-/年]\\d{1,2}[-/月]\\d{1,2}日?|[+-]?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,8})?%?")
    private fun date(s:String):String?=runCatching {
        val parts=s.replace('年','-').replace('月','-').removeSuffix("日").replace('/','-').split('-')
        require(parts.size==3);java.time.LocalDate.of(parts[0].toInt(),parts[1].toInt(),parts[2].toInt()).toString().also {ReverseRepos.date(it)}
    }.getOrNull()
    fun resolveDates(c:Candidate,screenshotDate:String):Candidate {
        val base=runCatching {ReverseRepos.date(screenshotDate)}.getOrNull()
        fun relative(s:String?)=when(s){"今天"->0L;"明天"->1L;"后天"->2L;else->null}?.let {base?.plusDays(it)?.toString()}
        return c.copy(availableDate=c.availableDate ?: relative(c.availableRelative),withdrawableDate=c.withdrawableDate ?: relative(c.withdrawableRelative),
            warnings=c.warnings+(if(base!=null && (c.availableRelative!=null || c.withdrawableRelative!=null))listOf("相对日期按截图日期 $screenshotDate 换算，请核对截图日期") else emptyList()))
    }
    fun isPage(text:String)=text.contains("逆回购") && text.contains("到期收益") && (text.contains("本金") || text.contains("本全")) && text.contains("利率")
    fun parse(input:List<HoldingScreenshotParser.Line>):List<Candidate> {
        val lines=input.map {it.copy(text=java.text.Normalizer.normalize(it.text,java.text.Normalizer.Form.NFKC).replace(Regex("\\s+"),""))}
        val text=lines.joinToString("\n"){it.text}
        if(!isPage(text))return emptyList()
        val header=lines.firstOrNull {it.text.contains("到期收益")} ?: return emptyList()
        val width=header.right.toDouble()
        // Broker columns are aligned with their headers; split merged OCR labels proportionally.
        val labels=lines.filter {kotlin.math.abs(it.centerY-header.centerY)<maxOf(it.height,header.height)}
        fun anchor(label:Regex):Double?=labels.firstNotNullOfOrNull {l->label.find(l.text)?.let {m->
            val unit=l.text.sumOf {if(it.code>255)1.0 else 0.55}.coerceAtLeast(1.0)
            l.left+(l.right-l.left)*(l.text.take(m.range.first).sumOf {if(it.code>255)1.0 else 0.55}+m.value.sumOf {if(it.code>255)1.0 else 0.55}/2)/unit
        }}
        val available=anchor(Regex("可用/可取")) ?: return emptyList()
        val principal=anchor(Regex("(?:本金|本全)/利率")) ?: return emptyList()
        val profit=anchor(Regex("到期收益")) ?: return emptyList()
        if(!(available<principal && principal<profit))return emptyList()
        val boundaries=listOf(available*0.65,(available+principal)/2,(principal+profit)/2)
        val names=lines.mapNotNull {l->product.find(l.text)?.let {l to it}}.filter {it.first.top>header.bottom && it.first.left<boundaries[0]}.sortedBy {it.first.top}
        require(names.size<=50) {"每张图片最多识别 50 笔逆回购"}
        return names.mapIndexed {index,(name,match)->
            val end=minOf(names.getOrNull(index+1)?.first?.top ?: Int.MAX_VALUE,name.top+maxOf(name.height,header.height)*4)
            val row=lines.filter {it.centerY>=name.top && it.centerY<end}.sortedWith(compareBy<HoldingScreenshotParser.Line>{it.centerY}.thenBy{it.left})
            val cells=Array(4){mutableListOf<String>()}
            for(l in row) for(m in token.findAll(l.text)) {
                val unit=l.text.sumOf {if(it.code>255)1.0 else 0.55}.coerceAtLeast(1.0)
                val x=l.left+(l.right-l.left)*(l.text.take(m.range.first).sumOf {if(it.code>255)1.0 else 0.55}+m.value.sumOf {if(it.code>255)1.0 else 0.55}/2)/unit
                if(x>width+30)continue
                cells[boundaries.count {x>=it}]+=m.value
            }
            fun day(c:Int)=cells[c].mapNotNull(::date).distinct()
            fun amount(c:Int)=cells[c].filter {it.contains('.') && !it.endsWith('%')}.mapNotNull {runCatching {BigDecimal(it.replace(",","")).movePointRight(2).longValueExact()}.getOrNull()}.distinct().singleOrNull()
            val warnings=mutableListOf("请按券商显示核对到期收益是否已扣费用；到账前仅作预计收益")
            val dates0=day(0)
            // Keep the available/withdrawable row order, including relative dates.
            val dates1=cells[1].filter {date(it)!=null || it in setOf("今天","明天","后天")}.distinct()
            val first=dates1.firstOrNull();val second=dates1.getOrNull(1)
            if(dates1.any {date(it)==null})warnings+="含今天/明天/后天，请先核对截图日期再换算；不按交易日或手机当天擅自计算"
            val rate=cells[2].filter {it.endsWith('%')}.map {it.removeSuffix("%").replace(",","")}.distinct().singleOrNull()
            Candidate(if(match.groupValues[1]=="深") "SZ" else "SH",match.groupValues[2].toInt(),dates0.singleOrNull(),first?.let(::date),second?.let(::date),amount(2),rate,amount(3),warnings,
                first?.takeIf {date(it)==null},second?.takeIf {date(it)==null})
        }
    }
}
