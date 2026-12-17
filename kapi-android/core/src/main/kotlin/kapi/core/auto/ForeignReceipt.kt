package kapi.core.auto

import kapi.core.llm.*
import java.time.*
import java.math.RoundingMode

/** Currency comes from monetary tokens or labelled currency fields, never merchant/location. */
object ForeignReceipt {
    data class Receipt(val currency:String?,val amount:String,val raw:String,val line:Int,val now:Long,
        val candidates:List<String> = emptyList(),val income:Boolean=false,val refund:Boolean=false,val automaticCny:Boolean=false) {
        fun canonical(baseMinor:Long):String {
            val bank=UnionPayReceipt.read(raw)
            val rows=raw.lines().toMutableList()
            rows.replaceAll {if(it.trim()=="订单详情")"交易详情" else it}
            rows[line]=(if(bank!=null)"支出 ¥" else if(income) "收入金额 ¥" else "金额 ¥")+Money.toYuanDisplay(baseMinor)
            val heading=rows.indexOfFirst {r->listOf("交易详情","账单详情","支付详情","订单详情","退款详情").any {r.trim().startsWith(it)}}
            if(heading>line && rows.drop(heading+1).all {it.trim() in setOf("","返回","关闭","全部账单")})rows.reverse()
            // An explicit accounting currency prevents a yen-symbol recursion.
            rows.removeAll {currencyField.matches(it.trim()) || codes(it.trim()).isNotEmpty()}
            if(refund)rows.replaceAll(::paidRefundStatus)
            rows.add("币种 CNY")
            rows.add("原币金额 "+(currency ?: "待确认币种")+" "+amount)
            return rows.joinToString("\n")
        }
        fun preview():TransactionDraft {
            UnionPayReceipt.read(raw)?.let {return TransactionDraft(amountMinor=0,direction=Direction.EXPENSE,merchant=it.merchant,occurredAt=it.paidAt,confidence=0.3)}
            return (LocalTextParser.parse(canonical(100),now)?.best ?: TransactionDraft(direction=if(income)Direction.INCOME else Direction.EXPENSE,occurredAt=now)).copy(amountMinor=0,confidence=0.3)
        }
    }
    private val dollars=listOf("USD","HKD","AUD","CAD","SGD","TWD","MOP")
    private val aliases=linkedMapOf(
        "US$" to listOf("USD"),"HK$" to listOf("HKD"),"AU$" to listOf("AUD"),"A$" to listOf("AUD"),
        "CA$" to listOf("CAD"),"C$" to listOf("CAD"),"SG$" to listOf("SGD"),"S$" to listOf("SGD"),
        "NT$" to listOf("TWD"),"TW$" to listOf("TWD"),"MOP$" to listOf("MOP"),"MO$" to listOf("MOP"),
        "JP¥" to listOf("JPY"),"JP￥" to listOf("JPY"),"CN¥" to listOf("CNY"),
        "新加坡元" to listOf("SGD"),"新台币" to listOf("TWD"),"新臺幣" to listOf("TWD"),"澳门元" to listOf("MOP"),
        "美元" to listOf("USD"),"美金" to listOf("USD"),"港币" to listOf("HKD"),"港元" to listOf("HKD"),
        "欧元" to listOf("EUR"),"英镑" to listOf("GBP"),"日元" to listOf("JPY"),"日圆" to listOf("JPY"),"日圓" to listOf("JPY"),
        "韩元" to listOf("KRW"),"韓元" to listOf("KRW"),"澳元" to listOf("AUD"),"加元" to listOf("CAD"),"泰铢" to listOf("THB"),"泰銖" to listOf("THB"),
        "港幣" to listOf("HKD"),"歐元" to listOf("EUR"),"英鎊" to listOf("GBP"),"澳門元" to listOf("MOP"),"台币" to listOf("TWD"),"臺幣" to listOf("TWD"),"新元" to listOf("SGD"),"新币" to listOf("SGD"),
        "人民币" to listOf("CNY"),"RMB" to listOf("CNY"),"NTD" to listOf("TWD"),
        "円" to listOf("JPY"),"YEN" to listOf("JPY"),"₩" to listOf("KRW"),"￦" to listOf("KRW"),"฿" to listOf("THB"),"€" to listOf("EUR"),"£" to listOf("GBP"),
        "¥" to listOf("CNY","JPY"),"￥" to listOf("CNY","JPY"),"$" to dollars,
    ).apply {ForeignMoney.codes.forEach {put(it,listOf(it))}}
    private val tokens=aliases.keys.sortedByDescending(String::length).joinToString("|",transform=Regex::escape)
    private const val number="(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]{1,12})(?:\\.[0-9]{1,2})?"
    private val tokenPattern=Regex(tokens,RegexOption.IGNORE_CASE)
    private val monetary=Regex("^([+\\-−]?)\\s*((?:(?:$tokens)\\s*){0,2})($number)((?:\\s*(?:$tokens)){0,2})$",RegexOption.IGNORE_CASE)
    private val labels=Regex("^(?:实付金额|支付金额|付款金额|实际付款|实付款|交易金额|实付|总计|total|amount|收入金额|退款金额|已退款金额|到账金额|实际退款|实退金额|退回金额|退款总金额|金额)\\s*[:：]?\\s*",RegexOption.IGNORE_CASE)
    private val currencyField=Regex("^(?:交易币种|结算币种|支付币种|币种|currency)\\s*[:：]?\\s*(.*)$",RegexOption.IGNORE_CASE)

