package kapi.core.auto

import kapi.core.auto.ReceiptEvidence.Assessment
import kapi.core.auto.ReceiptEvidence.Confidence
import kapi.core.auto.ReceiptEvidence.Field

/**
 * Interpret an already accepted receipt. This never supplies a payment, invents a
 * storefront, changes the transaction identity, or grants permission to post.
 */
object WechatMerchantLayout {
    enum class Kind { PROFILE, PLATFORM, DIRECT, QR, PEER, REFUND, OTHER }
    private val price = Regex("""[+\-−]\s*[¥￥]?\s*\d+(?:,\d{3})*(?:\.\d{1,2})?""")
    private val status = Regex("""当前状态[ :：]*支付成功""")
    private val companySuffix = listOf("股份有限公司", "有限责任公司", "有限公司")
    private val reference = Regex("""[a-zA-Z0-9][a-zA-Z0-9_-]{10,78}[a-zA-Z0-9]""")
    private val forbidden = listOf("门店","店铺","商家名称","商户名称","收款方","收款商户",
        "商品名称","商品说明","标价","原币","汇率","转账单号","交易列表","账单列表","待支付","退款","已退还")
    private val legalLabels = listOf("商户全称")
    private val methodLabels = listOf("付款方式","支付方式")
    private val providerLabels = listOf("交易单号","微信支付交易单号")
    private val topUp = Regex("""(?:会员卡|储值卡|预付卡|卡|账户余额|余额)充值(?:订单)?""")

    /** A stored-value top-up gives no evidence of the goods later purchased. */
    fun storedValue(text: String): Boolean =
        "充值" in text && "商品" in text &&
            NoteComposer.productText(text)?.let { topUp.matches(it.filterNot(Char::isWhitespace)) } == true

    private val businessName = Regex("""[一-鿿a-z0-9]{2,36}(?:\([一-鿿a-z0-9]{2,16}\))?""")
    fun sameCompany(name:String,full:String):Boolean {
        val title=MerchantConsensus.key(name)
        val legal=MerchantConsensus.key(full)
        return title.length in 4..40 && MerchantConsensus.specific(name) && MerchantConsensus.specific(full) &&
            businessName.matches(title) &&
            (legal==title || companySuffix.any { legal==title+it })
    }

    // The faint information badge may join the wallet's OCR box. This is
    // evidence to retry or ask, never evidence to select a wallet by itself.
    private val damagedWallet = Regex("""(?:微信)?零[一-鿿]{1,4}(?:[(（]?[OiIo0①ⓘ1][)）]?)?""")
    fun unclearWallet(method:String):Boolean {
        val compact=method.filterNot(Char::isWhitespace)
        return ("零钱" in compact || damagedWallet.matches(compact)) && compact !in setOf("零钱","零钱通","微信零钱","微信零钱通")
    }

    data class Layout(val kind: Kind, val amountRow: Int = -1)

    fun read(lines: List<String>, name: String): Layout {
        if (lines.any { it.startsWith("退款状态") || it.startsWith("退款方式") || it=="退款成功" })
            return Layout(Kind.REFUND)
        if (lines.any { it.startsWith("微信红包") || it.startsWith("转账-") ||
                it.startsWith("转账单号") || it.startsWith("对方账户") }) return Layout(Kind.PEER)
        if (lines.any { WechatQrCounterparty.isLabel(it) || it.startsWith("扫二维码付款") ||
                it.startsWith("扫码付款") }) return Layout(Kind.QR)
        val at = lines.indices.singleOrNull { price.matches(lines[it]) } ?: return Layout(Kind.OTHER)
        if (at !in 1..14 || lines[at].startsWith('+')) return Layout(Kind.OTHER)
        if (lines[at-1]=="交易详情" && lines.getOrNull(at+1)==name)
            return Layout(Kind.PROFILE, at)
        if (lines[at-1] != name) return Layout(Kind.OTHER)
        return Layout(if (MerchantName.platform(name)!=null) Kind.PLATFORM else Kind.DIRECT, at)
    }

