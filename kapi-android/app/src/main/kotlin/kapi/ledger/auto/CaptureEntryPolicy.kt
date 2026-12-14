package kapi.ledger.auto

import kapi.core.auto.ReceiptEvidence
import kapi.ledger.data.AutoDraftEntity

/** Missing direction is not evidence of spending and never permits a quick or automatic save. */
internal object CaptureEntryPolicy {
    const val CHOSEN_BY_USER = "MANUAL_DIRECTION"
    const val MERCHANT_CHOSEN_BY_USER = "MANUAL_MERCHANT"
    fun merchantChosen(draft:AutoDraftEntity):Boolean = draft.sources.split(',').any {it.trim()==MERCHANT_CHOSEN_BY_USER}
    const val WEAK_REVIEW_SOURCE = "POSSIBLE_NEARBY_RECEIPT"
    fun weakMatch(draft:AutoDraftEntity):Boolean = draft.sources.split(',').any {it.trim()==WEAK_REVIEW_SOURCE}
    fun standard(direction: String): Boolean = direction == "INCOME" || direction == "EXPENSE"
    fun needsIndividualReview(draft: AutoDraftEntity): Boolean =
        !standard(draft.direction) || merchantChosen(draft) || weakMatch(draft) || draft.rawText.orEmpty().startsWith(ReceiptEvidence.AMOUNT_REVIEW_TAG) ||
            draft.sources.split(',').any { it.trim() == CHOSEN_BY_USER }
}
