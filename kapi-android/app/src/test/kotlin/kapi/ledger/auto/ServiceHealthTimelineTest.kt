package kapi.ledger.auto

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ServiceHealthTimelineTest {
    @Test fun staleStopFromOldInstanceCannotClearNewConnection() {
        val state=ServiceHealthTimeline().connected("old",1).connected("new",2)
        assertEquals(state,state.stopped("old",3,ServiceHealthTimeline.Kind.UNBOUND))
        assertEquals("new",state.owner)
    }
    @Test fun eventsFromOldOrAbsentSessionsAreIgnored() {
        val state=ServiceHealthTimeline().connected("new",1)
        assertEquals(state,state.event("old",9))
        assertEquals(state,state.event(null,9))
        assertNull(state.lastEventAt)
    }
    @Test fun quietPageDoesNotGenerateFailureOrRecovery() {
        val state=ServiceHealthTimeline().connected("x",1)
        assertNull(state.lastEventAt)
        assertEquals(listOf(ServiceHealthTimeline.Kind.CONNECTED),state.marks.map {it.kind})
    }
    @Test fun firstEventIsRecordedOnceAndPersistenceThrottlesRepaints() {
        val state=ServiceHealthTimeline().connected("x",1).event("x",100)
        repeat(1000) {assertEquals(state,state.event("x",101L+it))}
        val later=state.event("x",30_101)
        assertEquals(30_101L,later.lastEventAt)
        assertEquals(1,later.marks.count {it.kind==ServiceHealthTimeline.Kind.FIRST_EVENT})
    }
    @Test fun clockMovingBackDoesNotFreezeDiagnosticUpdates() {
        val state=ServiceHealthTimeline().connected("x",100_000).event("x",100_001).event("x",1)
        assertEquals(1L,state.lastEventAt)
    }
    @Test fun persistedHistoryCannotPretendThatServiceIsCurrentlyBound() {
        val state=ServiceHealthTimeline().connected("x",1).event("x",2)
        val loaded=Json.decodeFromString<ServiceHealthTimeline>(Json.encodeToString(state))
        assertNull(loaded.owner)
        assertEquals(state.marks,loaded.marks)
        assertEquals(loaded,loaded.event("x",999_999))
    }
    @Test fun startClearsPriorProcessOwnershipAndCurrentEventProof() {
        val state=ServiceHealthTimeline().connected("x",1).event("x",2).started(3)
        assertNull(state.owner);assertNull(state.lastEventAt)
        assertEquals(ServiceHealthTimeline.Kind.APP_START,state.marks.last().kind)
    }
    @Test fun historyIsBounded() {
        var state=ServiceHealthTimeline()
        repeat(1000) {state=state.started(it.toLong()).connected("x$it",it.toLong())}
        assertEquals(32,state.marks.size)
    }
    @Test fun unbindAndDestroyCannotBeCountedTwice() {
        val state=ServiceHealthTimeline().connected("x",1).stopped("x",2,ServiceHealthTimeline.Kind.UNBOUND)
        assertNull(state.owner)
        assertEquals(state,state.stopped("x",3,ServiceHealthTimeline.Kind.DESTROYED))
    }
    @Test fun sigkillAndUnknownDoNotBlameVendorOrUser() {
        for(reason in listOf(0,2,13,999)) {
            val label=ProcessExitMeaning.label(reason)
            assertFalse(label.contains("厂商"));assertFalse(label.contains("内存不足"))
        }
        assertTrue(ProcessExitMeaning.label(10).contains("部分系统更新"))
        assertTrue(ProcessExitMeaning.label(3).contains("系统报告"))
    }
}