    private fun cell(rows: List<String>, labels: List<String>): String? {
        val i = rows.indices.singleOrNull { index -> labels.any { rows[index].startsWith(it) } } ?: return null
        val row = rows[i]
        val label = labels.first(row::startsWith)
        if (row==label) return rows.getOrNull(i+1)
        if (row[label.length] !in " :：") return null
        return row.drop(label.length).trimStart(' ',':','：')
    }

    // Existing OCR drafts have no pixels left. A damaged heading is usable
    // only between product and acquirer, with the full legal entity exactly
    // repeating the title plus a corporate suffix. Never alter saved text.
    private val legalRow = Regex("""商户[一-鿿]称[ :：]+(.+)""")
    private fun directCells(rows:List<String>, name:String):List<String>? {
        val i=rows.indices.singleOrNull { rows[it].startsWith("商户全称") || legalRow.matches(rows[it]) } ?: return null
        if (rows[i].startsWith("商户全称")) return rows
        val company=legalRow.matchEntire(rows[i])?.groupValues?.get(1) ?: return null
        if (i<1 || !rows[i-1].startsWith("商品 ") || rows.getOrNull(i+1)?.startsWith("收单机构 ")!=true ||
            rows.count { it.startsWith("收单机构") }!=1 ||
            companySuffix.none { company==name+it } || !sameCompany(name,company)) return null
        return rows.toMutableList().apply { this[i]="商户全称 "+company }
    }

    private fun productBeforeCompany(rows:List<String>):String? {
        if (rows.count { it.startsWith("商品") }!=1 || rows.count { it.startsWith("商户全称") }!=1) return null
        val product = rows.indexOfFirst { it.startsWith("商品") }
        val end = rows.indexOfFirst { it.startsWith("商户全称") }
        if (end-product !in 1..4) return null
        return rows.subList(product,end).joinToString("").removePrefix("商品")
            .trimStart(' ',':','：').filterNot(Char::isWhitespace)
            .takeIf { it.isNotBlank() }
    }

    private fun orderFor(item:String,name:String):Boolean {
        val platform = MerchantName.platform(name) ?: return false
        val prefix = item.substringBefore(':').substringBefore('：')
        if (!prefix.endsWith("订单") || MerchantName.platform(prefix.removeSuffix("订单"))!=platform) return false
        val ref = item.drop(prefix.length).trimStart(':','：')
        if (!reference.matches(ref) || ref.none(Char::isDigit)) return false
        return true
    }

    // Native nodes lack the synthetic heading that OCR adds. Keep the
    // platform WEAK and never assume the legal payee is its storefront.
    internal fun platformOrder(lines:List<String>,name:String,legal:String):Boolean {
        val layout=read(lines,name)
        if (layout.kind!=Kind.PLATFORM || lines.any { row->forbidden.any(row::contains) } ||
            lines.take(layout.amountRow-1).any { it.startsWith("商户全称") }) return false
        val rows=lines.drop(layout.amountRow+1)
        if (cell(rows,legalLabels)!=legal || !MerchantConsensus.specific(legal) ||
            companySuffix.none(legal::endsWith)) return false
        return orderFor(productBeforeCompany(rows) ?: return false,name)
    }

