package kapi.ledger.llm

import kapi.core.auto.MerchantConsensus
import kapi.core.llm.OcrNameConsensus
import kapi.core.llm.ReceiptOcrScript
import kapi.ledger.llm.ReceiptLineReader.Read

/** Local to one screenshot, including all resolutions. Never retain pixels or names. */
internal object MerchantRetry {
    class Frame {
        private var used=false
        fun claim():Boolean {
            if(used)return false
            used=true
            return true
        }
    }

    private fun Read.valid()=mean in 0f..1f && weakest in 0f..1f
    private fun text(v:Read)=ReceiptOcrScript.normalize(v.text.trim()).replace('（','(').replace('）',')')
    // OCR can drop a trailing separator or change App case in a marketplace
    // suffix. Require the exact shop AND platform; never rewrite the product.
    private val product=Regex("""([一-鿿·]{3,26})[-－—]([一-鿿]{2,6})(?i:app)[-－—]?""")
    fun sameProduct(original:String,read:Read):Boolean {
        if (!read.strong(false)) return false
        val base=product.matchEntire(original) ?: return false
        if(kapi.core.auto.MerchantName.platform(base.groupValues[2])==null)return false
        return product.matchEntire(text(read))?.groupValues?.drop(1)==base.groupValues.drop(1)
    }
    private fun Read.strong(short:Boolean)=valid() && mean>=.97f && weakest>=if(short).98f else .88f
    fun confirmed(original:String,v:Read)=text(v)==original && v.strong(original.length==3)
    private fun Read.decisive(short:Boolean)=valid() && mean>=.985f && weakest>=if(short).98f else .94f
    private fun candidate(original:String,s:String)= OcrNameConsensus.similarName(original,s) &&
        MerchantConsensus.specific(s) && OcrNameConsensus.choose(original,listOf(s,s))==s

    enum class Reason { AGREED, RECHECKED, KEEP, REVIEW }
    data class Verdict(val reason:Reason,val replacement:String?=null)

    // The caller verifies the layout, status and platform suffix. A third reader
    // may only confirm an existing spelling, never introduce its own or change an ID.
    suspend fun decide(original:String,a:Read,b:Read,eligible:Boolean,frame:Frame,
                       retry:suspend ()->Pair<Read,Read>?):Verdict {
        val short=original.length==3
        val x=text(a)
        val y=text(b)
        val keep=Verdict(Reason.KEEP)
        val review=Verdict(Reason.REVIEW)
        if(x==y && a.strong(short) && b.strong(short)) {
            if(x==original)return keep
            // Mildly confident crops from the same Small session share OCR errors.
            // Escalate a spelling change to the independent reader before applying it.
            if(candidate(original,x) && a.decisive(short) && b.decisive(short))return Verdict(Reason.AGREED,x)
        }
        val ambiguous=x!=original && y!=original &&
            listOf(x,y).all { kotlin.math.abs(it.length-original.length)<=1 && it.count {c->c in '一'..'鿿'}>=3 }
        val fallback=if(ambiguous) review else keep
        if(!eligible || !a.valid() || !b.valid() || !MerchantConsensus.specific(original) ||
            original.none { it in '一'..'鿿' } || original.any {it in "*＊…?？"} ||
            original.startsWith("扫二维码付款") || original.startsWith("转账") ||
            listOf(x,y).any {it!=original && !candidate(original,it)})return fallback
        if(x==original && y==original && (a.strong(short) || b.strong(short)))return keep
        // A disagreement that could change the payee must not become an automatic edit on timeout.
        val unresolved=if(x!=original || y!=original) review else keep
        if(!frame.claim())return unresolved
        val (m,n)=retry() ?: return unresolved
        if(!m.decisive(short) || !n.decisive(short) || text(m)!=text(n))return unresolved
        val name=text(m)
        if(name==original)return Verdict(Reason.RECHECKED)
        if(!candidate(original,name))return review
        val support=listOf(a,b).filter { text(it)==name }
        if(support.none { it.mean>=.94f && it.weakest>=if(short).94f else .70f })return review
        if(listOf(a,b).any { text(it)!=name && it.decisive(short) })return review
        return Verdict(Reason.RECHECKED,name)
    }
}
