package kapi.ledger.auto

import kapi.core.auto.ReceiptEvidence
import kapi.ledger.data.AutoDraftEntity

/** Missing direction is not evidence of spending and never permits a quick or automatic save. */
internal object CaptureEntryPolicy {
    const val DISPUTED_MERCHANT="MERCHANT_OCR_DISPUTED"
    fun merchantDisputed(draft:AutoDraftEntity)=draft.sources.split(',').any {it.trim()==DISPUTED_MERCHANT} ||
        kapi.core.auto.MerchantConsensus.OCR_REVIEW in draft.rawText.orEmpty()
    const val WEAK_MERCHANT="MERCHANT_REVIEW"
    const val HISTORY="MERCHANT_SUGGESTION"
    const val CHOSEN_BY_USER = "MANUAL_DIRECTION"
    const val MERCHANT_CHOSEN_BY_USER = "MANUAL_MERCHANT"
    fun merchantChosen(draft:AutoDraftEntity):Boolean = draft.sources.split(',').any {it.trim()==MERCHANT_CHOSEN_BY_USER}
    const val WEAK_REVIEW_SOURCE = "POSSIBLE_NEARBY_RECEIPT"
    fun weakMatch(draft:AutoDraftEntity):Boolean = draft.sources.split(',').any {it.trim()==WEAK_REVIEW_SOURCE}
    fun standard(direction: String): Boolean = direction == "INCOME" || direction == "EXPENSE"
    // A review-only card has no posting action. Only real wallet detail pages
    // with independent receipt evidence may offer a shortcut to the queue.
    fun bankRefund(draft:AutoDraftEntity)=draft.originPackage==kapi.core.auto.AlipayPaymentResult.PACKAGE &&
        kapi.core.auto.AlipayRefundReceipt.REVIEW in draft.rawText.orEmpty()
    fun queueCard(draft:AutoDraftEntity):Boolean {
        if(!requiresQueue(draft) && !bankRefund(draft))return false
        val evidence=ReceiptFieldReview.assessment(draft) ?: return false
        return evidence.detail && evidence.canPrompt &&
            kapi.core.auto.ReceiptSettlement.problem(draft.rawText.orEmpty())==null
    }

    /** Only explicit one-at-a-time confirmation can use the verified platform.
     * Keep the weak-shop flag for history, automatic posting and batch saving. */
    fun requiresQueue(draft:AutoDraftEntity):Boolean =
        needsIndividualReview(draft) && !canConfirmPlatform(draft)

    private val orderCell=Regex("""[|丨｜]?商户单号[:：]?([A-Za-z0-9_-]{12,80})""")
    private val paymentKey=Regex("""WECHAT_TXN:4[0-9]{26,27}""")
    private val signedPrice=Regex("""[-−]\s*[¥￥]?\s*\d+(?:,\d{3})*(?:\.\d{1,2})?""")
    private fun canConfirmPlatform(draft:AutoDraftEntity):Boolean {
        if(draft.originPackage!=kapi.core.auto.WechatPaymentResult.PACKAGE ||
            draft.source!="A11Y" || draft.direction!="EXPENSE" || draft.amountMinor<=0 ||
            draft.accountId.isNullOrBlank() || draft.currencyConversionJson!=null || draft.likelyDuplicateOf!=null ||
            draft.sources.split(',').map(String::trim).toSet()!=setOf("A11Y",WEAK_MERCHANT))return false
        val name=draft.merchant ?: return false
        if(kapi.core.auto.MerchantName.platform(name)==null)return false
        val raw=draft.rawText ?: return false
        if(AutoCapturePipeline.RAW_SEPARATOR in raw || merchantDisputed(draft) ||
            kapi.core.auto.PaymentLink.needsReview(raw) || kapi.core.auto.ReceiptSettlement.problem(raw)!=null)return false
        val e=ReceiptEvidence.evaluate(draft.originPackage,raw,draft.createdAt)
        if(!e.strictDetailProof || e.verdict!=ReceiptEvidence.Verdict.READY || !e.detail || e.completion ||
            e.merchantProof?.grade!=kapi.core.auto.MerchantConsensus.Grade.WEAK ||
            e.fact(ReceiptEvidence.Field.MERCHANT).value!=name || e.parsed?.best?.amountMinor!=draft.amountMinor ||
            e.identity?.direction!="EXPENSE" || !paymentKey.matches(e.identity?.provider.orEmpty()) ||
            e.fact(ReceiptEvidence.Field.CURRENCY).confidence!=ReceiptEvidence.Confidence.VERIFIED ||
            e.fact(ReceiptEvidence.Field.ORIGINAL_AMOUNT).value!=null ||
            e.fact(ReceiptEvidence.Field.ACCOUNT).confidence!=ReceiptEvidence.Confidence.VERIFIED ||
            e.time?.source!="PAYMENT" || e.time?.precision!="SECOND" || e.time?.selectedAt!=draft.occurredAt)return false
        val lines=e.text.lines()
        val at=lines.indices.singleOrNull { signedPrice.matches(lines[it]) } ?: return false
        if(at !in 2..14 || lines[at-1]!="交易详情" || lines.getOrNull(at+1)!=name ||
            lines.getOrNull(at+2)?.startsWith("当前状态")!=true)return false
        // An old generated 商户全称 label is neither another vote nor a shop.
        // Only its exact navigation copy can be disregarded here.
        val profile=lines.take(at-1)
        if(profile.none { it==name || it.startsWith("$name ") } ||
            profile.none { "小程序" in it } || profile.none { "喜欢" in it })return false
        if(lines.any { row-> listOf("门店","店铺","商家名称","商户名称","收款方","收款商户","商品名称","商品说明","标价","原币","汇率").any(row::contains) })return false
        for((i,row) in lines.withIndex()) {
            if(row.startsWith("商户全称") && (i>1 || !kapi.core.auto.MerchantName.isDetailNavigationRow(
                    row.removePrefix("商户全称").trimStart(' ',':','：'))))return false
        }
        // Compare the two complete wrapped references. Neither identifies a payment.
        val product=lines.indices.singleOrNull {lines[it].startsWith("商品")} ?: return false
        val end=(product+1 until lines.size).firstOrNull {lines[it].startsWith("收单机构") ||
            lines[it].startsWith("支付方式") || lines[it].startsWith("付款方式")} ?: return false
        val order=(end until lines.size).singleOrNull {lines[it].startsWith("商户单号")} ?: return false
        if(product<=at+2 || end-product>4)return false
        fun ref(cell:String)=orderCell.matchEntire(cell.filterNot(Char::isWhitespace))?.groupValues?.get(1)
        val item=ref(lines.subList(product,end).joinToString("").removePrefix("商品").trimStart(' ',':','：')) ?: return false
        val rest=lines.drop(order+1).take(2).takeWhile { row->row.isNotEmpty() && row.all {it.isDigit() || it in 'a'..'z' || it in 'A'..'Z'} }
        return item.any(Char::isDigit) && ref(lines[order]+rest.joinToString(""))==item
    }

    fun needsIndividualReview(draft: AutoDraftEntity): Boolean =
        !standard(draft.direction) || merchantChosen(draft) || merchantDisputed(draft) || weakMatch(draft) || draft.rawText.orEmpty().startsWith(ReceiptEvidence.AMOUNT_REVIEW_TAG) ||
            draft.sources.split(',').any { it.trim() == CHOSEN_BY_USER || it.trim()==HISTORY || it.trim()==WEAK_MERCHANT }
}
