package kapi.ledger.data

import kapi.core.auto.ScreenFields
import kapi.core.auto.SubWallet
import kapi.core.auto.TransactionTime
import kapi.core.llm.Direction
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

    val lines = ScreenFields.collapse(text.orEmpty().lines())
    val labels = if (draft.direction == Direction.INCOME) listOf("退款方式", "退回方式", "收款方式", "收款账户")
        else listOf("付款方式", "支付方式", "付款账户")
    val method = labels.firstNotNullOfOrNull { label ->
        val value = ScreenFields.valueNear(lines, label, ScreenFields.orientation(lines))
        if (label == "付款方式" || label == "支付方式") SubWallet.normalizeOcrPaymentMethod(value) else value
    }
    val accounts = db.accountDao().allForPush().filter { !it.deleted && !it.hidden && it.currency == "CNY" && it.availableIn(ledgerId) }
    fun normalized(s: String) = s.replace(Regex("\\s+"), "").replace('（','(').replace('）',')')
    // Keep the distinct payment method for review. Normal receipts belong to
    // the platform account even if separate investment/transfer wallets exist.
    val canonical = when (SubWallet.platformAccount(method)) {
        "A4" -> "A4" to "微信"
        "A3" -> "A3" to "支付宝"
        else -> when(method) {
            "现金" -> "A1" to "现金"
            // A wallet substring in a mixed payment or a card name cannot pick a single account.
            else -> SubWallet.match(method)?.takeIf {
                method == it.name || method == it.word || method == "花呗额度" || method == "花呗分期"
            }?.let { it.accountId to it.name }
        }
    }
    // Never infer a bank card just from the app/platform or generic "银行卡" label.
    // Exact unique user-account names are supported, otherwise leave selection to the user.
    val account = if (canonical != null) accounts.firstOrNull { it.id == canonical.first }
        ?: accounts.singleOrNull { it.name == canonical.second }
    else method?.takeUnless { it in setOf("银行卡", "储蓄卡", "信用卡", "多多支付") }?.let { value ->
        accounts.singleOrNull { normalized(it.name) == normalized(value) }
    }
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
