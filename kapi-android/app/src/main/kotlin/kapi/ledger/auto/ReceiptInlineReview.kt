package kapi.ledger.auto

import android.content.Context
import androidx.room.withTransaction
import kapi.core.auto.PaymentId
import kapi.ledger.data.LedgerDedupe
import kapi.core.auto.PaymentLink
import kapi.core.auto.TransactionTime
import kapi.ledger.container
import kapi.ledger.data.availableIn
import kapi.ledger.data.AutoDraftEntity
import kapi.ledger.sync.LocalEditWriter
import java.security.MessageDigest

/** Only commits exactly the fields shown by the current system card. No account fallback. */
internal object ReceiptInlineReview {
    data class Preview(val categoryId: String?, val category: String?, val account: String?, val token: String, val warning: String?, val timeLabel: String = "交易时间", val categoryReason:String="",val categoryCandidates:List<String> = emptyList(),
        val creationTime: TransactionTime.Evidence? = null, val showSeconds: Boolean = false)
    sealed interface Result {
        data class Saved(val txnId: String, val draft: AutoDraftEntity) : Result
        data class NeedsReview(val message: String) : Result
        data object Unchanged : Result
    }
    suspend fun preview(context: Context, draft: AutoDraftEntity): Preview = preview(context, DraftReview(draft))

