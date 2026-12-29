package kapi.core.auto

import kapi.core.llm.Money
import kapi.core.llm.ScreenshotBillParser

/** Wallet field evidence. Never authorizes a page on its own. */
object WalletReceiptRecognition {
    private val labels = setOf("当前交易状态","当前状态","交易状态","支付状态","付款状态","退款状态","状态")
    private val negative = setOf("支付失败","付款失败","交易失败","扣款失败","待付款","待支付","等待付款","等待支付",
        "未支付","尚未支付","未付款","支付中","支付处理中","付款处理中","交易处理中","处理中","确认付款","确认支付",
        "交易关闭","交易已关闭","订单已关闭","订单取消","已关闭","已取消","取消支付","超时关闭","退款处理中","待收款","等待收款","未收款","支付已取消","已取消支付","支付已关闭","付款中","交易取消",
        "支付未成功","付款未成功","交易未成功","订单待支付","订单待付款","等待买家付款","支付超时","付款超时","订单已取消")
    private val refunds = setOf("已退款","退款成功","全额退款","已全额退款")
    private val partial = setOf("部分退款","已部分退款","部分退款成功")
    private val names = setOf("商户全称","商家名称","商户名称","收款商户","商户","收款方全称","收款方")
    private val metadata = setOf("商品","商品说明","商品名称","商品描述","交易说明","备注","说明","交易类别","账单分类",
        "付款方式","支付方式","付款账户","收款账户","支付账户","收单机构","清算机构","支付服务商","经营者","受理机构","支付渠道","处理进度","退款原因","转账备注")
    private val fields = ScreenFields.FIELD_LABELS.toSet() + labels + names + metadata
    private val statusAmount = Regex("""^(.{2,12}?)\s*[¥￥]\s*\d[\d,]*(?:\.\d{1,2})?元?$""")
    private val debit = Regex("""^(?:支出\s*[-−]?|[-−])\s*[¥￥]?\s*(\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?元?$""")
    private val refundAmount = Regex("""^[¥￥]?\s*(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?元?$""")
    private val bank = Regex("""^(?:(?:.*银行|.*信用社).*卡.*|银行卡|储蓄卡|信用卡|支付宝余额|余额|微信支付|支付宝)$""")
    private fun key(line:String) = line.takeWhile { it !in ":： \t" }
    private fun value(line:String) = line.drop(key(line).length).trimStart(':','：',' ','\t')
    private fun offsets(order:ScreenFields.Orientation?) = when(order) {
        ScreenFields.Orientation.VALUE_AFTER_LABEL -> listOf(1)
        ScreenFields.Orientation.VALUE_BEFORE_LABEL -> listOf(-1)
        null -> listOf(1,-1)
    }
    data class Status(val blocked:Boolean=false,val partialRefund:Boolean=false,val settled:String?=null,val refunded:Boolean=false)

    /** Check before completion adapters can strip a conflicting field or revive an old draft. */
    fun status(pkg:String?, lines:List<String>):Status {
        if(pkg !in WalletPaymentCompletion.packages)return Status()
        return scan(lines)
    }

    internal fun separateRefund(lines:List<String>):Boolean {
        if (lines.none { it.startsWith("退款状态") }) return false
        val state = scan(lines)
        if (state.blocked || !state.refunded || state.partialRefund) return false
        val orientation = ScreenFields.orientation(lines)
        return ScreenFields.valueNear(lines, "退款状态", orientation) { it=="已退款" || it=="退款成功" }!=null &&
            ScreenFields.valueNear(lines, "退款时间", orientation) { TransactionTime.timestamp(it)!=null }!=null &&
            ScreenFields.valueNear(lines, "退款方式", orientation)!=null
    }

    private fun scan(lines:List<String>):Status {
        val order=ScreenFields.orientation(lines)
        val steps=offsets(order)
        var paid:String?=null
        var refunded=false
        var part=false
        var outgoing=false
        var credit=false
        for((i,line) in lines.withIndex()) {
            if(debit.matches(line))outgoing=true
            if(line.startsWith("+") || line.startsWith("收入"))credit=true
            val labeled=key(line) in labels
            val candidates=when {
                labeled && value(line).isNotBlank() -> listOf(value(line))
                labeled -> steps.mapNotNull {lines.getOrNull(i+it)}
                // A note or product can literally say 待支付 or 支付成功.
                steps.any { step ->
                    val adjacent=lines.getOrNull(i-step)?.trimEnd(':','：')
                    adjacent in metadata && (order!=null || step==1 ||
                        lines.getOrNull(i+2)?.let {key(it) in fields}!=false)
                } -> continue
                else -> listOf(line)
            }
            for(raw in candidates) {
                val clean=raw.trimEnd('。','!','！','.')
                val s=statusAmount.matchEntire(clean)?.groupValues?.get(1) ?: clean
                when {
                    s in negative -> return Status(blocked=true)
                    s in refunds -> refunded=true
                    s in partial -> part=true
                    PaymentGate.isSettledStatusLine(s) -> paid=s
                }
            }
        }
        // A returned debit is never a second expense. Standalone refund receipts
        // continue through the independent credit / refund-ID and time checks.
        val separate=credit || lines.any {it=="退款详情" || key(it) in setOf("退款金额","实际退款","到账金额","已退款金额")}
        return Status(refunded && (outgoing || !separate || part),part,paid,refunded)
    }

