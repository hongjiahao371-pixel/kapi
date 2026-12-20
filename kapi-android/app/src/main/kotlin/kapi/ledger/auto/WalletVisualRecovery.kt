package kapi.ledger.auto

import android.graphics.Bitmap
import android.os.SystemClock
import kapi.core.auto.PaymentId
import kapi.core.auto.PaymentPageIdentity
import kapi.core.auto.WalletOcrPolicy
import kotlinx.coroutines.*

/** An opaque wallet can change receipts without exposing new text or a click.
 * A short event-driven pixel check bridges that gap after the initial OCR visit.
 * No images leave memory, no payment visit is invented, and all submissions still
 * pass the normal foreground, receipt, classification and financial dedup gates. */
internal class WalletVisualRecovery(
    private val scope:CoroutineScope,
    private val current:()->WalletWindow?,
    private val capture:suspend(Int)->CommerceScreenReader.Capture,
    private val fingerprint:(Bitmap)->String,
    private val recognize:suspend(WalletWindow,Bitmap,WalletOcrPolicy.FrameChecks,WalletFrameOcr.Snapshot?)->String,
    private val submit:(String,String,Long)->Boolean,
    private val busy:()->Boolean = {false},
    private val ordinary:(String)->Unit = {},
    private val report:(String)->Unit = {},
    private val clock:()->Long = SystemClock::elapsedRealtime,
    private val pause:suspend(Long)->Unit = {delay(it)},
    private val frames:WalletFrameOcr?=null,
) {
    private var job:Job?=null
    private var page:WalletWindow?=null
    private var observedAt=0L
    // Accessed on the service's serial reader. Seed only after a successful
    // primary dispatch. A failed dispatch still gets its normal recovery.
    private var acceptedIdentity:String?=null
    private fun identity(text:String)=PaymentId.importIdentity(text) ?: PaymentPageIdentity.key(text,0)
    fun submitted(expected:WalletWindow,text:String) {
        if(expected.samePage(page))acceptedIdentity=identity(text)
    }
    val active:Boolean get()=job?.isActive==true

    private fun eligible(p:WalletWindow)=p.opaqueNativeRoot &&
        WalletOcrPolicy.candidate(p.pkg,p.activity,p.nodeText,p.preferScreenshot)

    fun observe(p:WalletWindow?) {
        if(p==null || !eligible(p)){stop();return}
        observedAt=clock()
        if(job?.isActive==true && p.samePage(page))return
        acceptedIdentity=null
        job?.cancel();page=p
        job=scope.launch {runVisit(p)}
    }
    fun stop(){job?.cancel();job=null;page=null;acceptedIdentity=null}

    private suspend fun runVisit(expected:WalletWindow) {
        var previous:String?=null
        var transitionProbeUsed=false
        var nextPause=800L
        var nextOcrAt=0L
        var failures=0
        var pending:String?=null
        var pendingIdentity:String?=null
        try {
            while(true) {
                pause(nextPause)
                nextPause=800L
                // Wait for the primary reader without adding another 800 ms
                // after its last incomplete frame. No window reads while busy.
                var waited=false
                while(busy() && clock()-observedAt<=4_000){waited=true;pause(100)}
                if(waited)pause(150)
                currentCoroutineContext().ensureActive()
                if(clock()-observedAt>4_000 || !expected.samePage(current()))return
                val started=clock()
                val frame=capture(expected.windowId)
                val original=frame.bitmap
                if(original==null) {
                    if(++failures>=2)return
                    continue
                }
                val pixels=if(original.config==Bitmap.Config.HARDWARE)original.copy(Bitmap.Config.ARGB_8888,false) else original
                try {
                    if(!expected.samePage(current()))return
                    if(WalletBodyProbe.inspect(expected,pixels)!=WalletBodyProbe.READY) {
                        // Never replay a pending result across a loading/covered frame.
                        pending=null;pendingIdentity=null;previous=null
                        nextPause=500L
                        continue
                    }
                    val snapshot=if(frames!=null && !pixels.isMutable && pixels.config==Bitmap.Config.ARGB_8888)
                        withContext(Dispatchers.Default){WalletFrameOcr.Snapshot.of(pixels,frames)} else null
                    val signature=snapshot?.signature ?: withContext(Dispatchers.Default){fingerprint(pixels)}
                    if(!expected.samePage(current()))return
                    if(busy())continue
                    if(signature==previous) {
                        // A newly identified bill may meet the native path's brief
                        // debounce. Retry once on freshly captured identical pixels,
                        // without another model read or a new financial identity.
                        pending?.let {text->
                            if(pendingIdentity!=acceptedIdentity && submit(expected.pkg,text,System.currentTimeMillis()))acceptedIdentity=pendingIdentity
                            pending=null;pendingIdentity=null
                        }
                        continue
                    }
                    pending=null;pendingIdentity=null
                    if(clock()<nextOcrAt)continue
                    nextOcrAt=clock()+1_200
                    val checks=WalletOcrPolicy.FrameChecks(expected.pkg)
                    val text=recognize(expected,pixels,checks,snapshot)
                    currentCoroutineContext().ensureActive()
                    if(!expected.samePage(current()))return
                    previous=signature;failures=0
                    val decision=WalletOcrPolicy.inspectForWindow(expected.pkg,expected.activity,expected.nodeText,text,expected.opaqueNativeRoot,checks)
                    val accepted=decision.text
                    report("visual-recovery elapsedMs=${clock()-started} accepted=${accepted!=null} decision=${decision.evidence.verdict.name} reason=${decision.reason.name} reviewCount=${decision.evidence.reviewFields.size} chars=${text.length}")
                    // A transition can contain both outgoing rows and the
                    // incoming receipt. Probe once sooner, but only changed
                    // pixels are eligible for another independent model read.
                    if(!transitionProbeUsed && accepted==null && decision.reason in setOf(
                        kapi.core.auto.ReceiptEvidence.Reason.LOADING,
                        kapi.core.auto.ReceiptEvidence.Reason.MULTIPLE_PAYMENTS,
                        kapi.core.auto.ReceiptEvidence.Reason.AMOUNT_UNVERIFIED
                    ) && !kapi.core.auto.PaymentGate.authenticationPending(text)) {
                        transitionProbeUsed=true
                        nextOcrAt=started+500L
                        nextPause=maxOf(120L,nextOcrAt-clock())
                    }
                    if(accepted!=null) {
                        val identity=identity(accepted)
                        if(identity!=acceptedIdentity) {
                            if(submit(expected.pkg,accepted,System.currentTimeMillis()))acceptedIdentity=identity
                            else {pending=accepted;pendingIdentity=identity}
                        }
                    } else if(PaymentPageIdentity.isKnownNonDetail(text)) {
                        acceptedIdentity=null;ordinary(text)
                    }
                } finally {if(pixels!==original)pixels.recycle();original.recycle()}
            }
        } catch(e:CancellationException){throw e}
        catch(e:Exception){report("visual-recovery-failed error=${e.javaClass.simpleName}")}
    }
}
