package kapi.ledger.sync

import androidx.room.withTransaction
import kapi.core.sync.*
import kapi.ledger.data.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** Existing entities keep their UI tables; this table retains per-row sync versions and tombstones. */
class ConfigSync(private val db: KapiDatabase) {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    /** Persist configuration and its outbox in the same transaction as the user edit. */
    suspend fun mutate(deviceId: String, edit: suspend () -> Unit) = db.withTransaction {
        edit()
        capture(deviceId)
    }

    suspend fun capture(deviceId: String, includeFamily: Boolean = true) = db.withTransaction {
        val current = buildMap<Pair<String, String>, String> {
            db.budgetDao().all().forEach { put("budget" to it.id, json.encodeToString(it)) }
            db.categoryRuleDao().all().forEach { put("category_rule" to it.id, json.encodeToString(it)) }
            db.ledgerDao().all().filter { !it.deleted }.forEach { put("ledger" to it.id, json.encodeToString(it.copy(serverFvJson="{}", pendingJson="{}", hasPending=false, lamport=0))) }
            db.recurringDao().all().forEach { put("recurring" to it.id, json.encodeToString(it.copy(lastNotifiedDate=null))) }
        }
        val existing = db.syncDocumentDao().all().associateBy { it.entity to it.entityId }
        val state = db.syncStateDao().get() ?: SyncStateEntity()
        val clock = LamportClock(state.lamportCounter)
        for ((key, payload) in current) {
            if (!includeFamily && isFamilyConfiguration(key.second, payload)) continue
            val before = existing[key] ?: SyncDocumentEntity(key.first, key.second)
            if (!before.deleted && (before.payload == payload ||
                (key.first=="ledger" && sameLedgerPayload(before.payload,payload)))) continue
            val row = LocalMerge.applyLocalEdit(before.toSyncedRow(), "payload", payload.asJsonString(), clock, deviceId.ifBlank { "local-device" }, "")
            db.syncDocumentDao().put(row.toDocument())
        }
        for ((key, doc) in existing) {
            if (!includeFamily && isFamilyConfiguration(key.second, doc.payload)) continue
            if (key in current || doc.deleted || doc.entity !in MANAGED_ENTITIES) continue
            val row = LocalMerge.applyLocalEdit(doc.toSyncedRow(), DELETED_FIELD, "true", clock, deviceId.ifBlank { "local-device" }, "")
            db.syncDocumentDao().put(row.toDocument())
        }
        db.syncStateDao().put(state.copy(lamportCounter=clock.current))
    }

    // NAS-created books may omit fields with default values. Merely reading one
    // must not generate a competing rename/configuration edit on every phone.
    private fun sameLedgerPayload(a:String,b:String):Boolean = runCatching {
        json.decodeFromString<LedgerEntity>(a).copy(serverFvJson="{}",pendingJson="{}",hasPending=false,lamport=0) ==
            json.decodeFromString<LedgerEntity>(b).copy(serverFvJson="{}",pendingJson="{}",hasPending=false,lamport=0)
    }.getOrDefault(false)

    suspend fun savePayload(entity:String,id:String,payload:String,deviceId:String,deleted:Boolean=false) = db.withTransaction {
        require(entity in setOf("investment_trade","investment_quote","investment_repo","investment_dividend"))
        val before=db.syncDocumentDao().byId(entity,id) ?: SyncDocumentEntity(entity,id)
        if(!deleted && !before.deleted && before.payload==payload) return@withTransaction
        val state=db.syncStateDao().get() ?: SyncStateEntity();val clock=LamportClock(state.lamportCounter)
        val row=LocalMerge.applyLocalEdit(before.toSyncedRow(),if(deleted) DELETED_FIELD else "payload",if(deleted) "true" else payload.asJsonString(),clock,deviceId.ifBlank { "local-device" },"")
        db.syncDocumentDao().put(row.toDocument());db.syncStateDao().put(state.copy(lamportCounter=clock.current))
    }

