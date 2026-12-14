package kapi.core.auto

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class CaptureRecoveryTest {
    private val pkg=AlipayPaymentResult.PACKAGE
    private val raw="账单详情\n商户全称 测试餐厅\n-12.30\n交易成功\n支付时间 2026-10-19 10:01:12\n付款方式 余额宝"
    private var time=0L
    private fun session()=ReceiptSession(clock={time})
    @Test fun transientFailureRetriesSameVisitAndCannotReclaimPendingOrConfirmed()=runBlocking {
        val s=session();val id=s.detail(pkg,1,raw,0,false)!!;assertTrue(s.claim(id));var calls=0
        val runner=ReceiptCaptureRunner(s,pause={time+=it})
        val value=runner.run(id,capture={if(++calls==1)error("transient");"draft"},retryable={false},eligible={true})
        assertEquals("draft",value);assertEquals(2,calls);assertTrue(s.pending(id,"d",2));assertFalse(s.claim(id))
        s.confirmed("d","t");assertFalse(s.claim(id));assertNull(s.failed(id,2,true))
    }
    @Test fun businessRejectionNeverRetries()=runBlocking {
        val s=session();val id=s.opaque(pkg,"a");s.claim(id);var calls=0
        val out=ReceiptCaptureRunner(s).run(id,capture={calls++;"reject"},retryable={false},eligible={true})
        assertEquals("reject",out);s.skipped(id,1);assertEquals(1,calls);assertFalse(s.claim(id))
    }
    @Test fun maximumAttemptsAreBoundedEvenUnderEventStorm()=runBlocking {
        val s=session();val id=s.opaque(pkg,"a");s.claim(id);var calls=0
        val out=ReceiptCaptureRunner(s,pause={time+=it}).run(id,capture={calls++;"retryable"},retryable={true},eligible={true})
        assertNull(out);assertEquals(3,calls);assertEquals(2000L,time)
        repeat(50){assertFalse(s.claim(id))};assertEquals(ReceiptSession.Phase.FAILED,s.snapshot()?.phase)
    }
    @Test fun leavingDuringBackoffNeverRunsOrBindsAnOldReceipt()=runBlocking {
        val s=session();val old=s.opaque(pkg,"a");s.claim(old);var calls=0
        ReceiptCaptureRunner(s,pause={time+=it;s.leave();s.opaque(pkg,"b")}).run(old,capture={calls++;"retry"},retryable={true},eligible={true})
        assertEquals(1,calls);assertFalse(s.pending(old,"stale",1));assertNotEquals(old,s.snapshot()?.id)
        assertEquals(ReceiptSession.Phase.UNREAD,s.snapshot()?.phase)
    }
    @Test fun screenLockAndChangedWindowStopRecovery()=runBlocking {
        val s=session();val id=s.opaque(pkg,"a");s.claim(id);var calls=0
        val out=ReceiptCaptureRunner(s,pause={time+=it}).run(id,capture={calls++;"retry"},retryable={true},eligible={false})
        assertNull(out);assertEquals(1,calls);assertFalse(s.claim(id))
    }
    @Test fun cancellationIsNotRetriedOrSwallowed()=runBlocking {
        val s=session();val id=s.opaque(pkg,"a");s.claim(id);var calls=0
        try {ReceiptCaptureRunner(s).run(id,capture={calls++;throw CancellationException("gone")},retryable={false},eligible={true});fail("cancel swallowed")}
        catch(_:CancellationException){}
        assertEquals(1,calls);assertEquals(ReceiptSession.Phase.FAILED,s.snapshot()?.phase)
    }
    @Test fun hungCaptureTimesOutWithBoundedRecovery()=runBlocking {
        val s=session();val id=s.opaque(pkg,"a");s.claim(id);var calls=0
        val out=ReceiptCaptureRunner(s,pause={time+=it},timeoutMillis=15).run(id,capture={calls++;delay(1000);"late"},retryable={false},eligible={true})
        assertNull(out);assertEquals(3,calls);assertEquals(ReceiptSession.Phase.FAILED,s.snapshot()?.phase)
    }
    @Test fun oldAttemptCannotCompleteOrResetTheNewAttempt() {
        val s=session();val id=s.opaque(pkg,"a");s.claim(id);assertEquals(500L,s.failed(id,1,true))
        assertFalse(s.claim(id));time=500;assertTrue(s.claim(id))
        assertFalse(s.pending(id,"old",1));assertNull(s.failed(id,1,true));assertTrue(s.isAttempt(id,2))
        assertTrue(s.pending(id,"new",2));s.dismissed("new");time=10000;assertFalse(s.claim(id))
    }
    @Test fun timelineHasBoundedMetadataAndStableElapsedTime() {
        val t=CaptureTimeline({time},2);t.record("trace-1",CaptureTimeline.Stage.STARTED);time=20
        assertEquals(20L,t.record("trace-1",CaptureTimeline.Stage.RETRY_WAIT,CaptureTimeline.Reason.TIMEOUT).elapsedMs)
        t.record("trace-1",CaptureTimeline.Stage.DRAFTED);assertEquals(2,t.events().size)
        assertEquals(1L,t.counts()["RETRY_WAIT/TIMEOUT"])
        assertTrue(runCatching {t.record("商户及账号原文",CaptureTimeline.Stage.STARTED)}.isFailure)
        t.clear();assertTrue(t.events().isEmpty());assertTrue(t.counts().isEmpty())
    }
}
