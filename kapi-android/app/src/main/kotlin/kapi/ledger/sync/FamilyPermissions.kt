package kapi.ledger.sync

import kapi.ledger.data.KapiDatabase
import kapi.ledger.data.SyncDocumentEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

internal const val FAMILY_AUTHOR_ENTITY="family_author"
data class FamilyIdentity(val id:String,val name:String,val editAll:Boolean=false)
@Serializable data class FamilyAuthor(val memberId:String,val name:String,val ledgerId:String)
internal suspend fun KapiDatabase.familyAuthor(txnId:String):FamilyAuthor? =
    syncDocumentDao().byId(FAMILY_AUTHOR_ENTITY,txnId)?.let {runCatching {Json.decodeFromString<FamilyAuthor>(it.payload)}.getOrNull()}
internal suspend fun KapiDatabase.saveFamilyAuthor(txnId:String,author:FamilyAuthor) {
    syncDocumentDao().put(SyncDocumentEntity(FAMILY_AUTHOR_ENTITY,txnId,Json.encodeToString(author)))
}
