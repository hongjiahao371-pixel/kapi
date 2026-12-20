package kapi.core.sync
import org.junit.Assert.*
import org.junit.Test

class DeleteHoldTest {
    private val stamp=FieldVersion(3867,"old")
    private val broken=SyncedRow("txn","one",pending=mapOf("amount_minor" to PendingField("1500",stamp)),deleted=true,lamport=3867)
    @Test fun noImplicitResurrection() {
        val live=broken.copy(deleted=false)
        val sent=LocalMerge.buildOutboxChange(live,"paired")!!
        for(row in listOf(broken,LocalMerge.applyRemote(broken,Snapshot("txn","one",fv=mapOf("note" to FieldVersion(4000,"b")))))) {
            assertFalse(row.isVisible())
            assertNull(LocalMerge.buildOutboxChange(row,"paired"))
        }
        assertFalse(LocalMerge.applyPushSuccess(broken,sent).isVisible())
        assertTrue(LocalMerge.applyPushSuccess(live,sent).isVisible())
    }
    @Test fun onlyExplicitChoiceReleasesHold(){
        val clock=LamportClock(4000)
        for(restore in listOf(true,false)){
            val row=LocalMerge.applyLocalEdit(broken,if(restore)"amount_minor" else DELETED_FIELD,if(restore)"1500" else "true",clock,"paired","")
            val sent=LocalMerge.buildOutboxChange(row,"paired")!!
            assertEquals(if(restore)"upsert" else "delete",sent.op)
            val ack=LocalMerge.applyPushSuccess(row,sent)
            assertEquals(restore,ack.isVisible())
            assertNull(LocalMerge.buildOutboxChange(ack,"paired"))
        }
    }
}
