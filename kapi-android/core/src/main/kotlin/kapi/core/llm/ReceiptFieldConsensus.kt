package kapi.core.llm

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kapi.core.auto.PaymentGate

/** Re-reading a cell must supply evidence, never a replacement guessed from its label. */
object ReceiptFieldConsensus {
    private fun compact(value:String)=java.text.Normalizer.normalize(value,java.text.Normalizer.Form.NFKC)
        .replace(Regex("\\s+"),"").trim()
    private val unsettled=setOf("等待付款","待付款","未支付","支付失败","付款失败","交易失败","交易关闭","已关闭","已取消","处理中","退款处理中","等待对方确认收钱","等待对方确认收款","待收款")
    // Never turn a failed, pending, or refunded payment into a successful
    // debit, even if both crops only see part of the original status.
    private val protectedStatus=listOf("未付","未支付","待付","待支付","等待","失败","取消","关闭","处理中",
        "退款","退回","撤销","支付中","付款中","未收","待收","已拒绝","过期")
    fun knownStatus(value:String):Boolean=compact(value).let {s->
        s in unsettled || protectedStatus.any(s::contains) || PaymentGate.isSettledStatusLine(s)
    }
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
    /** An ambiguous sign must not change the digits or decimal point. */
    fun recoverSign(original:String,reads:List<String>):String? {
        val ambiguous=Regex("""^[一ー]([0-9]+(?:,[0-9]{3})*\.[0-9]{1,2})$""")
            .matchEntire(compact(original)) ?: return null
        val value=Money.parse(ambiguous.groupValues[1])?.minor ?: return null
        return signedAmount(reads)?.takeIf { Money.parse(it.drop(1))?.minor==value }
    }

    /** A single zoom must never overwrite an ID. Keep even leading zeroes.
     * Ignore alphanumeric, truncated and multi-line cells here. */
    private val digits=Regex("[0-9]{12,64}")
    fun numericId(value:String):Boolean=digits.matches(value.trim())
    fun verifiedId(original:String,reads:List<String>):String {
        val base=original.trim()
        if(!numericId(base) || reads.size!=2)return original
        val corrected=reads.first().trim()
        if(!numericId(corrected) || corrected.length!=base.length ||
            corrected!=reads.last().trim() || base.indices.count {base[it]!=corrected[it]}!=1)return original
        return corrected
    }

    // A retry hint for the 10 + yyyyMMdd + 10 form only. Never construct
    // the replacement from a date or from a previously stored transaction.
    fun repeatedWechatDateDigit(long:String,short:String):Boolean {
        if (long.length!=29 || short.length!=28 || !short.startsWith("4") ||
            !numericId(long) || !numericId(short) || !short.startsWith("20",10)) return false
        return (10..17).any { i -> long[i]==long[i+1] && long.removeRange(i,i+1)==short }
    }

    fun verifiedWechatCell(original:String,paidAt:String,reads:List<String>):String? {
        val id=reads.firstOrNull()?.trim() ?: return null
        if(reads.size!=2 || reads.last().trim()!=id || !repeatedWechatDateDigit(original,id)) return null
        val day=preciseTime(paidAt)?.take(10)?.replace("-","") ?: return null
        return id.takeIf {it.substring(10,18)==day}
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
    // Keep minute-only precision. An OCR crop that lost the seconds must
    // not silently turn a known second into :00.
    fun preciseTime(raw:String):String? {
        if(compact(raw).count {it==':'}!=2)return null
        return date(raw)
    }
    fun verifiedTime(original:String,reads:List<String>):String? {
        val full=preciseTime(original)
        if(full!=null && reads.size==1 && preciseTime(reads[0])==full)return full
        val agreed=date(reads) ?: return null
        if(full!=null && (agreed!=full || reads.any {preciseTime(it)==null}))return null
        val originalMinute=date(original)?.dropLast(3)
        if(originalMinute!=null && agreed.dropLast(3)!=originalMinute)return null
        if(reads.all {preciseTime(it)==null})return agreed.dropLast(3)
        return agreed.takeIf {reads.all {preciseTime(it)!=null}}
    }
    fun date(reads:List<String>):String? {
        val evidence=reads.map(::date)
        return evidence.firstOrNull()?.takeIf {evidence.size>=2 && evidence.all {v->v==it}}
    }
}
