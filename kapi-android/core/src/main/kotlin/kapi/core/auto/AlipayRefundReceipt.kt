package kapi.core.auto

/** A separate unsigned refund has a timeline including historical pending events.
 * A bank acknowledgement identifies the receipt but does not prove account credit. */
object AlipayRefundReceipt {
    const val REVIEW = "退款实际到账待核对"
    private val amount = Regex("""\+?\s*[¥￥]?\s*(\d{1,9}|\d{1,3}(?:,\d{3}){1,2})\.\d{2}元?""")
    private val stamp = Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}""")
    private val negative = listOf("聊天记录","按住说话","发送给朋友","账单列表","支付成功","交易成功",
        "支付时间","付款时间","实付金额","原交易金额","部分退款","申请退款","退款申请中","退款处理中",
        "失败","关闭","撤销","取消","未成功","待处理","退回中","待到账","待退款","美元","USD","日元","港币","外币","$")

    fun canonical(pkg:String?, raw:String):String? {
        if(pkg!=AlipayPaymentResult.PACKAGE || raw.length>8000 || "退款进度" !in raw ||
            "银行处理成功" !in raw || "退款方式" !in raw) return null
        if(negative.any(raw::contains) || PaymentGate.authenticationPending(raw) ||
            PaymentGate.hardBoundaryProblem(raw)!=null || PaymentPageIdentity.isKnownNonDetail(raw))return null
        val rows=ScreenFields.collapse(java.text.Normalizer.normalize(raw,java.text.Normalizer.Form.NFKC).lines())
        return parse(rows) ?: parse(rows.asReversed())
    }

    private fun parse(rows:List<String>):String? {
        val i=rows.indices.singleOrNull { amount.matches(rows[it]) } ?: return null
        if(i !in 1..6 || rows.any { it.startsWith("-") || it.startsWith("−") })return null
        val name=rows[i-1].takeIf { it.length in 2..48 && it.any(Char::isLetter) && "详情" !in it } ?: return null
        val status=rows.getOrNull(i+1) ?: return null
        val timeline=rows.indices.singleOrNull {rows[it].startsWith("退款进度")} ?: return null
        val terminal=rows.indices.singleOrNull {rows[it]=="银行处理成功"} ?: return null
        if(timeline<=i+1 || terminal<=timeline || rows.drop(terminal).any { "处理中" in it || "提交银行处理" in it })return null
        val body=rows.subList(i+2,timeline).joinToString(" ")
        if("关联记录" !in body && "原账单" !in body)return null
        if(rows.none { "账单管理" in it || "账单详情" in it })return null
        if(status!="退款成功" && !(status.matches(Regex("退[\\p{IsHan}]{2}功")) &&
            rows.take(i-1).contains("(退)") && "已退回" in body && rows.any { "账单管理" in it } &&
            rows.subList(timeline,terminal).any {"提交银行处理" in it}))return null
        val time=stamp.findAll(body).singleOrNull()?.value ?: return null
        if(TransactionTime.timestamp(time)==null || !Regex("""创建时间[: ]*${Regex.escape(time)}\s+退款方式""").containsMatchIn(body))return null
        val method=body.substringAfter("退款方式").trim(' ',':','>','》').takeIf {it.length in 2..50 && it.contains("银行")} ?: return null
        val value=rows[i].filter { it.isDigit() || it=='.' }
        if(value.none { it in '1'..'9' })return null
        return listOf("退款详情","+$value","当前状态：退款成功","商户全称：$name","创建时间：$time","退款方式：$method",REVIEW).joinToString("\n")
    }
}
