package kapi.ledger.sync

import kapi.core.sync.SyncNamespace
import kapi.ledger.data.KapiDatabase
import kapi.ledger.data.SyncDocumentEntity
import kotlinx.serialization.json.*

/** Determines ownership from the record's book, never from the selected screen. */
class SyncSpace(private val db: KapiDatabase, val id: String? = null) {
    val prefix: String get()=id?.let {SyncNamespace(it).prefix}.orEmpty()
    suspend fun namespace(): SyncNamespace? {
        val space=id ?: return null
        val documentIds=db.syncDocumentDao().all().filter {owns(it)}.groupBy {it.entity}.mapValues {(_,rows)->rows.map {it.entityId}.toSet()}
        return SyncNamespace(space,documentIds+mapOf(
            "txn" to db.txnDao().scopedIds(prefix).toSet(),
            "category" to db.categoryDao().scopedIds(prefix).toSet(),
            "account" to db.accountDao().scopedIds(prefix).toSet(),
        ))
    }
    suspend fun owns(doc: SyncDocumentEntity): Boolean {
        if(doc.entity==FAMILY_AUTHOR_ENTITY || (id!=null&&doc.entity=="recurring")) return false
        val ledger=when(doc.entity) {
            "ledger" -> doc.entityId
            "budget","category_rule","recurring" -> payload(doc)["ledgerId"]?.jsonPrimitive?.content
            "investment_trade","investment_repo","investment_dividend" -> payload(doc).let {it["accountId"] ?: it["account_id"]}?.jsonPrimitive?.content?.let {db.accountDao().byId(it)?.ledgerId}
            else -> null
        }
        return if(id==null) !SyncNamespace.isFamilyId(ledger.orEmpty()) && !SyncNamespace.isFamilyId(doc.entityId)
            else ledger?.startsWith(prefix)==true || doc.entityId.startsWith(prefix)
    }
    private fun payload(doc: SyncDocumentEntity):JsonObject =
        Json.parseToJsonElement(doc.payload).jsonObject
}
