package kapi.core.sync

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class PairingDeleteReceiptTest {
    private fun deleted(device: String = "local-device") =
        LocalMerge.applyLocalEdit(SyncedRow("txn", "offline"), DELETED_FIELD, "true", LamportClock(200), device, "delete")

    @Test fun offlineDeletionAcknowledgesOriginalStampAfterPairing() {
        for (oldDevice in listOf("local-device", "previous-pairing")) {
            val row = deleted(oldDevice)
            val sent = LocalMerge.buildOutboxChange(row, "new-pairing")!!
            assertEquals(FieldVersion(201, oldDevice), sent.localDeleteStamp)
            assertEquals(sent.changeId, LocalMerge.buildOutboxChange(row, "new-pairing")!!.changeId)
            assertFalse(Json.encodeToString(sent).contains("localDeleteStamp"))
            val committed = LocalMerge.applyPushSuccess(row, sent)
            assertFalse(committed.hasPending)
            assertFalse(committed.isVisible())
            assertEquals(FieldVersion(201, "new-pairing"), committed.delFv)
        }
    }

    @Test fun acknowledgementDoesNotClearConcurrentDeleteOrRestore() {
        val row = deleted()
        val sent = LocalMerge.buildOutboxChange(row, "paired")!!
        val deletedAgain = LocalMerge.applyLocalEdit(row, DELETED_FIELD, "true", LamportClock(300), "paired", "new-delete")
        val committedDelete = LocalMerge.applyPushSuccess(deletedAgain, sent)
        assertEquals(deletedAgain.pending, committedDelete.pending)
        assertFalse(committedDelete.isVisible())
        val restored = LocalMerge.applyLocalEdit(row, "note", "\"restored\"", LamportClock(300), "paired", "restore")
        val committedRestore = LocalMerge.applyPushSuccess(restored, sent)
        assertEquals(restored.pending, committedRestore.pending)
        assertTrue(committedRestore.isVisible())
    }

    @Test fun rejectedDeleteClearsOnlyTheSentOfflineDeletion() {
        val row = deleted()
        val sent = LocalMerge.buildOutboxChange(row, "paired")!!
        assertFalse(LocalMerge.applyPushRejection(row, sent, emptyList()).hasPending)
        val newer = LocalMerge.applyLocalEdit(row, DELETED_FIELD, "true", LamportClock(300), "paired", "new-delete")
        assertEquals(newer.pending, LocalMerge.applyPushRejection(newer, sent, emptyList()).pending)
    }
}