    private val orderContinuation=Regex("[A-Za-z0-9_-]+")
    private val otherPayeeLabels=listOf("商家全称","商户简称","收款人","商家信息","商店名称","商户名","商家名","商家简称")
    private val orderCell=Regex("""[|丨｜]?商户单号[:：]?([A-Za-z0-9_-]{12,80})""")
    // A merchant reference can wrap over multiple OCR lines. Compare the entire
    // product cell to the separately labelled order, never to a prefix. This is
    // evidence for the displayed platform, never a payment ID or a store name.
    fun repeatedOrderReference(lines:List<String>,amountRow:Int):String? {
        val product=lines.indices.singleOrNull {lines[it].startsWith("商品")} ?: return null
        val end=(product+1 until lines.size).firstOrNull {lines[it].startsWith("收单机构") ||
            methodLabels.any(lines[it]::startsWith)} ?: return null
        val order=(end until lines.size).singleOrNull {lines[it].startsWith("商户单号")} ?: return null
        if(product<=amountRow+2 || end-product>4)return null
        fun ref(cell:String)=orderCell.matchEntire(cell.filterNot(Char::isWhitespace))?.groupValues?.get(1)
        val item=ref(lines.subList(product,end).joinToString("").removePrefix("商品").trimStart(' ',':','：')) ?: return null
        val rest=lines.drop(order+1).take(2).takeWhile(orderContinuation::matches)
        return item.takeIf { it.any(Char::isDigit) && ref(lines[order]+rest.joinToString(""))==it }
    }

    // A marketplace can repeat its own name in the labelled product and
    // provide two DIFFERENT numbers for the order and the wallet payment.
    // The product itself is never promoted to a shop or used as an identity.
    private val appProduct=Regex("""([一-鿿·]{3,26})[-－—]([一-鿿]{2,6})(?i:app)[-－—]([0-9]{12,40})""")
    private fun platformProduct(rows:List<String>,name:String,provider:String):Boolean {
        val product=rows.indexOfFirst { it.startsWith("商品") }
        val acquirer=rows.indices.singleOrNull { rows[it].startsWith("收单机构") } ?: return false
        val method=rows.indices.singleOrNull { i->methodLabels.any(rows[i]::startsWith) } ?: return false
        val payment=rows.indexOfFirst { row->providerLabels.any(row::startsWith) }
        val order=rows.indices.singleOrNull { rows[it].startsWith("商户单号") } ?: return false
        if(product<2 || acquirer-product !in 1..4 || acquirer>=method || method>=payment || payment>=order ||
            rows.any { "加载中" in it } || MerchantName.branchFromProduct(rows,name)!=null) return false
        val value=rows.subList(product,acquirer).joinToString("").removePrefix("商品").trimStart(' ',':','：')
        val m=appProduct.matchEntire(value) ?: return false
        if(m.groupValues[2]!=MerchantName.platform(name) || m.groupValues[3]==provider ||
            MerchantName.platform(m.groupValues[1])!=null || !MerchantConsensus.specific(m.groupValues[1]))return false
        val ref=cell(rows,listOf("商户单号")) ?: return false
        return reference.matches(ref) && ref.any(Char::isDigit) && ref!=provider
    }

