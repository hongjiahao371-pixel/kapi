package kapi.ledger.data

import androidx.room.withTransaction
import kapi.core.sync.LamportClock
import kapi.core.sync.LocalMerge
import kapi.core.sync.DELETED_FIELD
import kapi.core.sync.SyncNamespace
import kapi.ledger.sync.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.security.MessageDigest

@Serializable
data class BookBackupData(
    val transactions: List<TxnEntity>, val categories: List<CategoryEntity>, val accounts: List<AccountEntity>,
    val ledgers: List<LedgerEntity>, val budgets: List<BudgetEntity>, val rules: List<CategoryRuleEntity>,
    val tags: List<TxnTagEntity>, val recurring: List<RecurringEntity> = emptyList(),
    val documents: List<SyncDocumentEntity> = emptyList(),
    val importBatches: List<ImportBatchEntity> = emptyList(),
    val learningControls: List<MerchantLearningControlEntity> = emptyList(),
)
@Serializable
data class BookBackupFile(val format: String = "kapi-full-backup", val version: Int = 3, val exportedAt: Long, val data: BookBackupData, val sha256: String)

/** Portable business backup; credentials/entitlements are excluded. Family authority comes from NAS. */
class FullBackup(private val db: KapiDatabase, private val editor: LocalEditWriter) {
    private val json = Json { encodeDefaults=true; ignoreUnknownKeys=true }
    private fun hash(data: BookBackupData) = MessageDigest.getInstance("SHA-256").digest(json.encodeToString(data).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun isFamilyTransaction(t: TxnEntity) =
        listOfNotNull(t.id,t.ledgerId,t.accountId,t.toAccountId,t.categoryId,t.refundOfId).any {SyncNamespace.isFamilyId(it)}

    fun familyTransactionCount(file: BookBackupFile) = file.data.transactions.count(::isFamilyTransaction)

    /** A portable file grants neither family membership nor permission to replay another member's edits. */
    private fun personalData(data: BookBackupData): BookBackupData {
        val transactions=data.transactions.filterNot(::isFamilyTransaction)
        val ids=transactions.map {it.id}.toSet()
        return data.copy(
            transactions=transactions,
            ledgers=data.ledgers.filterNot {SyncNamespace.isFamilyId(it.id)},
            categories=data.categories.filterNot {listOfNotNull(it.id,it.ledgerId,it.parentId).any {id -> SyncNamespace.isFamilyId(id)}},
            accounts=data.accounts.filterNot {SyncNamespace.isFamilyId(it.id)||SyncNamespace.isFamilyId(it.ledgerId)},
            budgets=data.budgets.filterNot {SyncNamespace.isFamilyId(it.id)||SyncNamespace.isFamilyId(it.ledgerId)},
            rules=data.rules.filterNot {SyncNamespace.isFamilyId(it.id)||SyncNamespace.isFamilyId(it.ledgerId)},
            tags=data.tags.filter {it.txnId in ids},
            recurring=data.recurring.filterNot {SyncNamespace.isFamilyId(it.id)},
            documents=data.documents.filterNot {ConfigSync.isFamilyConfiguration(it.entityId,it.payload)},
            importBatches=data.importBatches.filterNot {SyncNamespace.isFamilyId(it.id)||SyncNamespace.isFamilyId(it.ledgerId)},
            learningControls=data.learningControls.filterNot {SyncNamespace.isFamilyId(it.ledgerId)},
        )
    }

    suspend fun export(): String = db.withTransaction {
        val data=BookBackupData(db.txnDao().allIncludingDeleted().map { it.copy(serverFvJson="{}", pendingJson="{}", hasPending=false, delFvJson="{\"l\":0,\"d\":\"\"}", lamport=0) },
            db.categoryDao().allForPush().sortedBy { it.id }.map { it.copy(serverFvJson="{}", pendingJson="{}", hasPending=false, delFvJson="{\"l\":0,\"d\":\"\"}", lamport=0) },
            db.accountDao().allForPush().sortedBy { it.id }.map { it.copy(serverFvJson="{}", pendingJson="{}", hasPending=false, delFvJson="{\"l\":0,\"d\":\"\"}", lamport=0) },
            db.ledgerDao().all().map { it.copy(serverFvJson="{}", pendingJson="{}", hasPending=false, lamport=0) },
            db.budgetDao().all(), db.categoryRuleDao().all(), db.txnTagDao().all(), db.recurringDao().all().map { it.copy(lastNotifiedDate=null) },
            db.syncDocumentDao().all().filter { it.entity in setOf("investment_trade","investment_quote","investment_repo","investment_dividend") }.sortedWith(compareBy<SyncDocumentEntity>{it.entity}.thenBy{it.entityId}).map { it.copy(serverFvJson="{}",pendingJson="{}",delFvJson="{\"l\":0,\"d\":\"\"}",lamport=0) })
        val history=ImportHistory(db,editor)
        val backupTxns=data.transactions.associateBy {it.id}
        val batches=db.importBatchDao().all().map {batch ->
            val entries=history.entries(batch).map {entry ->
                val current=db.txnDao().byId(entry.txnId)
                if(current!=null && history.proof(current)==entry.proof)
                    entry.copy(proof=history.proof(backupTxns.getValue(entry.txnId))) else entry
            }
            batch.copy(entriesJson=json.encodeToString(entries))
        }
        val portable=data.copy(importBatches=batches,learningControls=db.merchantLearningControlDao().all())
        json.encodeToString(BookBackupFile(exportedAt=System.currentTimeMillis(), data=portable, sha256=hash(portable)))
    }

    fun preview(text: String): BookBackupFile {
        require(text.toByteArray().size <= 32*1024*1024) { "备份文件超过 32MB" }
        val file=json.decodeFromString<BookBackupFile>(text)
        require(file.format == "kapi-full-backup" && file.version in 1..3) { "不是支持的完整备份" }
        val canonical=json.parseToJsonElement(text).jsonObject.getValue("data").toString()
        val digest=MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        require(digest == file.sha256) { "备份校验失败，文件可能已损坏" }
        require(file.data.transactions.size <= 100_000 && file.data.transactions.map { it.id }.distinct().size == file.data.transactions.size) { "账单数量或 ID 不合法" }
        require(file.data.transactions.all { it.amountMinor >= 0 && it.direction in setOf("INCOME","EXPENSE") }) { "账单金额或方向不合法" }
        require(file.data.budgets.all { it.amountMinor >= 0 } && file.data.recurring.all { it.amountMinor >= 0 && it.frequency in setOf("MONTHLY","YEARLY","ONCE") && it.anchorDay in 1..31 && runCatching { java.time.LocalDate.parse(it.nextDate) }.isSuccess }) { "配置金额不合法" }
        require(file.data.documents.size<=100_000 && file.data.documents.map { it.entity to it.entityId }.distinct().size==file.data.documents.size) { "投资记录数量或标识无效" }
        for(doc in file.data.documents) when(doc.entity) {
            "investment_dividend" -> kapi.core.investment.Dividends.validate(json.decodeFromString<kapi.core.investment.InvestmentDividend>(doc.payload).also { require(it.id==doc.entityId) })
            "investment_repo" -> kapi.core.investment.ReverseRepos.validate(json.decodeFromString<kapi.core.investment.ReverseRepo>(doc.payload).also { require(it.id==doc.entityId) })
            "investment_trade" -> kapi.core.investment.Portfolio.validate(json.decodeFromString<kapi.core.investment.InvestmentTrade>(doc.payload).also { require(it.id==doc.entityId) })
            "investment_quote" -> json.decodeFromString<kapi.core.investment.Quote>(doc.payload).also { require(it.symbol==doc.entityId);kapi.core.investment.Portfolio.quantity(requireNotNull(it.price));java.time.LocalDate.parse(it.date) }
            else -> error("备份包含不支持的投资配置")
        }
        val activeDividends=file.data.documents.filter {it.entity=="investment_dividend" && !it.deleted}.map {json.decodeFromString<kapi.core.investment.InvestmentDividend>(it.payload)}
        val activeTrades=file.data.documents.filter {it.entity=="investment_trade" && !it.deleted}.map {json.decodeFromString<kapi.core.investment.InvestmentTrade>(it.payload)}
        kapi.core.investment.Dividends.validateLedger(activeDividends,activeTrades)
        require(file.data.learningControls.map {Triple(it.ledgerId,it.direction,it.merchant)}.distinct().size==file.data.learningControls.size) {"学习规则重复"}
        file.data.learningControls.forEach {
            require(it.direction in setOf("INCOME","EXPENSE") && it.merchant.isNotBlank())
            json.decodeFromString<List<String>>(it.ignoredTxnIdsJson)
        }
        require(file.data.importBatches.map {it.id}.distinct().size==file.data.importBatches.size) {"导入批次重复"}
        file.data.importBatches.forEach {b ->
            val entries=json.decodeFromString<List<ImportBatchEntry>>(b.entriesJson)
            json.decodeFromString<ImportBatchSummary>(b.summaryJson)
            b.undoSummaryJson?.let {json.decodeFromString<ImportUndoSummary>(it)}
            require(entries.map {it.txnId}.distinct().size==entries.size && entries.all {it.action in setOf("ADDED","RESTORED")}) {"导入批次内容无效"}
        }
        return file
    }

    suspend fun restore(text: String, device: String): Int {
        val file=preview(text) // All validation precedes the first write.
        return db.withTransaction {
            // Shared records stay in the exported archive, but are recovered from the original
            // NAS with a fresh member/device authorization. Existing family state is never overwritten.
            val data=personalData(file.data)
            db.ledgerDao().upsertAll(data.ledgers)
            for (cat in data.categories) editor.saveCategory(cat,device)
            for (acct in data.accounts) editor.saveAccount(acct,device)
            val preexisting=db.txnDao().allIncludingDeleted().map {it.id}.toSet()
            val state=db.syncStateDao().get() ?: SyncStateEntity()
            val clock=LamportClock(state.lamportCounter)
            for (txn in data.transactions) {
                val old=db.txnDao().byId(txn.id)
                var row=(old ?: txn.copy(deleted=false)).toSyncedRow()
                for ((field,value) in txn.businessValues()) row=LocalMerge.applyLocalEdit(row,field,value,clock,device,"")
                if (txn.deleted) row=LocalMerge.applyLocalEdit(row,DELETED_FIELD,"true",clock,device,"")
                db.txnDao().upsertAll(listOf(row.toEntity(txn)))
                db.txnTagDao().setTags(txn.id, data.tags.filter { it.txnId == txn.id }.map { it.tag })
            }
            for (budget in data.budgets) db.budgetDao().upsert(budget)
            for (rule in data.rules) db.categoryRuleDao().upsert(rule)
            for (reminder in data.recurring) db.recurringDao().put(reminder)
            db.syncStateDao().put((db.syncStateDao().get() ?: state).copy(lamportCounter=clock.current))
            for(doc in data.documents) ConfigSync(db).savePayload(doc.entity,doc.entityId,doc.payload,device,doc.deleted)
            val history=ImportHistory(db,editor)
            val backupRows=data.transactions.associateBy {it.id}
            for(batch in data.importBatches) if(db.importBatchDao().byId(batch.id)==null) {
                val entries=history.entries(batch).map {entry ->
                    val backup=backupRows[entry.txnId]
                    val restored=db.txnDao().byId(entry.txnId)
                    if(entry.txnId !in preexisting && backup!=null && restored!=null && entry.proof==history.proof(backup))
                        entry.copy(proof=history.proof(restored)) else entry
                }
                db.importBatchDao().put(batch.copy(entriesJson=json.encodeToString(entries)))
            }
            for(control in data.learningControls) db.merchantLearningControlDao().put(control)
            ConfigSync(db).capture(device,includeFamily=false)
            data.transactions.size
        }
    }
}
