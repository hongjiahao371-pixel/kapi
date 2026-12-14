package kapi.core.investment

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Normalizer

/** Recognizes a labelled broker table. Summary balances and available shares are never positions. */
object BrokerHoldingParser {
    private fun clean(s:String)=Normalizer.normalize(s,Normalizer.Form.NFKC).replace(Regex("\\s+"),"")
        .replace('−','-').replace('﹣','-').replace('–','-').replace('—','-').replace('，',',')
        .replace('倉','仓').replace('價','价').replace('虧','亏')
    private val numeric=Regex("[+-]?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,8})?")
    private fun decimal(s:String)=clean(s).takeIf {numeric.matches(it)}?.replace(",","")?.let {runCatching {BigDecimal(it)}.getOrNull()}
    private fun money(n:BigDecimal)=n.movePointRight(2).setScale(0,RoundingMode.HALF_UP).longValueExact()
    fun parse(lines:List<HoldingScreenshotParser.Line>):List<HoldingScreenshotParser.Candidate>? {
        // OCR often merges all headers into one box. Split only known header tokens,
        // estimating their horizontal spans from glyph widths rather than mixing data columns.
        fun header(token:String,y:Int?=null):HoldingScreenshotParser.Line?=lines.firstOrNull {clean(it.text).contains(token) && (y==null || kotlin.math.abs(it.centerY-y)<=it.height*2)}?.let {line ->
            val text=clean(line.text);val start=text.indexOf(token)
            fun weight(s:String)=s.sumOf {if(it.code>255) 1.0 else 0.55}
            val total=weight(text).coerceAtLeast(1.0)
            val left=line.left+((line.right-line.left)*weight(text.take(start))/total).toInt()
            val right=line.left+((line.right-line.left)*weight(text.take(start+token.length))/total).toInt()
            line.copy(text=token,left=left,right=right)
        }
        val qHeader=header("持仓/可用") ?: return null
        val pHeader=header("成本/现价")?.takeIf {kotlin.math.abs(it.centerY-qHeader.centerY)<=maxOf(it.height,qHeader.height)*2} ?: return emptyList()
        val gainHeader=header("盈亏",qHeader.centerY)?.takeIf {it.left<qHeader.left} ?: return emptyList()
        val valueHeader=lines.firstOrNull {Regex("^市[值偵信直]").containsMatchIn(clean(it.text)) && it.left<gainHeader.left && kotlin.math.abs(it.centerY-qHeader.centerY)<=maxOf(it.height,qHeader.height)*2} ?: return emptyList()
        if(!(valueHeader.left<gainHeader.left && gainHeader.left<qHeader.left && qHeader.left<pHeader.left))return emptyList()
        val gainX=(gainHeader.left+gainHeader.right)/2
        val qX=(qHeader.left+qHeader.right)/2
        val priceX=(pHeader.left+pHeader.right)/2
        val leftBoundary=(valueHeader.left+gainX)/2
        val qBoundary=(gainX+qX)/2
        val priceBoundary=(qX+priceX)/2
        val bottom=maxOf(qHeader.bottom,pHeader.bottom,gainHeader.bottom,valueHeader.bottom)
        val body=lines.filter {it.top>bottom}
        val names=body.filter {it.left<leftBoundary && clean(it.text).any {ch->ch in '\u4e00'..'\u9fff'} &&
            !Regex("查看|已清仓|持仓管理|批量|资讯|资产分析|首页|行情|交易|理财|总市值|总资产").containsMatchIn(clean(it.text))}
            .sortedBy {it.top}
        val results=names.mapIndexedNotNull {index,name ->
            val end=names.getOrNull(index+1)?.top ?: (name.top+name.height*6)
            val row=body.filter {it.centerY>=name.centerY-name.height/2 && it.centerY<end && it.top<name.top+name.height*6}
            fun values(from:Int,to:Int)=row.filter {it.left>=from && (it.left+it.right)/2<to && decimal(it.text)!=null}.sortedBy {it.centerY}
            val quantities=values(qBoundary,priceBoundary)
            val prices=values(priceBoundary,Int.MAX_VALUE)
            val marketValues=values(0,leftBoundary)
            val profits=values(leftBoundary,qBoundary)
            if(quantities.size !in 1..2 || prices.size!=2 || marketValues.size!=1 || profits.size!=1)return@mapIndexedNotNull null
            val q=decimal(quantities[0].text)!!;val available=quantities.getOrNull(1)?.text?.let(::decimal)
            if(kotlin.math.abs(quantities[0].centerY-name.centerY)>maxOf(name.height,quantities[0].height))return@mapIndexedNotNull null
            val avg=decimal(prices[0].text)!!;val price=decimal(prices[1].text)!!
            val value=money(decimal(marketValues[0].text)!!);val profit=money(decimal(profits[0].text)!!)
            if(q.signum()<0 || (available!=null && (available.signum()<0 || available>q)) || avg.signum()<0 || price.signum()<0 || value<0)return@mapIndexedNotNull null
            val warnings=mutableListOf("券商持仓快照，请核对市场、代码及截图日期；可用数量不等于实际持仓")
            // An explicit cost-price column is independent evidence. Broker P/L can
            // include fees or a different cost convention; disagreement must not
            // erase a clearly recognised price or replace it with the current price.
            var cost:Long?=money(q.multiply(avg))
            if(q.signum()>0) {
                val quoted=money(q.multiply(price))
                if(kotlin.math.abs(quoted-value)>maxOf(2L,q.movePointLeft(price.scale()).multiply(BigDecimal("0.5")).movePointRight(2).setScale(0,RoundingMode.UP).longValueExact())) {
                    return@mapIndexedNotNull HoldingScreenshotParser.Candidate(clean(name.text),null,null,null,"市值与持仓/现价不一致，请核对",value,
                        warnings+"数字列可能误读，未填入股数及成本",profit,market="EXCHANGE")
                }
                val roundedCost=money(q.multiply(avg))
                val tolerance=q.multiply(BigDecimal("0.5").movePointLeft(avg.scale())).movePointRight(2).setScale(0,RoundingMode.UP).longValueExact()+2
                val implied=value-profit
                if(kotlin.math.abs(roundedCost-implied)>tolerance) {
                    val difference=BigDecimal.valueOf(implied-roundedCost,2).toPlainString()
                    warnings+="市值减券商盈亏与成本价计算结果相差 $difference 元，可能为费用或成本口径差异；未自动计入手续费，请核对"
                }
            }
            val active=q.signum()>0
            if(!active)warnings+="持仓为零，属于已清仓收益记录，默认不导入期初持仓"
            HoldingScreenshotParser.Candidate(clean(name.text),null,q.stripTrailingZeros().toPlainString(),if(active)cost else null,
                "截图成本价 ${avg.toPlainString()} × 实际持仓 ${q.stripTrailingZeros().toPlainString()}（按分四舍五入；不采用现价）",value,warnings,profit,
                market="EXCHANGE",currentPrice=price.stripTrailingZeros().toPlainString(),availableQuantity=available?.stripTrailingZeros()?.toPlainString(),importable=active)
        }
        require(results.size<=20) {"一张截图最多识别20项持仓"}
        return results
    }
}
