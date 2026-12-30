package kapi.ledger.auto

import androidx.room.withTransaction
import kapi.core.auto.*
import kapi.core.io.*
import kapi.ledger.data.*

/** A bank debit and the corresponding wallet payment are two views of one possible expense.
 * Keep both drafts until a person compares them. Never copy or invent a wallet order number. */
internal object BankCrossSource {
    private val wallets = setOf(WechatPaymentResult.PACKAGE, AlipayPaymentResult.PACKAGE, "com.alipay.mobile.androidclient", UnionPayReceipt.PACKAGE)
    fun bank(d: AutoDraftEntity) = d.originPackage in BankReceipt.packages

    suspend fun account(db: KapiDatabase, ledgerId: String, r: BankReceipt.Receipt): String? =
        matchingAccount(db.accountDao().allForPush(), ledgerId, r.issuer, r.tail, r.cardKind)

    internal fun matchingAccount(accounts: List<AccountEntity>, ledgerId: String, issuer: String, tail: String?, kind: String?): String? {
        if (tail == null || kind != "DEBIT" && kind != "CREDIT") return null
        return accounts.singleOrNull { a ->
            !a.deleted && !a.hidden && a.currency == "CNY" && a.kind == kind && a.availableIn(ledgerId) &&
                BankScreenMatch.issuer(a.name) == issuer && BankScreenMatch.tail(a.name) == tail
        }?.id
    }

    fun identity(d: AutoDraftEntity): String? = if (bank(d)) BankReceipt.storedIdentity(d.rawText.orEmpty())
        else PaymentId.importIdentity(d.rawText.orEmpty())

    private fun evidence(d: AutoDraftEntity): TransferRow {
        val raw = d.rawText.orEmpty()
        val lines = ScreenFields.collapse(raw.lines())
        val orientation = ScreenFields.orientation(lines)
        // Both 卡号 and 付款方式 are used. Resolve the card with the same
        // validated layout as the payment reader, never the adjacent payee.
        val card = if (d.originPackage == UnionPayReceipt.PACKAGE) UnionPayReceipt.read(raw)?.card else null
        val account = card ?: listOf("交易账户", "付款方式", "支付方式", "退款方式", "收款方式").firstNotNullOfOrNull {
            ScreenFields.valueNear(lines, it, orientation)
        }
        val source = when (d.originPackage) {
            WechatPaymentResult.PACKAGE -> BankBillParser.SOURCE_WECHAT
            AlipayPaymentResult.PACKAGE, "com.alipay.mobile.androidclient" -> BankBillParser.SOURCE_ALIPAY
            UnionPayReceipt.PACKAGE -> "UNIONPAY_SCREEN"
            else -> BankScreenMatch.SOURCE
        }
        return TransferRow(d.occurredAt, d.direction, d.amountMinor, merchant=d.merchant,
            note=if (bank(d)) raw else d.note, account=account, source=source, externalKey=identity(d),
            timeEvidence=TransactionTime.resolve(raw, d.createdAt, d.direction),
            currencyConversionJson=d.currencyConversionJson)
    }

    fun similarDrafts(a: AutoDraftEntity, b: AutoDraftEntity): Boolean {
        if (a.id == b.id || a.ledgerId != b.ledgerId || !relevantPair(a, b)) return false
        return BankScreenMatch.possible(evidence(a), evidence(b))
    }

    private fun relevantPair(a: AutoDraftEntity, b: AutoDraftEntity) =
        bank(a) && (bank(b) || b.originPackage in wallets) || bank(b) && a.originPackage in wallets

    private fun marked(d: AutoDraftEntity, posted: String?): AutoDraftEntity {
        val flags = if (CaptureEntryPolicy.weakMatch(d)) d.sources else
            listOf(d.sources.ifBlank { d.source }, CaptureEntryPolicy.WEAK_REVIEW_SOURCE).joinToString(",")
        return d.copy(sources=flags, likelyDuplicateOf=d.likelyDuplicateOf ?: posted)
    }

    private suspend fun nearbyDrafts(db: KapiDatabase, d: AutoDraftEntity): List<AutoDraftEntity> {
        val span = AutoBook.CROSS_SOURCE_WINDOW_MS
        return db.autoDraftDao().nearMisses(d.ledgerId, null, d.amountMinor, d.direction, d.occurredAt-span, d.occurredAt+span)
            .filter { it.id != d.id && relevantPair(d, it) }
    }

    /** Caller saves the returned draft. Mark its counterpart in this same transaction
     * so a previously displayed wallet shortcut cannot post an unchecked duplicate. */
    suspend fun review(db: KapiDatabase, incoming: AutoDraftEntity,
                       sameRecorder: suspend (TxnEntity, String) -> Boolean): AutoDraftEntity {
        val isBank = bank(incoming)
        if ((!isBank && incoming.originPackage !in wallets) || incoming.amountMinor <= 0L ||
            !CaptureEntryPolicy.standard(incoming.direction) ||
            !BankScreenMatch.isCny(incoming.amountMinor, incoming.currencyConversionJson)) return incoming
        return db.withTransaction {
            val span = AutoBook.CROSS_SOURCE_WINDOW_MS
            val at = incoming.occurredAt
            val ledger = incoming.ledgerId
            val posted = db.txnDao().sameAmountNear(ledger, null, incoming.amountMinor, incoming.direction,
                at-span, at+span+1).filter { row ->
                row.toAccountId == null && (isBank || BankScreenMatch.isSource(row.source) ||
                    row.externalKey?.startsWith(BankScreenMatch.PREFIX) == true) && sameRecorder(row, ledger)
            }
            val drafts = nearbyDrafts(db, incoming)
            if (posted.isEmpty() && drafts.isEmpty()) return@withTransaction incoming
            val input = evidence(incoming)
            val hits = posted.filter { t ->
                val prior = TransferRow(t.occurredAt, t.direction, t.amountMinor, merchant=t.merchant, note=t.note,
                    account=db.accountDao().byId(t.accountId)?.name, source=t.source, externalKey=t.externalKey,
                    timeEvidence=TransactionTime.decode(t.timeEvidenceJson), currencyConversionJson=t.currencyConversionJson)
                BankScreenMatch.possible(input, prior)
            }
            val twins = drafts.filter { BankScreenMatch.possible(input, evidence(it)) }
            for (other in twins) {
                val updated = marked(other, null)
                if (updated != other) db.autoDraftDao().upsert(updated)
            }
            if (hits.isEmpty() && twins.isEmpty()) incoming else marked(incoming, hits.singleOrNull()?.id)
        }
    }

    /** First confirmation converts the surviving draft's comparison target to a real row. */
    suspend fun linkPending(db: KapiDatabase, posted: TxnEntity, saved: AutoDraftEntity) {
        if (!bank(saved) && saved.originPackage !in wallets) return
        nearbyDrafts(db, saved).filter { similarDrafts(saved, it) }.forEach { peer ->
            val updated = marked(peer, posted.id)
            if (updated != peer) db.autoDraftDao().upsert(updated)
        }
    }
}
