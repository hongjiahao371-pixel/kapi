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
        val bank = BankScreenMatch.exactIssuer(issuer) ?: return null
        return accounts.singleOrNull { a ->
            !a.deleted && !a.hidden && a.currency == "CNY" && a.kind == kind && a.availableIn(ledgerId) &&
                !WalletFunding.reservedWallet(a.id) &&
                BankScreenMatch.issuer(a.name) == bank && BankScreenMatch.tail(a.name) == tail &&
                BankScreenMatch.compatibleKind(a.name, kind)
        }?.id
    }

    fun identity(d: AutoDraftEntity): String? = if (bank(d)) BankReceipt.storedIdentity(d.rawText.orEmpty())
        else PaymentId.importIdentity(d.rawText.orEmpty())

    private fun contradicts(card: WalletFunding.Card, account: AccountEntity): Boolean {
        val issuer = BankScreenMatch.issuer(account.name)
        val tail = BankScreenMatch.tail(account.name)
        val kind = BankScreenMatch.cardKind(account.name) ?: account.kind.takeIf { it == "CREDIT" || it == "DEBIT" }
        return issuer != null && issuer != card.issuer || tail != null && tail != card.tail ||
            kind != null && kind != card.kind
    }

    // Generic merchant/alias searches include all accounts when the wallet card
    // isn't in this ledger. Don't let them restore an explicitly conflicting bank hit.
    suspend fun filterPosted(db: KapiDatabase, ids: List<String>, text: String, pkg: String?, direction: String): List<String> {
        if (ids.isEmpty() || !WalletFunding.handles(pkg)) return ids
        val card = WalletFunding.card(text, pkg, direction) ?: return ids
        val identity = PaymentId.importIdentity(text)
        return ids.filterNot { id ->
            val row = db.txnDao().byId(id) ?: return@filterNot false
            if (identity != null && row.externalKey == identity) return@filterNot false
            (BankScreenMatch.isSource(row.source) || row.externalKey?.startsWith(BankScreenMatch.PREFIX) == true) &&
                db.accountDao().byId(row.accountId)?.let { contradicts(card, it) } == true
        }
    }

    private fun evidence(d: AutoDraftEntity): TransferRow {
        val raw = d.rawText.orEmpty()
        val lines = ScreenFields.collapse(raw.lines())
        val orientation = ScreenFields.orientation(lines)
        // Both 卡号 and 付款方式 are used. Resolve the card with the same
        // validated layout as the payment reader, never the adjacent payee.
        val account = when {
            d.originPackage == UnionPayReceipt.PACKAGE -> UnionPayReceipt.read(raw)?.card
            bank(d) -> ScreenFields.valueNear(lines, "交易账户", orientation)
            else -> {
                // Do not compare the payee's card on a transfer with the user's bank debit.
                val card = WalletFunding.card(raw, d.originPackage, d.direction)
                if (card != null) {
                    val type = if (card.kind == "CREDIT") "信用卡" else "储蓄卡"
                    "${card.issuer}$type(${card.tail})"
                } else {
                    // A partial method (e.g. just 尾号) cannot select an account, but
                    // an explicit different suffix must still veto a merchant-only match.
                    val labels = if (d.direction == "INCOME") listOf("退款方式", "退回方式", "收款方式", "收款账户", "到账账户")
                        else listOf("付款方式", "支付方式", "付款账户", "支付账户", "扣款方式", "扣款账户")
                    labels.firstNotNullOfOrNull { ScreenFields.valueNear(lines, it, orientation) }
                }
            }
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
            val card = if (posted.isNotEmpty() && WalletFunding.handles(incoming.originPackage))
                WalletFunding.card(incoming.rawText.orEmpty(),incoming.originPackage,incoming.direction) else null
            val hits = posted.filter { t ->
                val account = db.accountDao().byId(t.accountId)
                if (card != null && account != null && contradicts(card, account) &&
                    (input.externalKey == null || input.externalKey != t.externalKey)) return@filter false
                val prior = TransferRow(t.occurredAt, t.direction, t.amountMinor, merchant=t.merchant, note=t.note,
                    account=account?.name, source=t.source, externalKey=t.externalKey,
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

    /** Called inside the same transaction as a shortcut save. An import may have
     * arrived after the card was drawn. Never persist temporary display overrides. */
    suspend fun needsComparison(db:KapiDatabase, draft:AutoDraftEntity, editor:kapi.ledger.sync.LocalEditWriter):Boolean {
        if (!bank(draft) && draft.originPackage !in wallets) return false
        val stored=db.autoDraftDao().byId(draft.id) ?: return true
        val checked=review(db,stored) { row, _ -> editor.canEdit(row) }
        if (checked != stored) db.autoDraftDao().upsert(checked)
        return CaptureEntryPolicy.weakMatch(checked) || checked.likelyDuplicateOf!=null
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
