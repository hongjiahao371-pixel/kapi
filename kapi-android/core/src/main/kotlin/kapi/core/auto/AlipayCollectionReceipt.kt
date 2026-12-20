package kapi.core.auto

import kapi.core.llm.Money

/** An Alipay merchant QR credit, not an outgoing scan or a transfer.
 * Only repair chrome on the complete merchant-service layout. Never infer
 * a payer, amount sign, account number or settlement time from neighbouring text. */
internal object AlipayCollectionReceipt {
    private val title=Regex("""[く〈‹< ]*账单详[羊]?[情惰]""")
    private val masked=Regex("""\*{1,6}[\p{IsHan}a-zA-Z]{1,8}|[\p{IsHan}a-zA-Z]{1,8}\*{1,6}""")
    private val credit=Regex("""\+\s*[¥￥]?\s*(?:\d{1,9}|\d{1,3}(?:,\d{3}){1,2})\.\d{2}元?""")
    private val created=Regex("""创建时间[ :：]+(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2})""")
    private val method=Regex("""收款方式[ :：]+账户余[额颜][>›〉]?""")
    private val product=Regex("""商品说明[ :：]+收[钱线]码收款""")
    private val category=Regex("""账单分类[ :：]+[|丨]?收入[>›〉]?""")
    private val blocked=listOf("失败","关闭","取消","撤销","未成功","未支付","待付","待收","处理中","退款","转账",
        "付款方式","支付方式","支出","支付时间","收款时间","到账时间","聊天记录","账单列表","发送给朋友","选择聊天","加载中")
    data class Credit(val text:String,val payer:String,val amount:Long)

    fun read(pkg:String?,text:String):Credit? {
        if(pkg!=AlipayPaymentResult.PACKAGE || text.length>8000 || "支付宝商家服务" !in text ||
            "收款记录" !in text || "收款明细" !in text || blocked.any(text::contains))return null
        val lines=ScreenFields.collapse(text.lines())
        if(lines.size !in 10..40 || !title.matches(lines[0]) || !masked.matches(lines[1]) ||
            !credit.matches(lines[2]) || lines[3] !in setOf("交易成功","交易戌功") ||
            !method.matches(lines[5]) || !product.matches(lines[6]))return null
        val stamp=created.matchEntire(lines[4])?.groupValues?.get(1) ?: return null
        if(TransactionTime.timestamp(stamp)==null)return null
        val money=Money.parse(lines[2])?.minor?.takeIf {it>0} ?: return null
        val tail=lines.drop(7)
        if(tail.none {it.startsWith("支付宝商家服务") && it.endsWith("收款记录")} ||
            tail.none {it.startsWith("账单管理")} || tail.count(category::matches)!=1 ||
            tail.any {line-> PaymentGate.hasAmount(line) || PaymentGate.hasStrongVerb(line) ||
                listOf("创建时间","交易状态","当前状态","商品说明","收款方式","账单详情").any(line::startsWith)})return null
        val rows=lines.toMutableList()
        rows[0]="账单详情"
        rows[3]="交易成功"
        rows[5]="收款方式 账户余额"
        rows[6]="商品说明 收钱码收款"
        return Credit(rows.joinToString("\n"),lines[1],money)
    }
}