    private val signAfterCurrency=Regex("^((?:(?:$tokens)\\s*){1,2})([+\\-−])\\s*(?=[0-9])",RegexOption.IGNORE_CASE)
    private val ineligibleStatus=Regex("^(?:(?:当前状态|交易状态|退款状态)\\s*[:：]?\\s*)?(?:退款成功|退款处理中|已退款|交易关闭|已关闭|转账已退还|待收款)$")
    private val otherSignedAmount=Regex("^[+\\-−]\\s*[0-9]+(?:\\.[0-9]{1,2})?$")
    private val referenceLabel=Regex("^(?:原价|标价|原币金额|商品原价)\\s*[:：]?\\s*")

    private fun codes(token:String)=aliases.entries.firstOrNull {it.key.equals(token,true)}?.value.orEmpty()
    private data class Context(val choices:List<String> = emptyList(),val uncertain:Boolean=false,val present:Boolean=false)
    private data class Value(val amount:String,val candidates:List<String>,val income:Boolean,val uncertain:Boolean=false,val byPrecision:Boolean=false)
    private fun monetary(row:String,context:Context = Context()):Value? {
        // Every supported monetary token contains an ASCII digit. Most
        // receipt rows are labels, not amounts. Don't scan all currency aliases.
        if(row.none { it in '0'..'9' })return null
        val stripped=row.trim().replace('，',',').replace(labels,"")
        val s=stripped.replace(signAfterCurrency,"$2$1")
        val m=monetary.matchEntire(s) ?: return null
        val a=m.groupValues[2];val b=m.groupValues[4]
        if(a.isEmpty() && b.isEmpty() && context.choices.isEmpty())return null
        val groups=(tokenPattern.findAll(a+b).map {codes(it.value)}.toList()+listOfNotNull(context.choices.takeIf(List<String>::isNotEmpty)))
        val possible=groups.reduce {x,y->x.intersect(y.toSet()).toList()}
        // Conflicting explicit codes stay unresolved instead of falling through to CNY.
        val amount=m.groupValues[3].replace(",","")
        val uncertain=context.uncertain || possible.isEmpty()
        val before=possible.ifEmpty {groups.flatten().distinct()}
        // ISO 4217: JPY/KRW have no fractional minor unit. Apply this only to
        // a gated settled amount, never a unit price or an exchange rate.
        val options=if(uncertain)before else before.filter {runCatching {ForeignMoney.amount(amount,it)}.isSuccess}
        if(options.isEmpty() || runCatching {ForeignMoney.amount(amount,options.singleOrNull()?.takeUnless {uncertain} ?: "USD")}.isFailure)return null
        return Value(amount,options,m.groupValues[1]=="+",uncertain,!uncertain && before.size>1 && options.size==1)
    }
    data class ReferenceToken(val currency:String,val amount:String)
    /** Parses one independent money cell; no exchange rate or merchant inference. */
    fun referenceToken(text:String):ReferenceToken? {
        val value=monetary(text) ?: return null
        val code=value.candidates.singleOrNull()?.takeUnless {value.uncertain} ?: return null
        return ReferenceToken(code,value.amount)
    }
    private val rateComponent=Regex("^\\s*((?:$tokens)?)\\s*((?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]{1,12})(?:\\.[0-9]{1,8})?)\\s*((?:$tokens)?)\\s*$",RegexOption.IGNORE_CASE)
    /** Exchange-rate precision is not a currency's spendable minor-unit precision. */
    fun rateToken(text:String):ReferenceToken? {
        val m=rateComponent.matchEntire(text) ?: return null
        val groups=listOf(m.groupValues[1],m.groupValues[3]).filter(String::isNotBlank).map(::codes)
        if(groups.isEmpty())return null
        val code=groups.reduce {a,b->a.intersect(b.toSet()).toList()}.singleOrNull() ?: return null
        return ReferenceToken(code,m.groupValues[2].replace(",",""))
    }

