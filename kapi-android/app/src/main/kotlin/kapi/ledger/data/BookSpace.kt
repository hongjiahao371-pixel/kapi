package kapi.ledger.data

import kapi.core.sync.SyncNamespace

fun managementLedger(selected:String):String = if(SyncNamespace.isFamilyId(selected)) selected else LedgerRepository.DEFAULT_LEDGER_ID
fun bookSpace(id:String):String = if(SyncNamespace.isFamilyId(id)) id.split(':',limit=3).take(2).joinToString(":") else ""
fun sameBookSpace(left:String,right:String):Boolean = bookSpace(left)==bookSpace(right)
