package kapi.core.llm

import java.text.Normalizer

/** Select only a small, independently repeated pixel reading, never a dictionary guess. */
object OcrNameConsensus {
    private val peerPrefixes=listOf("微信红包-发给","微信红包-来自","转账-转给","转账-来自")
    // The fixed QR label is not part of the recipient. Compare only the name:
    // punctuation, numbers, direction and the receipt structure must stay intact.
    private val qrTitle = Regex("""^(扫二维码付款[-－—]给)(.+)$""")
    fun qrName(title:String):String? = qrTitle.matchEntire(title.trim())?.groupValues?.get(2)?.trim()
    fun similarName(first:String?,second:String?):Boolean {
        val a=first?.trim() ?: return false
        val b=second?.trim() ?: return false
        if(a.length !in 3..50 || a.length!=b.length || a.any { it.isISOControl() || it in "…?？*＊¥￥" })return false
        val changed=a.indices.singleOrNull { a[it]!=b[it] } ?: return false
        return a[changed] in '一'..'鿿' && b[changed] in '一'..'鿿'
    }
    // Only remove one duplicated glyph in the platform label, never in a name.
    private val refundDash=Regex("""[－−—–‐﹣]退款$""")
    fun refundLabel(raw:String):String = ReceiptOcrScript.normalize(raw).filterNot(Char::isWhitespace)
        .replace(refundDash,"-退款")
    private fun refundCandidate(raw:String):String? {
        val original=refundLabel(raw)
        if(original.length !in 9..50 || !original.endsWith("-退款"))return null
        val prefix=original.dropLast(8)
        if(prefix.isEmpty() || kapi.core.auto.MerchantName.platform(prefix)==null || prefix.endsWith("平台商户"))return null
        val expected=prefix+"平台商户-退款"
        return expected.takeIf { (prefix.length until prefix.length+4).any { i ->
            original[i]==original[i+1] && original.removeRange(i,i+1)==expected
        } }
    }
    fun needsRefundVote(raw:String)=refundCandidate(raw)!=null
    fun refundTitle(original:String,first:String,second:String):String? =
        refundCandidate(original)?.takeIf { it==refundLabel(first) && it==refundLabel(second) }

    private fun unsafeReplacement(value:String)=kapi.core.auto.MerchantName.isInterfaceLabel(value) ||
        kapi.core.auto.MerchantName.isMetadataRow(value) || kapi.core.auto.MerchantName.isFundingValue(value) ||
        kapi.core.auto.PaymentGate.isSettledStatusLine(value) || value.any {it in "*＊…"}
    fun qrHeading(original:String,reads:List<String>):String {
        val base=qrName(original) ?: return original
        val agreed=reads.map { qrName(it) ?: return original }
        if(agreed.size!=2 || agreed[0]!=agreed[1] || unsafeReplacement(agreed[0]) || !similarName(base,agreed[0]))return original
        return original.replaceRange(original.lastIndexOf(base),original.lastIndexOf(base)+base.length,agreed[0])
    }
    private fun normalized(value:String):String {
        var text=Normalizer.normalize(value,Normalizer.Form.NFKC).replace(Regex("\\s+"),"")
            .trimEnd('>','〉','›','»')
        for(prefix in peerPrefixes) {
            val joined=prefix.replace("-","")
            if(text.startsWith(joined))text=prefix+text.removePrefix(joined)
        }
        return text
    }
    fun choose(original:String,readings:List<String>):String {
        val base=normalized(original)
        if(base.length !in 2..60 || base.contains('…') || base.contains("..."))return original
        val prefix=peerPrefixes.firstOrNull(base::startsWith)
        val candidates=readings.map(::normalized).filter {text->
            text.length in 2..60 && !unsafeReplacement(text) && text.none {it in "\uFFFD?？¥￥:："} &&
                !text.contains("http",true) && text.any(Char::isLetter) &&
                peerPrefixes.firstOrNull(text::startsWith)==prefix &&
                Regex("\\d+").findAll(text).map{it.value}.toList()==Regex("\\d+").findAll(base).map{it.value}.toList() &&
                distance(base,text)<=if(base.length<=10)1 else 2
        }.groupingBy{it}.eachCount()
        val winner=candidates.entries.singleOrNull{it.value>=2}?.key ?: return original
        return if(winner==base)original else winner
    }
    internal fun distance(a:String,b:String):Int {
        var prev=IntArray(b.length+1){it}
        for(i in a.indices) {
            val next=IntArray(b.length+1);next[0]=i+1
            for(j in b.indices)next[j+1]=minOf(next[j]+1,prev[j+1]+1,prev[j]+if(a[i]==b[j])0 else 1)
            prev=next
        }
        return prev[b.length]
    }
}