    suspend fun preview(context: Context, review: DraftReview): Preview {
        val draft = review.draft
        val db = context.container.db
        val account = draft.accountId?.let { db.accountDao().byId(it) }?.takeUnless { it.deleted || it.hidden || it.currency != "CNY" || !it.availableIn(draft.ledgerId) }
        val evidence=context.container.autoBookStore.categoryText(draft,CaptureEntryPolicy.categoryText(review))
        val classification=AutoCategory.decision(db,draft.ledgerId,draft.merchant,evidence,draft.direction,draft.accountId)
        val categoryId=classification.categoryId
        val category = categoryId?.let { db.categoryDao().byId(it) }?.takeUnless { it.deleted || it.kind != draft.direction }
        val path = mutableListOf<String>()
        val visited = mutableSetOf<String>()
        var parent = category
        while(parent != null && visited.add(parent.id) && path.size < 8) {
            path.add(0,parent.name)
            parent = parent.parentId?.let { db.categoryDao().byId(it) }?.takeUnless { it.deleted || it.kind != draft.direction }
        }
        val categoryLabel = path.takeIf { it.isNotEmpty() }?.joinToString(" / ")
        val fieldReview = review.manualConfirmation
        val creationTime = fieldReview.creationTime
        val time = TransactionTime.resolve(draft.rawText.orEmpty(), draft.createdAt, draft.direction)
        // A payment-success page may supply only the capture clock. State it explicitly;
        // the user's confirmation accepts that shown time and an unclassified category.
        val captureClock = time.source == "READ_TIME" && !time.malformed &&
            kotlin.math.abs(time.selectedAt-draft.occurredAt) < 1000
        val ledgerActive = db.ledgerDao().all().any { it.id == draft.ledgerId && !it.deleted }
        val linked = PaymentId.importIdentity(draft.rawText.orEmpty())?.let {
            db.txnDao().byExternalKey(draft.ledgerId, it, draft.direction)
        }
        val duplicate = linked!=null && (!linked.deleted || linked.id!=draft.restoreTxnId)
        val staleRestore = draft.restoreTxnId!=null && CaptureEntryPolicy.merchantDisputed(draft) &&
            (linked==null || !linked.deleted || linked.id!=draft.restoreTxnId || linked.toAccountId!=null ||
                linked.amountMinor!=draft.amountMinor || linked.refundOfId!=null ||
                db.autoDraftDao().newestForRestore(draft.ledgerId,linked.id)?.id!=draft.id)
        val relevantNearMatch = draft.likelyDuplicateOf?.let { id ->
            // An unresolved link may belong to another pending draft. Do not
            // allow a one-tap save while it cannot be verified.
            val row=db.txnDao().byId(id) ?: return@let true
            !row.deleted && row.ledgerId==draft.ledgerId &&
                LedgerDedupe.compatibleAccount(draft.accountId,row.accountId) &&
                LedgerDedupe.compatibleIdentity(PaymentId.importIdentity(draft.rawText.orEmpty()),LedgerDedupe.identity(row.externalKey,row.note))
        } == true
        val warning = when {
            !ledgerActive -> "账本需要核对"
            review.requiresQueue -> review.queueHint.message
            draft.currencyConversionJson==null && kapi.core.auto.ForeignReceipt.review(draft.rawText.orEmpty())!=null -> "请先核对币种和人民币金额"
            duplicate -> "相同交易号已存在，请核对已有账单"
            staleRestore -> "原账单状态已变化，请核对"
            draft.amountMinor <= 0 && !CaptureEntryPolicy.standard(draft.direction) -> "请核对金额和收支方向"
            draft.amountMinor <= 0 -> "请核对金额"
            !CaptureEntryPolicy.standard(draft.direction) -> "请选择收入或支出"
            draft.merchant.isNullOrBlank() -> "商户名称需要核对"
            fieldReview.message != null -> fieldReview.message
            PaymentLink.needsReview(draft.rawText) || relevantNearMatch -> "可能与已有账单重复，请先核对"
            classification.needsReview -> classification.reason
            account == null -> if (draft.direction == "INCOME") "收款账户需要核对" else "付款账户需要核对"
            fieldReview.requiresTimeConfirmation ||
                (creationTime == null && !captureClock && (time.requiresReview || time.selectedAt != draft.occurredAt)) -> "交易时间需要核对"
            else -> null
        }
        val fields = listOf(draft.id, draft.amountMinor.toString(), draft.direction, draft.occurredAt.toString(),
            draft.accountId, draft.ledgerId, draft.merchant, draft.note, draft.rawText, draft.currencyConversionJson,
            draft.sources, draft.likelyDuplicateOf, draft.restoreTxnId, category?.id, categoryLabel, account?.name) + listOfNotNull(creationTime?.source)
        // Length prefixes avoid ambiguous delimiters in merchant names or notes.
        val bytes = fields.joinToString("") { "${it?.length ?: -1}:${it.orEmpty()}" }.toByteArray()
        val token = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val timeLabel = when {
            creationTime != null -> "创建时间（参考）"
            captureClock -> "识别时间"
            else -> "交易时间"
        }
        return Preview(category?.id, categoryLabel, account?.name, token, warning, timeLabel,
            classification.reason, classification.candidates.mapNotNull { db.categoryDao().byId(it.categoryId)?.name }, creationTime,
            showSeconds = creationTime?.precision == "SECOND" || (creationTime == null && !captureClock &&
                !time.requiresReview && time.precision == "SECOND" && time.selectedAt == draft.occurredAt))
    }
    suspend fun confirm(context: Context, id: String, token: String,
        presentation: String? = ReceiptLiveNotification.currentPresentationToken(context)): Result = context.container.db.withTransaction {
        kapi.ledger.diagnostics.CaptureDiagnostics.draft(id,kapi.core.auto.CaptureTimeline.Stage.CONFIRM_REQUESTED)
        val c = context.container
        if (!ReceiptLiveNotification.owns(context, id, presentation)) return@withTransaction Result.Unchanged
        val fresh = c.db.autoDraftDao().byId(id)?.let(c.autoCapture::forPresentation) ?: return@withTransaction Result.Unchanged
        val shown = preview(context, fresh)
        if (shown.warning != null) return@withTransaction Result.NeedsReview(shown.warning)
        if (token != shown.token) return@withTransaction Result.NeedsReview("账单信息已更新，请重新核对卡片")
        if (!ReceiptLiveNotification.owns(context, id, presentation)) return@withTransaction Result.Unchanged
        if (BankCrossSource.needsComparison(c.db,fresh,c.editor))
            return@withTransaction Result.NeedsReview("发现相近账单，请在待确认中核对")
        val txn = c.editor.createTransaction(amountMinor = fresh.amountMinor, direction = fresh.direction,
            accountId = requireNotNull(fresh.accountId), occurredAt = fresh.occurredAt, ledgerId = fresh.ledgerId,
            deviceId = c.familyLinks.deviceFor(fresh.ledgerId) ?: c.tokenStore.deviceId, note = fresh.note, merchant = fresh.merchant, categoryId = shown.categoryId,
            source = LocalEditWriter.SOURCE_LOCAL_FALLBACK, confidence = fresh.confidence,
            timeEvidenceJson = shown.creationTime?.let(TransactionTime::encode),
            externalKey = PaymentId.importIdentity(fresh.rawText.orEmpty()), captureText = fresh.rawText, capturedAt = fresh.createdAt, restoreDeletedId = fresh.restoreTxnId,currencyConversionJson=fresh.currencyConversionJson)
        c.autoBookStore.retagDraftToTxn(fresh.id, txn.id)
        c.db.autoDraftDao().delete(fresh.id)
        Result.Saved(txn.id, fresh)
    }.also { result ->
        if(result is Result.Saved){context.container.autoBookStore.receiptSession.confirmed(id,result.txnId)
            kapi.ledger.diagnostics.CaptureDiagnostics.draft(id,kapi.core.auto.CaptureTimeline.Stage.CONFIRMED)}
    }
}
