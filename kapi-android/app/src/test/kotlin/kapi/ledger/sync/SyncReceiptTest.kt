package kapi.ledger.sync

import kapi.core.sync.*
import org.junit.Assert.*
import org.junit.Test

class SyncReceiptTest {
    @Test fun unacknowledgedOrInvalidRowsStayPending() {
        val row = LocalMerge.applyLocalEdit(SyncedRow("txn", "one"), "note", "\"offline\"", LamportClock(), "local", "c")
        val sent = LocalMerge.buildOutboxChange(row, "paired")!!
        assertEquals(row, mergePushReceipt(row, sent, PushDto()))
        assertEquals(row, mergePushReceipt(row, sent, PushDto(listOf(sent.changeId), listOf(RejectedDto(sent.changeId, kind="invalid")))))
    }

    @Test fun partialReceiptCommitsAcceptedFieldsAndKeepsConcurrentEdits() {
        val clock = LamportClock()
        var row = LocalMerge.applyLocalEdit(SyncedRow("txn", "one"), "note", "\"offline\"", clock, "local", "c")
        row = LocalMerge.applyLocalEdit(row, "amount_minor", "250", clock, "local", "c")
        val sent = LocalMerge.buildOutboxChange(row, "paired")!!
        val newer = LocalMerge.applyLocalEdit(row, "note", "\"newer\"", clock, "paired", "c2")
        val response = PushDto(listOf(sent.changeId), listOf(RejectedDto(sent.changeId, fields=listOf("amount_minor"), kind="stale")))
        val got = mergePushReceipt(newer, sent, response)
        assertEquals(setOf("note"), got.pending.keys)
        assertEquals(newer.pending["note"], got.pending["note"])
        assertEquals(sent.fv["note"], got.serverFv["note"])
        assertFalse(got.serverFv.containsKey("amount_minor"))
    }

    @Test fun rejectedDeletionDoesNotCreateAServerTombstone() {
        val row = LocalMerge.applyLocalEdit(SyncedRow("txn", "one"), DELETED_FIELD, "true", LamportClock(), "local-device", "c")
        val sent = LocalMerge.buildOutboxChange(row, "paired")!!
        val got = mergePushReceipt(row, sent, PushDto(listOf(sent.changeId), listOf(RejectedDto(sent.changeId, kind="delete_rejected"))))
        assertFalse(got.hasPending)
        assertEquals(FieldVersion(), got.delFv)
        val remote = Snapshot("txn", "one", mapOf("note" to "\"remote\""), mapOf("note" to FieldVersion(9,"other")))
        assertTrue(LocalMerge.applyRemote(got, remote).isVisible())
    }
}
