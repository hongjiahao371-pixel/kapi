package kapi.ledger.auto

import kapi.core.auto.WalletOcrBudget
import kapi.core.auto.WalletOcrPolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class WalletWindow(val pkg: String, val activity: String, val windowId: Int, val generation: Long, val nodeText: String, val preferScreenshot: Boolean = false, val opaqueNativeRoot:Boolean=false) {
    // A wallet may reuse one Activity/window for many bills. Exhausting the first
    // bill's attempts must not disable OCR on every subsequent bill in that window.
    val key: String get() = "$pkg/$windowId/$generation/$preferScreenshot/$activity/${kapi.core.auto.PaymentPageIdentity.key(nodeText,0)}"
    fun samePage(other: WalletWindow?) = other != null && pkg == other.pkg && windowId == other.windowId && generation == other.generation && activity == other.activity && nodeText == other.nodeText && preferScreenshot == other.preferScreenshot && opaqueNativeRoot==other.opaqueNativeRoot
}

/** Shared by production service and device tests; captures never go to a cloud client. */
internal class WalletOcrFallback(
    private val current: () -> WalletWindow?,
    private val capture: suspend (Int) -> CommerceScreenReader.Capture,
    private val submit: (String, String, Long) -> Boolean,
    private val report: (String) -> Unit,
    private val budget: WalletOcrBudget = WalletOcrBudget(),
    private val clock: () -> Long = android.os.SystemClock::elapsedRealtime,
    private val recognize: suspend (android.graphics.Bitmap) -> String = CommerceScreenReader::walletText,
    private val onUnreadable: (WalletWindow) -> Unit = {},
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val recognizeFrame:(suspend (WalletWindow,android.graphics.Bitmap)->String)?=null,
    private val firstCapture:suspend (Int)->CommerceScreenReader.Capture = capture,
    private val onOrdinary: () -> Unit = {},
    private val onSubmitted:(WalletWindow,String)->Unit = {_,_->},
) {
    fun finished(page:WalletWindow):Boolean = budget.retryAfter(page.key,clock(),loadingRecovery=true)==null

    private fun unreadable(expected: WalletWindow) {
        if (expected.samePage(current()) && (expected.preferScreenshot || WalletOcrPolicy.reviewableDetail(expected.pkg,expected.nodeText)))
            onUnreadable(expected)
    }
    suspend fun run(expected: WalletWindow) {
        try { runOcr(expected) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) {
            report("local-ocr-failed error=${e.javaClass.simpleName} stack=" +
                e.stackTrace.take(14).joinToString(" | "))
            unreadable(expected)
        }
    }

    private fun stillEligible(expected:WalletWindow):Boolean {
        val active=current()
        return expected.samePage(active) && WalletOcrPolicy.candidate(expected.pkg,expected.activity,active!!.nodeText,expected.preferScreenshot)
    }

    private suspend fun reserve(expected:WalletWindow,loadingRecovery:Boolean=false):Long? {
        var at=clock()
        if(budget.acquire(expected.key,at,loadingRecovery))return at
        val wait=budget.retryAfter(expected.key,at,loadingRecovery)
        if(wait==null) {
            report("local-ocr-skipped reason=page-attempt-budget window=${expected.windowId} generation=${expected.generation}")
            return null
        }
        report("local-ocr-deferred waitMs=$wait window=${expected.windowId} generation=${expected.generation}")
        // No repeated screenshots while rate-limited. Navigation cancels this suspension,
        // and a still-foreground receipt resumes even if Android emits no further event.
        pause(wait.coerceAtLeast(1))
        currentCoroutineContext().ensureActive()
        if(!stillEligible(expected))return null
        at=clock()
        return at.takeIf {budget.acquire(expected.key,it,loadingRecovery)}
    }

    private suspend fun runOcr(expected: WalletWindow) {
        val visitStarted=clock()
        var previousOrdinary=false
        var previousLoading=false
        var settleOnce=false
        var nextFrameAt=0L
        repeat(5) { attempt ->
            // Early frames may contain only the wallet's loading spinner. Keep
            // the normal second attempt, then only explicitly loading frames may
            // continue. Slow cold WebViews can finish after the first three probes.
            // This is bounded to 5.5 seconds plus one OCR, never an idle-page poller.
            val readyAt=listOf(0L,600L,1_400L,3_000L,5_500L)[attempt]
            val target=if(nextFrameAt!=0L) nextFrameAt else visitStarted+readyAt
            nextFrameAt=0L
            pause(if(attempt==0)80L else maxOf(80L,target-clock()))
            if (!stillEligible(expected)) return
            reserve(expected,loadingRecovery=attempt>=3) ?: run {unreadable(expected);return}
            val started = clock()
            report("capture-start window=${expected.windowId} generation=${expected.generation}")
            val frame = if(attempt==0)firstCapture(expected.windowId) else capture(expected.windowId)
            report("capture-finished elapsedMs=${clock()-started} success=${frame.bitmap!=null}")
            val bitmap = frame.bitmap
            if (bitmap == null) {
                report("capture-failed error=${frame.error}")
                // Cashier protection, a short API interval and a transient compositor
                // failure get only the existing second attempt through the same API.
                val retryable = frame.error == CommerceScreenReader.CAPTURE_TIMEOUT ||
                    frame.error == android.accessibilityservice.AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT ||
                    frame.error == android.accessibilityservice.AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW ||
                    frame.error == android.accessibilityservice.AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR
                if (!retryable || attempt>=1) {
                    budget.stop(expected.key)
                    unreadable(expected)
                    return
                }
                // The single terminal fallback below owns recovery after the
                // bounded retry. Calling it here as well dispatches recovery twice.
                return@repeat
            }
            val text = try {
                currentCoroutineContext().ensureActive()
                if (!expected.samePage(current())) return
                recognizeFrame?.invoke(expected,bitmap) ?: recognize(bitmap)
            } finally { bitmap.recycle() }
            currentCoroutineContext().ensureActive()
            if (!stillEligible(expected)) return
            val decision=WalletOcrPolicy.inspectForWindow(expected.pkg,expected.activity,expected.nodeText,text,expected.opaqueNativeRoot)
            val accepted = decision.text
            val loading=WalletOcrPolicy.loadingFrame(text)
            val headerRecovery=attempt==1 && expected.opaqueNativeRoot && WalletOcrPolicy.sparseHeaderFrame(text)
            report("local-ocr elapsedMs=${clock()-started} accepted=${accepted != null} decision=${decision.evidence.verdict.name} reason=${decision.reason.name} reviewCount=${decision.evidence.reviewFields.size} loading=$loading headerRecovery=$headerRecovery chars=${text.length} attempt=${attempt+1} activity=${expected.activity} nodeChars=${expected.nodeText.length} opaque=${expected.opaqueNativeRoot}")
            if (accepted != null) {
                budget.stop(expected.key)
                if(submit(expected.pkg, accepted, System.currentTimeMillis()))onSubmitted(expected,accepted)
                return
            }
            // The outgoing statement may still be visible during navigation.
            // Require two independent reads of a list within this same window.
            val ordinary = !loading && kapi.core.auto.PaymentPageIdentity.isKnownNonDetail(text)
            if (ordinary && previousOrdinary) {
                budget.stop(expected.key)
                onOrdinary()
                return
            }
            previousOrdinary = ordinary
            // An opaque WebView can paint the previous list and the new title
            // together. Discard this frame entirely. After a known loading frame
            // allow one fresh read, never a merge or a relaxed receipt decision.
            val transition=expected.opaqueNativeRoot && previousLoading && !settleOnce &&
                attempt in 1..2 && !loading && decision.reason in setOf(
                    kapi.core.auto.ReceiptEvidence.Reason.LOADING,
                    kapi.core.auto.ReceiptEvidence.Reason.AMOUNT_UNVERIFIED,
                    kapi.core.auto.ReceiptEvidence.Reason.MULTIPLE_PAYMENTS
                ) && !kapi.core.auto.PaymentGate.authenticationPending(text)
            previousLoading=loading
            if(transition)settleOnce=true
            if(transition || (expected.opaqueNativeRoot && loading && attempt<3)) {
                nextFrameAt=started+500L
            }
            if(attempt>=1 && !loading && !headerRecovery && !transition) {
                budget.stop(expected.key)
                unreadable(expected)
                return
            }
        }
        budget.stop(expected.key)
        unreadable(expected)
    }
}