    private fun currencyTokens(value:String):Context? {
        val tokens=tokenPattern.findAll(value).map {codes(it.value)}.toList()
        if(tokens.isEmpty() || tokenPattern.replace(value,"").any { !it.isWhitespace() && it !in "()（）/:：" })return null
        val same=tokens.reduce {a,b->a.intersect(b.toSet()).toList()}
        return Context(same.ifEmpty {tokens.flatten().distinct()},same.isEmpty(),true)
    }
    private fun context(lines:List<String>):Context {
        val orientation=ScreenFields.orientation(lines)
        val fields=lines.mapIndexedNotNull {i,s->currencyField.matchEntire(s.trim())?.let {m->
            val value=m.groupValues[1].trim()
            if(value.isNotEmpty())currencyTokens(value) ?: Context(uncertain=true,present=true)
            else {
                val offsets=when(orientation){ScreenFields.Orientation.VALUE_AFTER_LABEL->listOf(1);ScreenFields.Orientation.VALUE_BEFORE_LABEL->listOf(-1);null->listOf(-1,1)}
                val values=offsets.mapNotNull {lines.getOrNull(i+it)?.trim()?.let(::currencyTokens)}
                combine(values).copy(present=true,uncertain=values.isEmpty() || values.any {it.uncertain} || (values.size>1 && values.map {it.choices}.distinct().size>1))
            }
        }}
        return combine(fields)
    }
    private fun combine(fields:List<Context>):Context {
        if(fields.isEmpty())return Context()
        val choices=fields.map {it.choices}.filter {it.isNotEmpty()}
        val same=choices.reduceOrNull {a,b->a.intersect(b.toSet()).toList()}.orEmpty()
        return Context(same.ifEmpty {choices.flatten().distinct()},fields.any {it.uncertain} || same.isEmpty(),true)
    }
    private fun amountContext(lines:List<String>,i:Int,context:Context):Context {
        if(context.present)return context
        return combine(listOfNotNull(lines.getOrNull(i-1)?.trim()?.let(::currencyTokens),lines.getOrNull(i+1)?.trim()?.let(::currencyTokens)))
    }
    fun inspect(raw:String,now:Long=System.currentTimeMillis()):Receipt? {
        if(raw.length>8000)return null
        if(ReceiptSettlement.problem(raw)!=null)return null
        return inspectFinancial(raw,now)
    }
    private fun inspectFinancial(raw:String,now:Long):Receipt? {
        if(raw.length>8000)return null
        val clean=ScreenshotBillParser.normalize(raw);val lines=clean.lines()
        if(listOf("按住说话","聊天记录","发送给朋友","选择联系人","选择聊天","全部会话","账单列表","支付失败","等待付款","待付款","未支付","取消支付","输入支付密码","输入短信验证码","请验证支付密码","确认付款").any(clean::contains))return null
        if(lines.any {ineligibleStatus.matches(it.trim())})return null
        // This statement proves a posted consumption by reconciled fields rather
        // than a cashier caption. Its bare yen sign still needs currency review.
        UnionPayReceipt.read(clean)?.let {bank->
            val value=monetary(bank.text.lines()[bank.paidRow].removePrefix("支出").trim(),context(bank.text.lines())) ?: return null
            val code=value.candidates.singleOrNull()?.takeUnless {value.uncertain}
            return Receipt(code,value.amount,bank.text,bank.paidRow,now,value.candidates,automaticCny=code=="CNY" && value.byPrecision)
        }
        // Currency review is an earlier branch than the normal payment gate.
        // Apply the same single-event rule before it can create a pending card.
        val states=lines.map {it.trim().removePrefix("当前状态 ").removePrefix("交易状态 ")}
        val events=listOf(setOf("支付成功","付款成功","交易成功","支付完成","已支付","已付款"),
            setOf("转账成功","转账完成"),setOf("收款成功"),setOf("还款成功"))
        if(events.count {group->states.any {it in group}}>1)return null
        val paid=lines.any {(it.trim() in setOf("支付成功","付款成功","交易成功","支付完成","已支付","已付款","当前状态 支付成功","当前状态 交易成功")) || it.trim().lowercase() in setOf("payment successful","payment completed","paid")} ||
            ScreenFields.valueNear(lines,"当前状态",ScreenFields.orientation(lines))?.let(PaymentGate::isSettledStatusLine)==true
        if(!paid || !(listOf("账单详情","交易详情","支付详情","订单详情").any(clean::contains) || lines.any {it.trim().lowercase() in setOf("完成","done")}))return null
        val refs=ReceiptCurrency.referenceRows(lines)+ReceiptSettlement.referenceRows(lines);val ctx=context(lines)
        val candidates=lines.mapIndexedNotNull {i,row->if(i in refs || currencyField.matches(row.trim()))null else monetary(row,amountContext(lines,i,ctx))?.let {i to it}}
        if(candidates.size!=1)return null
        if(lines.mapIndexed {i,row->i to row}.any {(i,row)->i !in refs && i!=candidates.single().first && otherSignedAmount.matches(row.trim())})return null
        val (i,v)=candidates.single();val code=v.candidates.singleOrNull()?.takeUnless {v.uncertain}
        return Receipt(code,v.amount,clean,i,now,v.candidates,v.income,automaticCny=code=="CNY" && v.byPrecision)
    }
    fun read(raw:String,now:Long=System.currentTimeMillis()):Receipt?=inspect(raw,now)?.takeUnless {it.currency=="CNY"}
    fun automaticCny(raw:String,now:Long=System.currentTimeMillis()):CurrencyConversion? {
        val receipt=inspect(raw,now)?.takeIf {it.automaticCny && it.currency=="CNY"} ?: return null
        val at=TransactionTime.resolve(receipt.raw,now).selectedAt
        val day=Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        return ForeignMoney.identifiedCny(receipt.amount,day).copy(source="自动识别：结算币种候选与金额精度一致")
    }
    /** A separate settled refund is income; mixed paid/refunded original receipts stay blocked. */
    fun review(raw:String,now:Long=System.currentTimeMillis()):Receipt? {
        read(raw,now)?.let {return it}
        val clean=ScreenshotBillParser.normalize(raw)
        if(ReceiptSettlement.problem(clean)!=null)return null
        val rows=clean.lines()
        if(rows.none {refundSuccess.matches(it.trim())} ||
            rows.any {it.trim() in setOf("支付成功","交易成功","付款成功","支付完成","当前状态 支付成功","当前状态 交易成功")})return null
        val candidate=inspectFinancial(clean.lines().joinToString("\n") {paidRefundStatus(it).replace("退款详情","交易详情")},now)
            ?.takeUnless {it.currency=="CNY"} ?: return null
        return candidate.copy(raw=clean,income=true,refund=true)
    }
    private val refundSuccess=Regex("^(?:(?:当前状态|退款状态)\\s*[:：]?\\s*)?退款成功$")
    private fun paidRefundStatus(row:String):String=if(refundSuccess.matches(row.trim()))"当前状态 交易成功" else row
    fun fromSettlement(raw:String,baseMinor:Long,at:Long):CurrencyConversion?=runCatching {
        val lines=ScreenshotBillParser.normalize(raw).lines();val refs=ReceiptCurrency.referenceRows(lines)
        val candidates=refs.mapNotNull {monetary(lines[it].replace(referenceLabel,""))}.distinct()
        val value=candidates.singleOrNull() ?: return null
        val code=value.candidates.singleOrNull()?.takeUnless {it=="CNY"} ?: return null
        val effective=java.math.BigDecimal(baseMinor).movePointLeft(2).divide(ForeignMoney.amount(value.amount,code),12,RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
        CurrencyConversion(code,value.amount,effective,baseMinor,Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate().toString(),"页面实付","SETTLED").validate()
    }.getOrNull()
}