    /** Keep the gross debit plus separate credit model. Only a verified, labelled
     * refund component of ONE original debit may be omitted from amount parsing. */
    fun originalPayment(text:String):String? {
        if(!text.contains("部分退款"))return null
        val rows=ScreenFields.collapse(text.lines())
        val status=scan(rows)
        if(!status.partialRefund || status.blocked || !rows.any {it=="账单详情" || it=="交易详情" || it=="支付详情"} ||
            ReceiptCurrency.unsupportedSettlement(text) ||
            rows.none { it in partial || key(it) in labels && value(it) in partial } ||
            listOf("付款方式","支付方式").none { method ->
                ScreenFields.valueNear(rows,method,ScreenFields.orientation(rows)) {v -> v.isNotBlank() && key(v) !in fields &&
                    !PaymentGate.hasAmount(v) && !PaymentGate.isSettledStatusLine(v) && v !in partial }!=null
            } ||
            TransactionTime.resolve(text,0,"EXPENSE").let {it.requiresReview || it.source!="PAYMENT"})return null
        val main=rows.indices.singleOrNull {debit.matches(rows[it])} ?: return null
        val amount=Money.parse(rows[main])?.minor ?: return null
        val label=rows.indices.singleOrNull {key(rows[it]) in setOf("退款金额","已退款金额","实际退款")} ?: return null
        val inline=value(rows[label])
        val cell=if(inline.isNotBlank())label else offsets(ScreenFields.orientation(rows))
            .map {label+it}.singleOrNull {it in rows.indices && refundAmount.matches(rows[it])} ?: return null
        val refund=if(cell==label)inline else rows[cell]
        if(!refundAmount.matches(refund) || (Money.parse(refund)?.minor ?: 0L) !in 1 until amount)return null
        if(rows.indices.any {it!=main && it!=cell && PaymentGate.hasAmount(rows[it])})return null
        return rows.filterIndexed {i,_-> i!=label && i!=cell}.map { if(it in partial || key(it) in labels && value(it) in partial) "" else it }.joinToString("\n")
    }

    data class Merchant(val name:String?,val conflict:Boolean=false)
    private fun valid(s:String):Boolean = s.length in 2..100 && s.any(Char::isLetter) &&
        s.none {it in "¥￥$:：" || it.isISOControl()} && ScreenFields.isUsableValue(s) &&
        !MerchantName.isInterfaceLabel(s) && !MerchantName.isMetadataRow(s) && !MerchantName.isFundingValue(s) && key(s) !in fields && !bank.matches(s) &&
        s !in negative && s !in refunds && s !in partial && !PaymentGate.isSettledStatusLine(s) &&
        !PaymentGate.hasAmount(s) && !s.contains("加载中")

    fun hasMerchantConflict(raw:String):Boolean {
        if(raw.length>8000 || !PaymentPageIdentity.isDetail(raw))return false
        val rows=ScreenFields.collapse(raw.lines())
        return MerchantConsensus.storeConflict(raw) || rows.any {key(it) in names} && merchant(null,rows,null,0).conflict
    }

