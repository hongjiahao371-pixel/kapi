package kapi.core.auto

/** Normalize known result-page fragments, preserving every unknown field and every amount.
 * This is never a payment gate: callers still verify one full platform-specific receipt. */
internal object WalletCompletionLayout {
    private const val N="(?:\\d{1,3}(?:,\\d{3})+|\\d{1,8})(?:\\.\\d{1,2})?"
    private val currencyNumber=Regex("^($N)(?:\\s*元)?$")
    private val amountLabel=Regex("^(?:实际支付|实付金额|支付金额|付款金额|实付)[ :：]+([￥¥]\\s*$N(?:\\s*元)?)$")
    private val statusAmount=Regex("^(支付成功|付款成功|交易成功|支付完成|转账成功)[ :：]*([￥¥]\\s*$N(?:\\s*元)?)$")
    private val chrome=setOf("微信支付","支付宝支付","支付结果","付款结果")
    private val amountLabels=setOf("实际支付","实付金额","支付金额","付款金额","实付")
    private val exits=setOf("完成","完成并返回","返回商家","返回商户","返回小程序","返回应用")
    /** A known OCR currency-glyph error is removable only beside a payment-amount
     * label AND a complete decimal amount with an explicit yuan unit. Digits are untouched. */
    fun repairOcrAmounts(text:String):String {
        val input=ScreenFields.collapse(text.lines().map {raw->
            val clean=raw.trim().trimStart('|','丨',' ').let {if(it=="完成井返回" || it=="完成並返回") "完成并返回" else when(it) {"徵信支付"->"微信支付";"付款金額"->"付款金额";else->it}}
            if(clean in chrome || clean in exits || clean in amountLabels || clean in setOf("支付成功","付款成功","交易成功","支付完成","转账成功")) clean else raw
        });val out=mutableListOf<String>();var i=0
        // Some devices drop the isolated yuan glyph and misread 款 as 教.
        // Repair only a complete result with explicit 元, never a bare number.
        if(input.size==6 && input[0]=="微信支付" && input[1]=="支付成功" &&
            input[3] in setOf("付款金额","付教金额") && input[5] in exits &&
            Regex("""\d{1,8}\.\d{2}元""").matches(input[4])) {
            val name=input[2].trimStart('|','丨',' ')
            return listOf(input[0],input[1],name,"付款金额","￥",input[4],input[5]).joinToString("\n")
        }
        while(i<input.size) {
            if(input[i].trimEnd('：',':') in amountLabels && input.getOrNull(i+1) in setOf("大","羊","天") &&
                input.getOrNull(i+2)?.let {Regex("^\\d{1,8}\\.\\d{2}元$").matches(it)}==true) {
                out+=input[i];out+="￥";i+=2
            } else out+=input[i++]
        }
        return out.joinToString("\n")
    }
    fun lines(text:String):List<String> {
        val input=ScreenFields.collapse(text.lines());val out=mutableListOf<String>();var i=0
        while(i<input.size) {
            val line=input[i]
            when {
                line in chrome -> Unit
                line in exits -> out+="完成"
                line in setOf("￥","¥") && input.getOrNull(i+1)?.let(currencyNumber::matches)==true -> {
                    out+="￥"+currencyNumber.matchEntire(input[++i])!!.groupValues[1]
                    if(input.getOrNull(i+1)=="元")i++
                }
                line in amountLabels && (input.getOrNull(i+1)?.let {Regex("^[￥¥]\\s*$N(?:\\s*元)?$").matches(it)}==true || (input.getOrNull(i+1) in setOf("￥","¥") && input.getOrNull(i+2)?.let(currencyNumber::matches)==true)) -> Unit
                Regex("^[￥¥]\\s*$N\\s*元$").matches(line) -> out+=line.removeSuffix("元").trim()
                statusAmount.matches(line) -> {val m=statusAmount.matchEntire(line)!!;out+=m.groupValues[1];out+=m.groupValues[2].removeSuffix("元").trim()}
                amountLabel.matches(line) -> out+=amountLabel.matchEntire(line)!!.groupValues[1].removeSuffix("元").trim()
                else -> out+=line
            }
            i++
        }
        return ScreenFields.collapse(out)
    }
}
