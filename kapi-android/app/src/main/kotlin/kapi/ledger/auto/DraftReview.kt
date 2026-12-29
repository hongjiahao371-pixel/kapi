package kapi.ledger.auto

import kapi.core.auto.ReceiptEvidence
import kapi.ledger.data.AutoDraftEntity

/**
 * Pure decisions for one immutable draft in one dispatch or presentation.
 * Never retain this on the service. A database reload, account substitution or
 * confirmation starts a new review, even when the draft id hasn't changed.
 */
internal class DraftReview(val draft: AutoDraftEntity) {
    private val raw = draft.rawText.orEmpty()

    // Only the newest capture supplies the field view. A merged draft must
    // never qualify for a single-source proof, even if its first part would.
    val evidence by lazy {
        ReceiptEvidence.evaluate(draft.originPackage, raw.substringBefore(AutoCapturePipeline.RAW_SEPARATOR), draft.createdAt)
    }
    val manualProof by lazy { CaptureEntryPolicy.checkedProof(draft) { evidence } }
    val assessment: ReceiptEvidence.Assessment? by lazy { ReceiptFieldReview.assessment(this) }
    val manualConfirmation by lazy { ReceiptFieldReview.forManualConfirmation(this) }
    val requiresQueue: Boolean by lazy { CaptureEntryPolicy.requiresQueue(this) }
    val queueCard: Boolean by lazy { CaptureEntryPolicy.queueCard(this) }
    val merchantNeedsCheck by lazy { CaptureEntryPolicy.merchantDisputed(draft) && manualProof == null }
    val queueHint by lazy { ReceiptReviewHint.queue(this) }
}
