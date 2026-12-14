package kapi.core.auto

import kapi.core.llm.Money

/** A separate WeChat refund receipt; never reinterpret the returned original debit. */
object WalletRefundReceipt {
    data class Receipt(val text:String,val amountMinor:Long,val refundId:String)
    private val titles=setOf("微信红包-退款","微信红包－退款","微信红包—退款","微信红包退款","转账-退款","转账－退款","转账—退款","转账退款")
    private val forbidden=listOf("按住说话","更多功能按钮","选择聊天","全部会话","搜索聊天记录","发送给朋友","转发给")
    private val amount=Regex("^\\+\\s*[¥￥]?\\s*\\d{1,9}(?:\\.\\d{1,2})?(?:\\s*元)?$")
    // A single labelled refund ID may be broken into OCR boxes on one row
    // and a short continuation immediately above the original-order link.
    private val numberLabel=Regex("^退款单号(?:[：: ]+(.+))?$")
    private val digits=Regex("[0-9]+")
    private fun refundNumber(rows:List<String>):String? {
        val index=rows.indices.singleOrNull { rows[it].startsWith("退款单号") } ?: return null
        val inline=numberLabel.matchEntire(rows[index])?.groupValues?.get(1) ?: return null
        val values=if(inline.isNotEmpty())listOf(index to inline)
            else listOfNotNull(rows.getOrNull(index-1)?.let {index-1 to it},rows.getOrNull(index+1)?.let {index+1 to it})
        val (at,first)=values.singleOrNull { (_,value) ->
            val parts=value.split(Regex("\\s+"))
            parts.size<=4 && parts.all(digits::matches) && parts.count {it.length>=16}<=1
        } ?: return null
        var number=first.filterNot(Char::isWhitespace)
        val tail=rows.getOrNull(at+1)
        if(tail?.firstOrNull()?.isDigit()==true) {
            if(!digits.matches(tail))return null
            if(number.length<12 || tail.length>11 ||
                rows.getOrNull(at+2) !in setOf("原订单","原订单 查看原订单","查看原订单"))return null
            number+=tail
        }
        return number.takeIf {it.length in 16..64}
    }
    fun read(raw:String):Receipt? {
        if(raw.length>4000 || forbidden.any(raw::contains))return null
        val lines=ScreenFields.collapse(raw.lines())
        val title=lines.take(5).singleOrNull {it in titles} ?: return null
        val amounts=lines.filter {amount.matches(it)}
        if(amounts.size!=1 || lines.any {it.matches(Regex("^[-−]\\s*[¥￥]?\\s*\\d+(?:\\.\\d+)?(?:\\s*元)?$"))})return null
        val minor=Money.parse(amounts.single().replace(Regex("[+¥￥元\\s]"),""))?.minor?.takeIf {it>0} ?: return null
        val order=ScreenFields.orientation(lines)
        val status=ScreenFields.valueNear(lines,"退款状态",order){it in setOf("已退款","退款成功")} ?: return null
        val id=refundNumber(lines) ?: return null
        val date=ScreenFields.valueNear(lines,"退款时间",order){it.matches(Regex("\\d{4}[-年/.]\\s*\\d{1,2}[-月/.]\\s*\\d{1,2}日?\\s*\\d{1,2}[:：]\\d{2}(?:[:：]\\d{2})?"))} ?: return null
        val time=TransactionTime.resolve("退款时间：$date",0,"INCOME")
        if(time.requiresReview || time.source!="REFUND" || time.precision !in setOf("SECOND","MINUTE"))return null
        val method=ScreenFields.valueNear(lines,"退款方式",order){
            it.length in 1..100 && !it.contains("时间") && !it.contains("单号") &&
                !it.matches(Regex("[0-9:：年/月日.\\-\\s]+")) && it !in setOf("原订单","查看原订单","退款状态","已退款","退款成功")
        } ?: return null
        // Give the refund its own platform identity; an original-order link is not its ID.
        val merchant=if(title.startsWith("微信红包"))"微信红包退款" else "微信转账退款"
        val text="退款详情\n${amounts.single()}\n当前状态：退款成功\n商户全称：$merchant\n退款时间：$date\n退款方式：$method\n微信支付交易单号：$id"
        return Receipt(text,minor,id)
    }
}
