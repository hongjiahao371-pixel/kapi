package kapi.ledger.data

import kapi.ledger.auto.WalletFunding
import kapi.core.auto.TransactionTime
import kapi.core.llm.TransactionDraft
import kapi.ledger.auto.AutoCategory

/** Read-only suggestions. The form remains editable and nothing is saved until the user confirms. */
data class BillScreenshotSuggestion(
    val draft: TransactionDraft,
    val categoryId: String?,
    val categoryPath: String?,
    val accountId: String?,
    val accountName: String?,
    val paymentMethod: String?,
    val time: TransactionTime.Evidence,
    val classification:kapi.core.auto.CategoryIntelligence.Decision?=null,
    val evidenceText:String?=null,
)

suspend fun suggestBillScreenshot(
    db: KapiDatabase, ledgerId: String, draft: TransactionDraft, text: String?, onDevice: Boolean,
    now: Long = System.currentTimeMillis(),
): BillScreenshotSuggestion {
    val direction = draft.direction.name
    var time = TransactionTime.resolve(text.orEmpty(), now, direction)
    // A phone status-bar clock alone is not a transaction timestamp.
    if (time.source == "TEXT" && time.precision == "CLOCK")
        time = TransactionTime.Evidence(now, "READ_TIME", "READ_TIME", capturedAt = now)
    if (!onDevice && time.source == "READ_TIME" && draft.occurredAt > 0)
        time = TransactionTime.Evidence(draft.occurredAt, "MODEL", "MODEL", capturedAt = now)
    val corrected = draft.copy(occurredAt = time.selectedAt)

    val method = WalletFunding.method(text.orEmpty(), null, direction)
    val accounts = db.accountDao().allForPush()
    val accountId = WalletFunding.match(accounts,ledgerId,method,null)
    val account = accounts.firstOrNull { it.id == accountId }
    val categories = db.categoryDao().allForPush().filter { !it.deleted && it.ledgerId == ledgerId && it.kind == direction }
    var decision=AutoCategory.decision(db,ledgerId,draft.merchant,text,direction,account?.id)
    val localCategory=decision.categoryId
    // Cloud suggestions are only a fallback; the user's own rules and learned preferences come first.
    val category = categories.firstOrNull { it.id == localCategory } ?: draft.category?.takeUnless {decision.needsReview}?.let { name ->
        categories.singleOrNull { c ->
            val parent = categories.firstOrNull { it.id == c.parentId }
            c.name == name || (parent != null && "${parent.name}/${c.name}" == name)
        }
    }
    if(!onDevice && localCategory==null && category!=null && !decision.needsReview) decision=kapi.core.auto.CategoryIntelligence.Decision(category.id,"CLOUD","云端模型建议，请对照原图核对",listOf(kapi.core.auto.CategoryIntelligence.Candidate(category.id,"云端模型建议")))
    val categoryPath = category?.let { c ->
        categories.firstOrNull { it.id == c.parentId }?.let { "${it.name}/${c.name}" } ?: c.name
    }
    return BillScreenshotSuggestion(corrected, category?.id, categoryPath, account?.id, account?.name, method, time,decision,text)
}
