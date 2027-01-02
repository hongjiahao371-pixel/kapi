package kapi.ledger.auto

import kapi.core.auto.ReceiptEvidence
import kapi.core.auto.WechatMerchantLayout
import kapi.core.auto.MerchantConsensus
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
    fun queueCard(draft:AutoDraftEntity):Boolean = DraftReview(draft).queueCard

    fun queueCard(review: DraftReview):Boolean {
        val draft = review.draft
        if(!review.requiresQueue && !bankRefund(draft))return false
        val evidence=review.assessment ?: return false
        return evidence.detail && evidence.canPrompt &&
            kapi.core.auto.ReceiptSettlement.problem(draft.rawText.orEmpty())==null
    }

    // A noisy long wallet label must not match its shorter prefix (e.g. 零钱通 -> 零钱).
    // For the new single-review path only accept an exact, known wallet binding.
    fun accountNeedsSelection(draft:AutoDraftEntity, e:ReceiptEvidence.Assessment, proof:MerchantConsensus.Proof?):Boolean {
        if (draft.accountId.isNullOrBlank() && kapi.core.auto.PaymentAccountPolicy.requiresExplicitAccount(draft.originPackage)) return true
        if (draft.originPackage!=kapi.core.auto.WechatPaymentResult.PACKAGE || draft.direction!="EXPENSE" ||
            !e.detail || e.completion || draft.currencyConversionJson!=null || e.merchantProof==null) return false
        val method=e.fact(ReceiptEvidence.Field.ACCOUNT).value?.filterNot(Char::isWhitespace)
        if (method!=null && WechatMerchantLayout.unclearWallet(method)) return true
        if (proof!=null && draft.accountId.isNullOrBlank()) return true
        if (proof==null || WechatMerchantLayout.read(e.text.lines(),draft.merchant.orEmpty()).kind==
            WechatMerchantLayout.Kind.PROFILE) return false
        if (WalletFunding.card(e.text,draft.originPackage,draft.direction)!=null)
            return draft.accountId?.substringAfterLast(':') in setOf("A1","A3","A4","A5","A6","A7","A9","A10")
        if (kapi.core.auto.SubWallet.platformAccount(method)!="A4") return true
        val id=if (kapi.core.sync.SyncNamespace.isFamilyId(draft.ledgerId))
            draft.ledgerId.substringBeforeLast(':')+":A4" else "A4"
        return id!=draft.accountId
    }

    fun requiresQueue(draft:AutoDraftEntity):Boolean = DraftReview(draft).requiresQueue

    fun requiresQueue(review: DraftReview):Boolean {
        val draft = review.draft
        if (ReceiptEvidence.STATUS_REVIEW_TAG in draft.rawText.orEmpty()) return true
        if (!needsIndividualReview(draft))
            return draft.originPackage==kapi.core.auto.WechatPaymentResult.PACKAGE &&
                draft.rawText?.contains("零")==true &&
                ReceiptEvidence.Field.ACCOUNT in review.assessment?.reviewFields.orEmpty()
        // Only a corroborated merchant can skip the queue, never a guessed account.
        if (draft.originPackage!=kapi.core.auto.WechatPaymentResult.PACKAGE) return true
        val proof=review.manualProof ?: return true
        return accountNeedsSelection(draft,review.evidence,proof)
    }

    // The draft, evidence, dispute marker and history stay intact. Only an
    // explicit single confirmation gets this narrower view of the evidence.
    fun merchantNeedsCheck(draft:AutoDraftEntity):Boolean =
        merchantDisputed(draft) && manualProof(draft)==null

    fun categoryText(draft:AutoDraftEntity, discardMerchantEvidence:Boolean=false):String? =
        categoryText(DraftReview(draft), discardMerchantEvidence)

    fun categoryText(review:DraftReview, discardMerchantEvidence:Boolean=false):String? {
        val draft = review.draft
        val text = draft.rawText ?: return null
        if (draft.originPackage in kapi.core.auto.BankReceipt.packages)
            return if(discardMerchantEvidence)null else kapi.core.auto.BankReceipt.categoryEvidence(draft.note,draft.direction)
        if (discardMerchantEvidence) return if (WechatMerchantLayout.storedValue(text))
            "商品 "+kapi.core.auto.NoteComposer.productText(text) else null
        return if (merchantDisputed(draft) && review.manualProof!=null)
            MerchantConsensus.withoutReview(text) else text
    }

    private val paymentKey=Regex("""WECHAT_TXN:4[0-9]{26,27}""")
    private val signedPrice=Regex("""[-−]\s*[¥￥]?\s*\d+(?:,\d{3})*(?:\.\d{1,2})?""")
    fun manualProof(draft: AutoDraftEntity, evaluated: ReceiptEvidence.Assessment?=null): MerchantConsensus.Proof? =
        checkedProof(draft) { evaluated ?: ReceiptEvidence.evaluate(draft.originPackage,draft.rawText.orEmpty(),draft.createdAt) }

    fun checkedProof(draft: AutoDraftEntity, evidence: () -> ReceiptEvidence.Assessment): MerchantConsensus.Proof? {
        if (draft.originPackage!=kapi.core.auto.WechatPaymentResult.PACKAGE ||
            draft.source!="A11Y" || draft.direction!="EXPENSE" || draft.amountMinor<=0 ||
            draft.currencyConversionJson!=null || draft.likelyDuplicateOf!=null) return null
        val name=draft.merchant ?: return null
        val raw=draft.rawText ?: return null
        val disputed=merchantDisputed(draft)
        val marker=if (disputed) DISPUTED_MERCHANT else WEAK_MERCHANT
        if (draft.sources.split(',').map(String::trim).toSet()!=setOf("A11Y",marker) ||
            AutoCapturePipeline.RAW_SEPARATOR in raw || kapi.core.auto.PaymentLink.needsReview(raw) ||
            kapi.core.auto.ReceiptSettlement.problem(raw)!=null ||
            (disputed && !raw.endsWith("\n"+MerchantConsensus.OCR_REVIEW))) return null
        val e=evidence()
        val time=e.time ?: return null
        val key=e.identity?.provider ?: return null
        if (!e.strictDetailProof || !e.detail || e.completion || !e.canPrompt ||
            e.merchantProof?.grade!=MerchantConsensus.Grade.WEAK ||
            e.fact(ReceiptEvidence.Field.MERCHANT).value!=name || e.parsed?.best?.amountMinor!=draft.amountMinor ||
            e.identity?.direction!="EXPENSE" || !paymentKey.matches(key) ||
            e.fact(ReceiptEvidence.Field.CURRENCY).confidence!=ReceiptEvidence.Confidence.VERIFIED ||
            e.fact(ReceiptEvidence.Field.ORIGINAL_AMOUNT).value!=null ||
            e.fact(ReceiptEvidence.Field.ACCOUNT).confidence!=ReceiptEvidence.Confidence.VERIFIED ||
            time.source!="PAYMENT" || time.precision!="SECOND" || time.selectedAt!=draft.occurredAt || time.requiresReview) return null
        val lines=e.text.lines()
        val layout=WechatMerchantLayout.read(lines,name)
        if(layout.kind==WechatMerchantLayout.Kind.PROFILE) {
            if (disputed || e.verdict!=ReceiptEvidence.Verdict.READY ||
                kapi.core.auto.MerchantName.platform(name)==null || !profileMatches(lines,name,layout.amountRow)) return null
            return MerchantConsensus.Proof(MerchantConsensus.Grade.CORROBORATED,"商户页与订单号吻合，按平台名称记录",true)
        }
        // A link to a deleted transaction says nothing about the merchant.
        // Only relax the merchant check for a direct receipt bound to this
        // ledger and full provider number. Preview rechecks the row in Room.
        if (draft.restoreTxnId!=null && (draft.restoreTxnId.isBlank() || !disputed ||
                layout.kind!=WechatMerchantLayout.Kind.DIRECT ||
                draft.fingerprint!=kapi.ledger.data.LedgerDedupe.cacheKey(draft.ledgerId,key))) return null
        if (kapi.core.auto.WalletOcrPolicy.shortWechatNumber(key) ||
            kapi.core.auto.PaymentId.authoritative(raw)?.key!=key ||
            if (disputed) layout.kind!=WechatMerchantLayout.Kind.DIRECT ||
                e.reviewFields!=setOf(ReceiptEvidence.Field.MERCHANT)
            else layout.kind!=WechatMerchantLayout.Kind.PLATFORM || e.verdict!=ReceiptEvidence.Verdict.READY) return null
        return WechatMerchantLayout.corroboration(e,name,layout)
    }

    private fun profileMatches(lines:List<String>,name:String,at:Int):Boolean {
        if(at !in 2..14 || !signedPrice.matches(lines[at]) ||
            lines.getOrNull(at+2)?.startsWith("当前状态")!=true)return false
        val profile=lines.take(at-1)
        if(profile.none { it==name || it.startsWith("$name ") } ||
            profile.none { "小程序" in it } || profile.none { "喜欢" in it })return false
        if(lines.any { row-> listOf("门店","店铺","商家名称","商户名称","收款方","收款商户","商品名称","商品说明","标价","原币","汇率").any(row::contains) })return false
        for((i,row) in lines.withIndex()) {
            if(row.startsWith("商户全称") && (i>1 || !kapi.core.auto.MerchantName.isDetailNavigationRow(
                    row.removePrefix("商户全称").trimStart(' ',':','：'))))return false
        }
        return WechatMerchantLayout.repeatedOrderReference(lines,at)!=null
    }

    fun needsIndividualReview(draft: AutoDraftEntity): Boolean =
        draft.originPackage in kapi.core.auto.BankReceipt.packages ||
            (draft.direction=="EXPENSE" && WechatMerchantLayout.storedValue(draft.rawText.orEmpty())) ||
            !standard(draft.direction) || merchantChosen(draft) || merchantDisputed(draft) || weakMatch(draft) || draft.rawText.orEmpty().startsWith(ReceiptEvidence.AMOUNT_REVIEW_TAG) ||
            draft.sources.split(',').any { it.trim() == CHOSEN_BY_USER || it.trim()==HISTORY || it.trim()==WEAK_MERCHANT }
}