    // Only a real, independently labelled field BELOW the debit may corroborate
    // its heading. The geometry reader may prepend a synthetic merchant label.
    fun corroboration(e: Assessment, name: String, layout: Layout = read(e.text.lines(), name)): MerchantConsensus.Proof? {
        if (layout.kind !in setOf(Kind.PLATFORM,Kind.DIRECT) ||
            e.packageName!=WechatPaymentResult.PACKAGE || !e.strictDetailProof || !e.detail || e.completion ||
            !e.canPrompt || e.identity?.direction!="EXPENSE" || e.fact(Field.MERCHANT).value!=name ||
            e.fact(Field.MERCHANT).confidence==Confidence.CONFLICT ||
            e.merchantProof?.grade==MerchantConsensus.Grade.CONFLICT ||
            e.reviewFields.any { it!=Field.MERCHANT } ||
            e.fact(Field.CURRENCY).value!="CNY" || e.fact(Field.ORIGINAL_AMOUNT).value!=null ||
            e.time?.source!="PAYMENT" || e.time.precision!="SECOND" || e.time.requiresReview ||
            listOf(Field.STATUS,Field.PAID_AMOUNT,Field.ACCOUNT,Field.PAYMENT_TIME,Field.CURRENCY,Field.PAYMENT_ID)
                .any { e.fact(it).confidence!=Confidence.VERIFIED }) return null
        val lines = MerchantConsensus.withoutReview(e.text).lines()
        val at = layout.amountRow
        if (lines.getOrNull(at-1)!=name || lines.any { row -> forbidden.any(row::contains) } ||
            lines.take(at-1).any { row -> row.startsWith("商户全称") &&
                MerchantConsensus.key(row.removePrefix("商户全称").trimStart(' ',':','：')) != MerchantConsensus.key(name) }) return null
        val rows = lines.drop(at+1)
        if (rows.isEmpty() || !(status.matches(rows[0]) ||
                rows[0]=="当前状态" && rows.getOrNull(1)=="支付成功") ||
            rows.count { it.startsWith("当前状态") }!=1 ||
            rows.count { it.startsWith("支付时间") || it.startsWith("付款时间") }!=1 ||
            rows.count { it.startsWith("商品") }!=1 || cell(rows,methodLabels).isNullOrBlank() ||
            lines.count { row -> providerLabels.any(row::startsWith) }!=1) return null
        // Standard WeChat detail: the platform itself is the only named payee.
        // The processor is not the shop. Preserve weak evidence for batch and
        // automatic entry; this proof is used only for explicit single review.
        if (layout.kind==Kind.PLATFORM && rows.none { it.startsWith("商户全称") } &&
            MerchantName.platform(name)!=null && e.verdict==ReceiptEvidence.Verdict.READY &&
            e.merchantProof?.grade==MerchantConsensus.Grade.WEAK &&
            e.fact(Field.MERCHANT).confidence==Confidence.VERIFIED &&
            MerchantConsensus.OCR_REVIEW !in e.text &&
            lines.none { row -> otherPayeeLabels.any(row::startsWith) } &&
            lines.mapNotNull(MerchantName::platform).distinct().singleOrNull()==MerchantName.platform(name)) {
            if (platformProduct(rows,name,e.identity.provider.substringAfter(':')))
                return MerchantConsensus.Proof(MerchantConsensus.Grade.CORROBORATED,"标题与商品平台标识一致，按平台名称记录",true)
            val referenceId=repeatedOrderReference(lines,at) ?: return null
            val providerRow=rows.indexOfFirst { row -> providerLabels.any(row::startsWith) }
            if (reference.matches(referenceId) && referenceId!=e.identity.provider.substringAfter(':') &&
                rows.indexOfLast { it.startsWith("商户单号") }>providerRow &&
                rows.indexOfFirst { it.startsWith("商品") }<providerRow)
                return MerchantConsensus.Proof(MerchantConsensus.Grade.CORROBORATED,"商户单号一致，按平台名称记录",true)
            return null
        }
        val cells = if(layout.kind==Kind.DIRECT) directCells(rows,name) ?: return null else rows
        val full = cell(cells,legalLabels) ?: return null
        val legal = MerchantConsensus.key(full)
        if (!MerchantConsensus.specific(full) || legal.any { it in "*•●" }) return null
        val item = productBeforeCompany(cells) ?: return null
        if (layout.kind==Kind.DIRECT) {
            if (!sameCompany(name,full) ||
                item.contains("平台商户") || MerchantName.branchFromProduct(lines,name)!=null) return null
            return MerchantConsensus.Proof(MerchantConsensus.Grade.CORROBORATED,"标题与商户全称吻合",true)
        }
        if (MerchantConsensus.OCR_REVIEW in e.text || e.verdict!=ReceiptEvidence.Verdict.READY ||
            MerchantName.platform(full)!=null || companySuffix.none(legal::endsWith) ||
            e.fact(Field.MERCHANT).confidence!=Confidence.VERIFIED) return null
        if (!orderFor(item,name)) return null
        return MerchantConsensus.Proof(MerchantConsensus.Grade.CORROBORATED,"平台与商品订单吻合，按平台名称记录",true)
    }
}
