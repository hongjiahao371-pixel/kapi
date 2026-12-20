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
        if(!needsIndividualReview(draft) && !bankRefund(draft))return false
        val evidence=ReceiptFieldReview.assessment(draft) ?: return false
        return evidence.detail && evidence.canPrompt &&
            kapi.core.auto.ReceiptSettlement.problem(draft.rawText.orEmpty())==null
    }

    fun needsIndividualReview(draft: AutoDraftEntity): Boolean =
        !standard(draft.direction) || merchantChosen(draft) || merchantDisputed(draft) || weakMatch(draft) || draft.rawText.orEmpty().startsWith(ReceiptEvidence.AMOUNT_REVIEW_TAG) ||
            draft.sources.split(',').any { it.trim() == CHOSEN_BY_USER || it.trim()==HISTORY || it.trim()==WEAK_MERCHANT }
}
