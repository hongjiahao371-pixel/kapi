package kapi.ledger.ui
import org.junit.Assert.*
import org.junit.Test
import kapi.ledger.data.TxnEntity
class DuplicateReviewTest {
    val t=TxnEntity("a","L1",1500,"EXPENSE","A",occurredAt=123456L,merchant="店")
    @Test fun scopeAndStrength(){
        val b=t.copy(id="b")
        assertEquals(2,reviewPeers(listOf(t,b),emptyMap()).size)
        for(x in listOf(b.copy(deleted=true),b.copy(toAccountId="B"),b.copy(refundOfId="c"),b.copy(accountId="B"),b.copy(ledgerId="L2"),b.copy(direction="INCOME"),b.copy(occurredAt=124000)))assertTrue(reviewPeers(listOf(t,x),emptyMap()).isEmpty())
        assertTrue(reviewPeers(listOf(t.copy(externalKey="order1"),b.copy(externalKey="order2")),emptyMap()).isEmpty())
        assertEquals(2,reviewPeers(listOf(t.copy(externalKey="order1"),b.copy(externalKey="order1",accountId="B")),emptyMap()).size)
        val f=listOf(t,b).map {it.copy(ledgerId="family:x:L1")}
        assertTrue(reviewPeers(f,mapOf("a" to "one","b" to "two")).isEmpty())
        assertTrue(reviewPeers(f,emptyMap()).isEmpty())
        assertEquals(2,reviewPeers(f,mapOf("a" to "one","b" to "one")).size)
        assertEquals("原账户（已归档） → B",b.copy(toAccountId="B").accountPath(mapOf("A" to "原账户（已归档）")))
    }
}
