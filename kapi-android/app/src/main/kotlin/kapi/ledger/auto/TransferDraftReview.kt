package kapi.ledger.auto

import androidx.room.withTransaction
import kapi.core.auto.OwnAccount
import kapi.core.auto.PaymentId
import kapi.core.auto.ReceiptSettlement
import kapi.core.auto.SubWallet
import kapi.core.sync.SyncNamespace
import kapi.ledger.data.AutoDraftEntity
import kapi.ledger.data.KapiDatabase
import kapi.ledger.data.availableIn
import kapi.ledger.sync.LocalEditWriter

/** A review-only draft kind; never convert a wallet movement into spending. */
internal object TransferDraftReview {
    const val DIRECTION = "TRANSFER"

    suspend fun confirmOne(
        db: KapiDatabase, editor: LocalEditWriter, draftId: String, device: String,
        store: AutoBookStore?,
    ): String? = db.withTransaction {
        val draft = db.autoDraftDao().byId(draftId) ?: return@withTransaction null
        require(draft.direction == DIRECTION && draft.amountMinor > 0 && !SyncNamespace.isFamilyId(draft.ledgerId)) {
            "划转草稿已变更，请重新核对"
        }
        val raw = draft.rawText.orEmpty()
        require(ReceiptSettlement.problem(raw) == null) { "划转尚未成功，请核对原账单" }
        val transfer = OwnAccount.judge(raw.lines()) as? OwnAccount.Verdict.SelfTransfer
            ?: throw IllegalArgumentException("找不到两端账户，请核对原账单")
        val fromId = SubWallet.match(transfer.from)?.accountId
        val toId = SubWallet.match(transfer.to)?.accountId
        val from = fromId?.let { db.accountDao().byId(it) }
        val to = toId?.let { db.accountDao().byId(it) }
        require(from != null && to != null && from.id == draft.accountId && from.id != to.id &&
            !from.deleted && !to.deleted && !from.hidden && !to.hidden &&
            from.currency == "CNY" && to.currency == "CNY" &&
            from.availableIn(draft.ledgerId) && to.availableIn(draft.ledgerId) &&
            draft.merchant == "${from.name} → ${to.name}") {
            "转出或转入账户已变更，未入账，请重新核对"
        }
        val txn = editor.createTransaction(
            amountMinor = draft.amountMinor, direction = "EXPENSE", accountId = from.id,
            toAccountId = to.id, occurredAt = draft.occurredAt, ledgerId = draft.ledgerId,
            deviceId = device, merchant = transfer.to, categoryId = null,
            source = LocalEditWriter.SOURCE_LOCAL_FALLBACK, confidence = draft.confidence,
            externalKey = PaymentId.importIdentity(raw), captureText = raw, capturedAt = draft.createdAt,
        )
        store?.retagDraftToTxn(draft.id, txn.id)
        db.autoDraftDao().delete(draft.id)
        txn.id
    }
}
