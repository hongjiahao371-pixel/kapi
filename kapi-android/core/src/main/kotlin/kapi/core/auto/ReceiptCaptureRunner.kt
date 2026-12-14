package kapi.core.auto

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

/** Shared production/test orchestration. Only a claimed, owned receipt can retry. */
class ReceiptCaptureRunner(private val session:ReceiptSession,
    private val pause:suspend(Long)->Unit={delay(it)},private val timeoutMillis:Long=20_000) {
    init {require(timeoutMillis>0)}
    suspend fun <T> run(id:String?,capture:suspend()->T,retryable:(T)->Boolean,eligible:suspend()->Boolean,
        report:(CaptureTimeline.Stage,CaptureTimeline.Reason)->Unit={_,_->}):T? {
        while(true) {
            val attempt=if(id!=null)session.snapshot()?.takeIf {it.id==id}?.attempt ?: return null else 1
            if(id!=null && !session.isAttempt(id,attempt))return null
            report(CaptureTimeline.Stage.CAPTURING,CaptureTimeline.Reason.NONE)
            var failure=CaptureTimeline.Reason.PIPELINE_EXCEPTION
            val outcome=try {withTimeout(timeoutMillis){capture()}}
            catch(e:TimeoutCancellationException){failure=CaptureTimeline.Reason.TIMEOUT;null}
            catch(e:CancellationException){if(id!=null)session.cancel(id);throw e}
            catch(e:Exception){null}
            if(id!=null && !session.isAttempt(id,attempt)) {
                report(CaptureTimeline.Stage.SKIPPED,CaptureTimeline.Reason.STALE_RESULT);return null
            }
            if(outcome!=null && !retryable(outcome))return outcome
            val wait=if(id!=null)session.failed(id,attempt,true) else null
            if(wait==null){report(CaptureTimeline.Stage.FAILED,CaptureTimeline.Reason.RETRY_EXHAUSTED);return null}
            report(CaptureTimeline.Stage.RETRY_WAIT,failure)
            try {pause(wait)}catch(e:CancellationException){session.cancel(requireNotNull(id));throw e}
            if(!eligible() || !session.claim(requireNotNull(id))) {
                session.cancel(requireNotNull(id));report(CaptureTimeline.Stage.SKIPPED,CaptureTimeline.Reason.PAGE_LEFT);return null
            }
        }
    }
}