    fun merchant(pkg:String?,lines:List<String>,fallback:String?,amount:Long):Merchant {
        val order=ScreenFields.orientation(lines)
        val allowed=when(pkg) {
            WechatPaymentResult.PACKAGE -> names-setOf("收款方","收款方全称")
            AlipayPaymentResult.PACKAGE -> names-setOf("商户","收款商户")
            else -> names
        }
        val explicit=linkedSetOf<String>()
        val excluded=mutableSetOf<String>()
        var ambiguous=false
        for((i,row) in lines.withIndex()) {
            val k=key(row)
            if(k !in allowed && k !in metadata)continue
            val inline=value(row)
            val options=if(inline.isNotEmpty())listOf(inline) else offsets(order).mapNotNull {step->
                lines.getOrNull(i+step)?.takeUnless {key(it) in fields}
            }
            if(k in metadata) {
                if(options.size==1)excluded.add(options.single())
                continue
            }
            val candidates=options.filter(::valid).distinct()
            if(candidates.size>1)ambiguous=true
            explicit.addAll(candidates)
        }
        // Reversed Alipay accessibility trees end in status, spoken amount, store.
        // Require all three and a dated detail; never let the legal entity override
        // a verified storefront or let an arbitrary adjacent node become its name.
        val prefix=lines.firstOrNull()?.takeIf {key(it)=="商户全称" && value(it).isNotBlank()}?.let(::value)
        if((pkg==AlipayPaymentResult.PACKAGE || pkg==null && prefix!=null) && order==ScreenFields.Orientation.VALUE_BEFORE_LABEL &&
            lines.getOrNull(if(prefix==null)0 else 1)=="账单详情" && lines.size>=5 && lines[lines.size-3]=="交易成功" &&
            lines[lines.size-2].startsWith("支出") && debit.matches(lines[lines.size-2]) &&
            lines.any {it=="支付时间"} && lines.any {it=="付款方式"} &&
            lines.count {it=="收款方全称"}==1 &&
            lines.drop(if(prefix==null)0 else 1).none {key(it) in names && key(it)!="收款方全称"} &&
            !ambiguous && explicit.isNotEmpty()) {
            val price=amount.takeIf { it>0 } ?: debit.matchEntire(lines[lines.size-2])
                ?.groupValues?.get(1)?.let { Money.parse(it)?.minor } ?: 0
            val store=ScreenshotBillParser.verifiedHeading(lines.asReversed().joinToString("\n"),price)
            if(store!=null && valid(store) && store !in excluded) {
                if(prefix!=null && prefix!=store)return Merchant(null,true)
                return Merchant(store)
            }
        }
        // WeChat business receipts show the shop over the signed price and the
        // legal entity below. A payment processor or product is not a shop. Read
        // the same price slot on both the visual and reversed accessibility path.
        if(pkg==WechatPaymentResult.PACKAGE && !ambiguous && amount>0 &&
            (explicit.isEmpty() || lines.any { key(it)=="商户全称" }) &&
            lines.none { key(it) in setOf("商户名称","商家名称","收款商户","商户","收款方全称","收款方") } &&
            lines.any {key(it)=="当前状态"} && lines.any {key(it)=="支付时间"} &&
            lines.any {key(it) in setOf("支付方式","付款方式")} && lines.any {key(it)=="交易单号"}) {
            val at=lines.indexOfFirst {debit.matches(it)}
            val reversed=at>=0 && lines.indexOfFirst {key(it)=="当前状态"}<at
            val ordered=if(reversed)lines.asReversed() else lines
            val index=ordered.indexOfFirst {debit.matches(it)}
            if(index in 1..4 && ordered.take(index-1).all {
                    it=="账单详情" || MerchantName.isDetailNavigationRow(it) || key(it)=="商户全称" || it=="返回"
                }) {
                val title=ScreenshotBillParser.verifiedHeading(ordered.joinToString("\n"),amount)
                if(title!=null && valid(title) && title !in excluded) {
                    if(explicit.isEmpty())return Merchant(title)
                    val legal=explicit.filterNot {it==title}.singleOrNull()
                    if(legal!=null && (legal.endsWith("公司") || legal.endsWith("经营部") ||
                        "个体工商户" in legal || legal.startsWith("商户_")) &&
                        (MerchantConsensus.specific(title) || MerchantName.platform(title)!=null &&
                            (MerchantName.branchFromProduct(lines,title)!=null ||
                                WechatMerchantLayout.platformOrder(ordered,title,legal))))return Merchant(title)
                }
            }
        }
        // Geometry/OCR already prepends a verified visible store as 商户全称.
        // Keep that title alongside its legal payee, but never pick among conflicting stores.
        val heading=if(explicit.size>1 || pkg==WechatPaymentResult.PACKAGE && explicit.isEmpty())
            ScreenshotBillParser.verifiedHeading(lines.joinToString("\n"),amount)?.takeIf {valid(it) && it !in excluded} else null
        if(!ambiguous && explicit.size==2 && heading in explicit &&
            lines.take(2).any {key(it)=="商户全称" && value(it)==heading} &&
            lines.drop(2).any {key(it) in setOf("商户全称","收款方全称")})return Merchant(heading)
        if(ambiguous || explicit.size>1)return Merchant(null,true)
        return Merchant(explicit.singleOrNull() ?: heading ?: fallback?.takeUnless {
            it in excluded || MerchantName.isInterfaceLabel(it) || MerchantName.isMetadataRow(it) || MerchantName.isFundingValue(it) || bank.matches(it) || key(it) in labels || it in negative
        })
    }
}
