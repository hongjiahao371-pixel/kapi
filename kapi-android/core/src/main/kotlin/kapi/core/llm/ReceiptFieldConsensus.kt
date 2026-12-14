package kapi.core.llm

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kapi.core.auto.PaymentGate

/** Re-reading a cell must supply evidence, never a replacement guessed from its label. */
object ReceiptFieldConsensus {
    private fun compact(value:String)=java.text.Normalizer.normalize(value,java.text.Normalizer.Form.NFKC)
        .replace(Regex("\\s+"),"").trim()
    private val unsettled=setOf("等待付款","待付款","未支付","支付失败","付款失败","交易失败","交易关闭","已关闭","已取消","处理中","退款处理中","等待对方确认收钱","等待对方确认收款","待收款")
    fun knownStatus(value:String):Boolean=compact(value).let {it in unsettled || PaymentGate.isSettledStatusLine(it)}
    fun status(original:String,reads:List<String>):String? {
        val before=compact(original)
        // A valid failed/pending status must never be promoted by another read.
        if(knownStatus(before))return before
        val evidence=reads.map(::compact)
        return evidence.firstOrNull()?.takeIf {evidence.size>=2 && evidence.all {v->v==it} && knownStatus(it)}
    }
    /** The Chinese 一 is deliberately not a minus. Independent numeric reads must see a sign. */
    fun signedAmount(reads:List<String>):String? {
        fun amount(raw:String):String? {
            val s=compact(raw).replace('−','-').replace('–','-').replace('—','-')
            val m=Regex("^([+-])(?:[¥￥])?([0-9]+(?:,[0-9]{3})*(?:\\.[0-9]{1,2})?)$").matchEntire(s) ?: return null
            val money=Money.parse(m.groupValues[2])?.takeIf {it.minor>0} ?: return null
            return m.groupValues[1]+Money.toYuanDisplay(money.minor)
        }
        val values=reads.map(::amount)
        return values.firstOrNull()?.takeIf {values.size>=2 && values.all {v->v==it}}
    }
    fun referenceAmount(reads:List<String>):String? {
        val values=reads.map {kapi.core.auto.ForeignReceipt.referenceToken(it)}
        val value=values.firstOrNull()?.takeIf {values.size>=2 && values.all {v->v==it}} ?: return null
        return value.amount+" "+value.currency
    }
    private fun rate(value:String):String? {
        val parts=java.text.Normalizer.normalize(value,java.text.Normalizer.Form.NFKC).split('=')
        if(parts.size!=2)return null
        val left=kapi.core.auto.ForeignReceipt.rateToken(parts[0]) ?: return null
        val right=kapi.core.auto.ForeignReceipt.rateToken(parts[1]) ?: return null
        if(left.currency==right.currency)return null
        fun number(s:String)=runCatching {java.math.BigDecimal(s).takeIf {it.signum()>0}?.stripTrailingZeros()?.toPlainString()}.getOrNull()
        val a=number(left.amount) ?: return null;val b=number(right.amount) ?: return null
        return "$a ${left.currency}=$b ${right.currency}"
    }
    fun knownExchangeRate(value:String)=rate(value)!=null
    /** A dash, inferred currency, or a calculated rate is never a pixel reading of '='. */
    fun exchangeRate(reads:List<String>):String? {
        val values=reads.map(::rate)
        return values.firstOrNull()?.takeIf {values.size>=2 && values.all {v->v==it}}
    }

    private val timestamp=Regex("^(\\d{4})[-/.年](\\d{1,2})[-/.月](\\d{1,2})日?(?:T)?(\\d{1,2}):(\\d{2})(?::(\\d{2}))?$")
    private fun date(value:String):String? {
        val m=timestamp.matchEntire(compact(value)) ?: return null
        val g=m.groupValues
        return runCatching {LocalDateTime.of(g[1].toInt(),g[2].toInt(),g[3].toInt(),g[4].toInt(),g[5].toInt(),g[6].ifBlank {"0"}.toInt())
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))}.getOrNull()
    }
    fun date(reads:List<String>):String? {
        val evidence=reads.map(::date)
        return evidence.firstOrNull()?.takeIf {evidence.size>=2 && evidence.all {v->v==it}}
    }
}
