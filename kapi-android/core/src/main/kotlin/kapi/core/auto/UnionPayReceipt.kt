package kapi.core.auto

import kapi.core.llm.Money

/** A UnionPay debit statement is not a cashier success caption. Require the entire
 * posted-consumption structure, keeping its actual payee separate from the channel. */
object UnionPayReceipt {
    const val PACKAGE="com.unionpay"
    const val ACTIVITY="com.unionpay.activity.react.UPActivityReactNative"
    const val TITLE="银联交易详情"
    const val APP_TITLE="云闪付交易详情"
    fun hasTitle(text:String) = TITLE in text || APP_TITLE in text
    private val reference=Regex("[0-9a-zA-Z_-]{8,64}")
    private val offerTerms=Regex("""(?:至高|最高)\s*\d{1,4}(?:\.\d{1,2})?\s*元|(?:日享|每日限|限)\s*\d{1,2}\s*笔""")
    private const val number="(?:\\d{1,3}(?:,\\d{3})+|\\d{1,10})(?:\\.\\d{1,2})?"
    private val debit=Regex("^(?:[-−]\\s*[¥￥]|支出\\s*[¥￥]?)\\s*($number)\\s*元?$")
    private val amount=Regex("^[¥￥]?\\s*($number)\\s*元?$")
    private val adjustment=Regex("[-−]\\s*[¥￥]\\s*($number)")
    private val cardPattern=Regex("^.{2,40}(?:银行|信用社).*(?:储蓄卡|借记卡|信用卡|银行卡)\\s*[\\[(（【](?:尾号)?(\\d{4})[\\])）】]$")
    private val fields=listOf("收款方","卡号","交易时间","订单金额","交易类别","受理网络","优惠信息")
    private val orderFields=listOf("收款方","付款方式","订单时间","订单金额","当前状态","订单描述","订单编号","商户订单号","优惠信息")
    private val forbidden=listOf("输入支付密码","输入短信验证码","风险提示","远程控制","确认付款","确认支付","待支付","待付款","未支付","处理中","失败","撤销","退款","退货","预授权","聊天记录","按住说话","交易列表","交易记录","全部交易","首页","我的银行卡","搜索交易","付款码","收款码","扫一扫","总资产","可用余额","筛选","USD","JPY","HKD","EUR","GBP","美元","日元","港币","欧元","英镑","日圆","円","$")
    data class Receipt(val text:String,val paidMinor:Long,val orderMinor:Long,val merchant:String,
        val card:String,val tail:String,val paidAt:Long,val paidRow:Int,
        val product:String?=null,val orderId:String?=null,val merchantOrderId:String?=null) {
        // The network statement has no order number. Require the full shared
        // evidence, and reject inconsistent references if both views have them.
        fun sameDebit(other:Receipt):Boolean =
            paidMinor==other.paidMinor && orderMinor==other.orderMinor && paidAt==other.paidAt &&
                merchant==other.merchant && card==other.card &&
                (orderId==null || other.orderId==null ||
                    orderId==other.orderId && merchantOrderId==other.merchantOrderId)
        // Order references distinguish two otherwise identical debits. They
        // are local evidence, never a globally authoritative payment ID.
        fun orderFingerprint():String? = orderId?.let {
            "union/v1/"+AutoBook.fnv1a64(listOf(it,merchantOrderId,paidAt,paidMinor,orderMinor,merchant,card).joinToString("\n"))
        }
    }
    private fun label(row:String,name:String)=row==name || row.startsWith("$name ") || row.startsWith("$name:") || row.startsWith("$name：")
    fun candidate(text:String):Boolean {
        val lines=ScreenFields.collapse(text.lines())
        val app=APP_TITLE in lines
        return (app || TITLE in lines) && (if(app)orderFields else fields).count {name->lines.any {label(it,name)}}>=2 &&
            forbidden.none {text.contains(it,ignoreCase=true)}
    }
    fun read(text:String):Receipt? {
        if(!hasTitle(text))return null
        if(text.length>8000 || forbidden.any {text.contains(it,ignoreCase=true)} || ReceiptCurrency.unsupportedSettlement(text))return null
        val lines=ScreenFields.collapse(text.lines())
        val currencyFields=Regex("^(?:交易币种|结算币种|币种)[ :：]+(.+)$",RegexOption.IGNORE_CASE)
        if(lines.mapNotNull {currencyFields.matchEntire(it)?.groupValues?.get(1)}.any {it !in setOf("人民币","CNY","RMB")})return null
        if(lines.count {it==TITLE || it==APP_TITLE}!=1 || lines.size !in 8..120)return null
        val app=APP_TITLE in lines
        if(app && listOf("转账","还款","理财","提现","红包","待收款","已关闭","已取消","充值到余额").any(text::contains))return null
        val main=lines.indices.filter {debit.matches(lines[it])}
        if(main.size!=1)return null
        val paid=Money.parse(debit.matchEntire(lines[main.single()])!!.groupValues[1])?.minor ?: return null
        if(paid<=0)return null
        val direction=if(!app)ScreenFields.orientation(lines) else if(lines.indexOf(APP_TITLE)<main.single())
            ScreenFields.Orientation.VALUE_AFTER_LABEL else ScreenFields.Orientation.VALUE_BEFORE_LABEL
        fun field(name:String,accept:(String)->Boolean):String? {
            val pos=lines.indices.singleOrNull {label(lines[it],name)} ?: return null
            if(!app)return ScreenFields.valueNear(lines,name,direction,accept)
            // Never borrow a neighbouring field if the value is missing on an order page.
            val value=if(lines[pos]==name)lines.getOrNull(pos+if(direction==ScreenFields.Orientation.VALUE_AFTER_LABEL)1 else -1)
                else lines[pos].drop(name.length+1).trim()
            return value?.takeIf {v->orderFields.none {label(v,it)} && accept(v)}
        }
        val merchant=field("收款方") {v->v.length in 2..80 && ScreenFields.isUsableValue(v) &&
            !MerchantName.isInterfaceLabel(v) && fields.none {label(v,it)} && !amount.matches(v) && v.any(Char::isLetter)} ?: return null
        val card=field(if(app)"付款方式" else "卡号",cardPattern::matches) ?: return null
        val tail=cardPattern.matchEntire(card)!!.groupValues[1]
        val timestamp=field(if(app)"订单时间" else "交易时间") {TransactionTime.timestamp(it)!=null} ?: return null
        val at=TransactionTime.timestamp(timestamp) ?: return null
        var product:String?=null
        var orderId:String?=null
        var merchantOrderId:String?=null
        if(app) {
            if(field("当前状态") {it=="交易成功" || it=="支付成功"}==null)return null
            orderId=field("订单编号",reference::matches) ?: return null
            merchantOrderId=field("商户订单号",reference::matches) ?: return null
            if(lines.any {label(it,"订单描述")})
                product=field("订单描述") {it.length in 1..160 && ScreenFields.isUsableValue(it)} ?: return null
        } else if(field("交易类别") {it=="消费"}==null || field("受理网络") {it=="银联"}==null)return null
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
            // Marketing caps and uses per day are not amounts paid. Other
            // unexplained digits still invalidate the entire reconciliation.
            val residual=offerTerms.replace(adjustment.replace(discountText,""),"")
            if(residual.any(Char::isDigit) || residual.any {it in "+-−¥￥"})return null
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
        return Receipt(lines.joinToString("\n"),paid,order,merchant,card,tail,at,main.single(),product,orderId,merchantOrderId)
    }
}
