package kapi.ledger.data

import kotlinx.serialization.json.*
fun AccountEntity.availableIn(ledger:String):Boolean {
    // Empty custom scope permits use across this person's books, never across
    // the boundary between a private account and a family-owned account.
    fun familySpace(id:String):String? = id.takeIf {it.startsWith(kapi.core.sync.SyncNamespace.FAMILY_PREFIX)}
        ?.split(':',limit=3)?.take(2)?.joinToString(":")
    if(familySpace(ledgerId)!=familySpace(ledger)) return false
    val scope=runCatching { Json.parseToJsonElement(ledgerScopeJson).jsonArray.map { it.jsonPrimitive.content } }.getOrElse { return false }
    return scope.isEmpty() || ledger in scope
}
