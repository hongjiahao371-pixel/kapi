package kapi.ledger.data

import androidx.room.*
import kapi.ledger.sync.LocalEditWriter
import kapi.ledger.sync.businessValues
import kapi.ledger.sync.toSyncedRow
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.security.MessageDigest

@Dao
interface ImportBatchDao {
    @Query("SELECT * FROM import_batch WHERE ledgerId = :ledger ORDER BY createdAt DESC, id DESC")
    fun observe(ledger: String): Flow<List<ImportBatchEntity>>
    @Query("SELECT * FROM import_batch ORDER BY createdAt, id") suspend fun all(): List<ImportBatchEntity>
    @Query("SELECT * FROM import_batch WHERE id = :id") suspend fun byId(id: String): ImportBatchEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(batch: ImportBatchEntity)
}

@Serializable
data class ImportBatchSummary(
    val recognized: Int, val selected: Int, val added: Int, val restored: Int,
    val duplicate: Int, val suspected: Int, val fileDuplicate: Int,
    val neutral: Int, val unpaid: Int, val issues: List<String>,
    val unselected: Int, val incomeMinor: Long, val expenseMinor: Long,
    val skippedDetails: List<ImportSkippedDetail> = emptyList(),
    val sourceRows:Int?=null,val correctedRows:Int=0,
)
@Serializable
data class ImportSkippedDetail(val index: Int, val merchant: String?, val amountMinor: Long,
    val occurredAt: Long, val reason: String, val existingMerchant: String? = null,
    val existingAmountMinor: Long? = null, val existingOccurredAt: Long? = null)
@Serializable
data class ImportBatchEntry(val txnId: String, val action: String, val proof: String)
@Serializable
data class ImportUndoSummary(val removed: Int = 0, val modified: Int = 0, val absent: Int = 0, val linked: Int = 0)
data class ImportUndoPreview(val batch: ImportBatchEntity, val eligible: List<String>, val summary: ImportUndoSummary)

/** A sync acknowledgement preserves effective field versions; subsequent edits do not.
 * Checking versions also protects edits reverted to the original value and later re-imports.
 */
class ImportHistory(private val db: KapiDatabase, private val editor: LocalEditWriter) {
    val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    fun summary(batch: ImportBatchEntity) = json.decodeFromString<ImportBatchSummary>(batch.summaryJson)
    fun entries(batch: ImportBatchEntity) = json.decodeFromString<List<ImportBatchEntry>>(batch.entriesJson)
    suspend fun proof(txn: TxnEntity): String {
        val row = txn.toSyncedRow()
        val effective = (row.serverFv.keys + row.pending.keys).sorted().associateWith { field ->
            val fv = listOfNotNull(row.serverFv[field], row.pending[field]?.stamp).maxOrNull()
            listOf(fv?.lamport.toString(), fv?.device.orEmpty())
        }
        val body = json.encodeToString(txn.businessValues().toSortedMap().toMap()) +
            json.encodeToString(effective) + json.encodeToString(listOf(row.delFv.lamport.toString(), row.delFv.device)) +
            txn.attachmentCount + json.encodeToString(db.txnTagDao().tagsFor(txn.id).sorted())
        return MessageDigest.getInstance("SHA-256").digest(body.toByteArray()).joinToString("") { "%02x".format(it) }
    }
    suspend fun preview(id: String, ledger: String): ImportUndoPreview = db.withTransaction {
        val batch = requireNotNull(db.importBatchDao().byId(id)) { "导入记录已不存在" }
        require(batch.ledgerId == ledger) { "账本已切换，请重新查看" }
        val list = entries(batch)
        if (batch.undoneAt != null) return@withTransaction ImportUndoPreview(batch, emptyList(),
            batch.undoSummaryJson?.let { json.decodeFromString<ImportUndoSummary>(it) } ?: ImportUndoSummary())
        val eligible = mutableListOf<String>()
        var changed = 0; var absent = 0; var related = 0
        for (entry in list) {
            val current = db.txnDao().byId(entry.txnId)
            when {
                current == null || current.deleted -> absent++
                current.ledgerId != ledger || proof(current) != entry.proof -> changed++
                else -> eligible.add(current.id)
            }
        }
        // A modified refund within this batch must also protect its original transaction.
        val active = db.txnDao().allNotDeleted()
        do {
            val protected = active.filter { it.id !in eligible }.mapNotNull { it.refundOfId }.toSet()
            val targets = eligible.filter { it in protected }
            eligible.removeAll(targets.toSet()); related += targets.size
        } while (targets.isNotEmpty())
        ImportUndoPreview(batch, eligible, ImportUndoSummary(eligible.size, changed, absent, related))
    }
    /** Recheck inside the same transaction as the tombstones; never hard-delete ledger rows. */
    suspend fun undo(id: String, ledger: String, device: String): ImportUndoSummary = db.withTransaction {
        val checked = preview(id, ledger)
        if (checked.batch.undoneAt != null) return@withTransaction checked.summary
        checked.eligible.forEach { editor.softDelete(it, device.ifBlank { "local-device" }) }
        db.importBatchDao().put(checked.batch.copy(undoneAt = System.currentTimeMillis(),
            undoSummaryJson = json.encodeToString(checked.summary)))
        checked.summary
    }
}