    suspend fun apply(snapshot: Snapshot) {
        val prior = db.syncDocumentDao().byId(snapshot.entity, snapshot.entityId) ?: SyncDocumentEntity(snapshot.entity, snapshot.entityId)
        val merged = LocalMerge.applyRemote(prior.toSyncedRow(), snapshot).toDocument()
        db.syncDocumentDao().put(merged)
        if (merged.deleted) {
            when (merged.entity) {
                "budget" -> db.budgetDao().delete(merged.entityId)
                "category_rule" -> db.categoryRuleDao().delete(merged.entityId)
                "recurring" -> db.recurringDao().delete(merged.entityId)
                "ledger" -> db.ledgerDao().all().firstOrNull { it.id == merged.entityId }?.let { db.ledgerDao().upsertAll(listOf(it.copy(deleted=true))) }
            }
            return
        }
        // Invalid payload aborts the pull transaction; its cursor is never acknowledged.
        when (merged.entity) {
            "investment_dividend" -> kapi.core.investment.Dividends.validate(json.decodeFromString<kapi.core.investment.InvestmentDividend>(merged.payload).also { require(it.id==merged.entityId) })
            "investment_repo" -> kapi.core.investment.ReverseRepos.validate(json.decodeFromString<kapi.core.investment.ReverseRepo>(merged.payload).also { require(it.id==merged.entityId) })
            "investment_trade" -> kapi.core.investment.Portfolio.validate(json.decodeFromString<kapi.core.investment.InvestmentTrade>(merged.payload).also { require(it.id==merged.entityId) })
            "investment_quote" -> json.decodeFromString<kapi.core.investment.Quote>(merged.payload).also { require(it.symbol==merged.entityId);require(it.price!=null);kapi.core.investment.Portfolio.quantity(requireNotNull(it.price));java.time.LocalDate.parse(it.date) }
            "budget" -> db.budgetDao().upsert(json.decodeFromString<BudgetEntity>(merged.payload).also { require(it.id == merged.entityId) })
            "category_rule" -> db.categoryRuleDao().upsert(json.decodeFromString<CategoryRuleEntity>(merged.payload).also { require(it.id == merged.entityId) })
            "ledger" -> db.ledgerDao().upsertAll(listOf(json.decodeFromString<LedgerEntity>(merged.payload).also { require(it.id == merged.entityId) }))
            "recurring" -> {
                val incoming = json.decodeFromString<RecurringEntity>(merged.payload).also { require(it.id == merged.entityId) }
                val local = db.recurringDao().all().firstOrNull { it.id == incoming.id }
                db.recurringDao().put(incoming.copy(lastNotifiedDate=local?.lastNotifiedDate))
            }
        }
    }

    companion object {
        val MANAGED_ENTITIES=setOf("budget", "category_rule", "ledger", "recurring")
        val ENTITIES = MANAGED_ENTITIES + setOf("investment_trade","investment_quote","investment_repo","investment_dividend")
        /** Imported files cannot establish family membership or ownership. */
        internal fun isFamilyConfiguration(id: String, payload: String): Boolean =
            SyncNamespace.isFamilyId(id) || runCatching {
                val data=Json.parseToJsonElement(payload).jsonObject
                listOf("id","ledgerId","accountId","account_id").any { key ->
                    (data[key] as? kotlinx.serialization.json.JsonPrimitive)?.content?.let { SyncNamespace.isFamilyId(it) }==true
                }
            }.getOrDefault(false)
    }
}

internal fun SyncDocumentEntity.toSyncedRow() = SyncedRow(
    entity=entity, entityId=entityId, values=mapOf("payload" to payload.asJsonString()),
    serverFv=serverFvJson.decodeFv(), pending=pendingJson.decodePending(), delFv=delFvJson.decodeDelFv(), deleted=deleted, lamport=lamport,
)
internal fun SyncedRow.toDocument() = SyncDocumentEntity(
    entity, entityId, values["payload"]?.asPlainString() ?: "", serverFv.encodeFv(), pending.encodePending(), delFv.encodeDelFv(), deleted, lamport,
)
