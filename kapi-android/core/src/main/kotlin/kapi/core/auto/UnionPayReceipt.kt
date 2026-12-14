package kapi.core.auto

import kapi.core.llm.Money

/** A UnionPay debit statement is not a cashier success caption. Require the entire
 * posted-consumption structure, keeping its actual payee separate from the channel. */
object UnionPayReceipt {
    const val PACKAGE="com.unionpay"
    const val ACTIVITY="com.unionpay.activity.react.UPActivityReactNative"
    const val TITLE="银联交易详情"
    private const val number="(?:\\d{1,3}(?:,\\d{3})+|\\d{1,10})(?:\\.\\d{1,2})?"
    private val debit=Regex("^(?:[-−]\\s*[¥￥]|支出\\s*[¥￥]?)\\s*($number)\\s*元?$")
    private val amount=Regex("^[¥￥]?\\s*($number)\\s*元?$")
    private val adjustment=Regex("[-−]\\s*[¥￥]\\s*($number)")
    private val cardPattern=Regex("^.{2,40}(?:银行|信用社).*(?:储蓄卡|借记卡|信用卡|银行卡)\\s*[\\[(（【](?:尾号)?(\\d{4})[\\])）】]$")
    private val fields=listOf("收款方","卡号","交易时间","订单金额","交易类别","受理网络","优惠信息")
    private val forbidden=listOf("输入支付密码","输入短信验证码","风险提示","远程控制","确认付款","确认支付","待支付","待付款","未支付","处理中","失败","撤销","退款","退货","预授权","聊天记录","按住说话","交易列表","交易记录","全部交易","首页","我的银行卡","搜索交易","付款码","收款码","扫一扫","总资产","可用余额","筛选","USD","JPY","HKD","EUR","GBP","美元","日元","港币","欧元","英镑","日圆","円","$")
    data class Receipt(val text:String,val paidMinor:Long,val orderMinor:Long,val merchant:String,
        val card:String,val tail:String,val paidAt:Long,val paidRow:Int)
    private fun label(row:String,name:String)=row==name || row.startsWith("$name ") || row.startsWith("$name:") || row.startsWith("$name：")
    fun candidate(text:String):Boolean {
        val lines=ScreenFields.collapse(text.lines())
        return TITLE in lines && fields.count {name->lines.any {label(it,name)}}>=2 &&
            forbidden.none {text.contains(it,ignoreCase=true)}
    }
    fun read(text:String):Receipt? {
        if(!text.contains(TITLE))return null
        if(text.length>8000 || forbidden.any {text.contains(it,ignoreCase=true)} || ReceiptCurrency.unsupportedSettlement(text))return null
        val lines=ScreenFields.collapse(text.lines())
        val currencyFields=Regex("^(?:交易币种|结算币种|币种)[ :：]+(.+)$",RegexOption.IGNORE_CASE)
        if(lines.mapNotNull {currencyFields.matchEntire(it)?.groupValues?.get(1)}.any {it !in setOf("人民币","CNY","RMB")})return null
        if(lines.count {it==TITLE}!=1 || lines.size !in 8..120)return null
        val main=lines.indices.filter {debit.matches(lines[it])}
        if(main.size!=1)return null
        val paid=Money.parse(debit.matchEntire(lines[main.single()])!!.groupValues[1])?.minor ?: return null
        if(paid<=0)return null
        val direction=ScreenFields.orientation(lines)
        fun field(name:String,accept:(String)->Boolean):String? {
            if(lines.count {label(it,name)}!=1)return null
            return ScreenFields.valueNear(lines,name,direction,accept)
        }
        val merchant=field("收款方") {v->v.length in 2..80 && ScreenFields.isUsableValue(v) &&
            !MerchantName.isInterfaceLabel(v) && fields.none {label(v,it)} && !amount.matches(v) && v.any(Char::isLetter)} ?: return null
        val card=field("卡号",cardPattern::matches) ?: return null
        val tail=cardPattern.matchEntire(card)!!.groupValues[1]
        val timestamp=field("交易时间") {TransactionTime.timestamp(it)!=null} ?: return null
        val at=TransactionTime.timestamp(timestamp) ?: return null
        if(field("交易类别") {it=="消费"}==null || field("受理网络") {it=="银联"}==null)return null
        val orderText=field("订单金额",amount::matches) ?: return null
        val order=Money.parse(amount.matchEntire(orderText)!!.groupValues[1])?.minor ?: return null
        if(order<paid)return null
        val offerRows=lines.indices.filter {label(lines[it],"优惠信息")}
        if(offerRows.size>1)return null
        var discountText:String?=null
        if(offerRows.isNotEmpty()) {
            discountText=field("优惠信息") {v->v.length<=160 && adjustment.containsMatchIn(v)} ?: return null
            val discounts=adjustment.findAll(discountText).toList().map {Money.parse(it.groupValues[1])?.minor ?: return null}
            if(discounts.size !in 1..6)return null
            if(adjustment.replace(discountText,"").any(Char::isDigit))return null
            var remaining=order-paid
            for(v in discounts){if(v<0 || v>remaining)return null;remaining-=v}
            if(remaining!=0L)return null
        } else if(order!=paid)return null
        // Equal-valued independent debits are still independent rows. Neither the
        // order amount nor an explained offer may hide another signed amount.
        val signed=Regex("[+\\-−]\\s*[¥￥]?\\s*\\d+(?:\\.\\d{1,2})?")
        for(i in lines.indices) {
            if(i==main.single() || lines[i]==discountText || label(lines[i],"优惠信息"))continue
            if(signed.containsMatchIn(lines[i]) && (lines[i].contains('¥') || lines[i].contains('￥') ||
                    Regex("^[+\\-−]\\s*\\d+\\.\\d{1,2}$").matches(lines[i])))return null
        }
        return Receipt(lines.joinToString("\n"),paid,order,merchant,card,tail,at,main.single())
    }
}
