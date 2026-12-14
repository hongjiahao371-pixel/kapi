package kapi.ledger.sync
import kapi.core.sync.SyncedRow
import kapi.ledger.data.CategoryEntity
import org.junit.Test
import org.junit.Assert.*

class SyncCategoryLedgerTest {
 @Test fun categoryLedgerTravelsAsPartOfBusinessValues(){
  assertEquals("\"L2\"",CategoryEntity("c","L2",name="午餐").businessValues()["ledger_id"])
 }
 @Test fun remoteLedgerFieldAndLegacyFallbackRemainCompatible(){
  val original=CategoryEntity("c","L1",name="午餐")
  assertEquals("L2",SyncedRow("category","c",values=mapOf("ledger_id" to "\"L2\"")).toCategory(original).ledgerId)
  assertEquals("L1",SyncedRow("category","c",values=emptyMap()).toCategory(original).ledgerId)
 }
}
