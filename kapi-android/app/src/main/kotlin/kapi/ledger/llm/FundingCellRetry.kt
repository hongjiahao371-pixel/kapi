package kapi.ledger.llm

import kapi.core.io.BankScreenMatch
import kapi.core.llm.ReceiptOcrScript
import kapi.ledger.llm.OcrRecognizer.OcrLine
import kapi.ledger.llm.ReceiptLineReader.Read
import kotlin.math.abs

/** A damaged payment label can request another visual read, never select an account itself.
 * Only the payment method of a completed two-column expense may be corrected here. */
internal object FundingCellRetry {
    private val card = Regex("""([一-鿿]{4,14})(储蓄卡|借记卡|信用卡|贷记卡)\(([0-9]{4})\)""")
    private val wallets = listOf("余额", "账户余额", "支付宝余额", "余额宝", "支付宝余额宝", "花呗")
    private val methods = listOf("付款方式","付歆方式","支付方式","支付万式","付款账户","支付账户","收款方式","收款账户")
    private val blocked = listOf("组合","混合","分摊","分期","代付","退款","转账","收款码收款","订单列表","账单列表")
    private fun compact(s:String) = ReceiptOcrScript.normalize(s).filterNot(Char::isWhitespace)
        .replace('（','(').replace('）',')')
    private fun near(a:String,b:String) = a.length==b.length && a.indices.count {a[it]!=b[it]}==1

    // An issuer with an intact full name, even an unlisted regional bank, is never
    // renamed. Only a damaged 银行 suffix is recoverable, not a card type or digit.
    private fun damagedBank(s:String):MatchResult? {
        val parsed=card.matchEntire(s) ?: return null
        val name=parsed.groupValues[1]
        return parsed.takeIf { near(name.takeLast(2),"银行") &&
            "银行" !in name && BankScreenMatch.exactIssuer(name)==null }
    }

    private fun walletTarget(s:String):String? {
        if(s in wallets || s.any { it !in '一'..'鿿' } || "卡" in s)return null
        return wallets.singleOrNull { it.first()==s.first() && near(it,s) }
    }

    data class Target(val value:OcrLine, val label:OcrLine, val ali:Boolean)

    fun target(lines:List<OcrLine>,width:Int,paid:OcrLine,text:String):Target? {
        if(blocked.any(text::contains))return null
        val method=lines.singleOrNull { line ->
            val name=line.text.trimStart('|','丨',' ')
            methods.any(name::startsWith)
        } ?: return null
        if(method.left>=width*.22 || method.top<=paid.bottom)return null
        val key=method.text.trimStart('|','丨',' ')
        val ali=key=="付款方式" || key=="付歆方式"
        if(!ali && key!="支付方式" && key!="支付万式")return null
        val value=lines.singleOrNull { it!==method &&
            abs(it.top+it.bottom-method.top-method.bottom)<=maxOf(method.bottom-method.top,it.bottom-it.top)
        }?.takeIf { it.left>method.right && it.right<width } ?: return null
        val token=compact(value.text)
        if(damagedBank(token)==null && (!ali || walletTarget(token)==null))return null
        val required=if(ali)listOf("商品说明","收款方全称","交易号","支付宝交易号","交易详情")
            else listOf("交易单号","支付时间")
        // A continuation, second method or truncated final row forbids repair.
        val next=lines.filter { it.top>method.bottom && it!==value }.minByOrNull { it.top } ?: return null
        val anchor=lines.singleOrNull { it.top>method.bottom && it.left<width*.22 &&
            abs(it.top-next.top)<(method.bottom-method.top)/2 && it.text.trim() in required
        } ?: return null
        if(anchor.top<=value.bottom)return null
        if(ali) {
            if(lines.count { it.text.trim() in setOf("交易成功","自动扣款成功") && it.top>=paid.bottom && it.bottom<method.top }!=1 ||
                "当前状态" in text || "交易单号" in text)return null
        } else {
            if("当前状态" !in text || "交易单号" !in text ||
                lines.count { it.text.trim()=="支付成功" && it.top>=paid.bottom && it.bottom<method.top }!=1)return null
        }
        return Target(value,method,ali)
    }

    fun verified(original:String,ali:Boolean,first:Read,second:Read):String? {
        if(listOf(first,second).any { it.mean !in .985f..1f || it.weakest !in .94f..1f })return null
        val actual=compact(first.text)
        if(actual!=compact(second.text))return null
        val old=compact(original)
        val damaged=damagedBank(old)
        if(damaged==null)return actual.takeIf { ali && it==walletTarget(old) }
        val seen=card.matchEntire(actual) ?: return null
        val name=seen.groupValues[1]
        return actual.takeIf { name.endsWith("银行") && BankScreenMatch.knownIssuer(name)!=null &&
            near(damaged.groupValues[1],name) && damaged.groupValues[2]==seen.groupValues[2] &&
            damaged.groupValues[3]==seen.groupValues[3] }
    }
}
