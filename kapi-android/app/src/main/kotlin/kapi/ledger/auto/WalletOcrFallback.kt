package kapi.ledger.auto

import kapi.core.auto.WalletOcrBudget
import kapi.core.auto.WalletOcrPolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class WalletWindow(val pkg: String, val activity: String, val windowId: Int, val generation: Long, val nodeText: String, val preferScreenshot: Boolean = false, val opaqueNativeRoot:Boolean=false) {
    val waitForBody:Boolean get() = opaqueNativeRoot && nodeText.isBlank() &&
        pkg==kapi.core.auto.WechatPaymentResult.PACKAGE &&
        activity=="com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI"

    // A wallet may reuse one Activity/window for many bills. Exhausting the first
    // bill's attempts must not disable OCR on every subsequent bill in that window.
    val key: String by lazy { "$pkg/$windowId/$generation/$preferScreenshot/$activity/${kapi.core.auto.PaymentPageIdentity.key(nodeText,0)}" }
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
    private val recognizeFrame:(suspend (WalletWindow,android.graphics.Bitmap,WalletOcrPolicy.FrameChecks)->String)?=null,
    private val firstCapture:suspend (Int)->CommerceScreenReader.Capture = capture,
    private val onOrdinary: () -> Unit = {},
    private val onSubmitted:(WalletWindow,String)->Unit = {_,_->},
    private val alipayInitialCapture:(suspend (Int)->CommerceScreenReader.Capture)? = null,
    private val timeoutRetryCapture:(suspend (Int)->CommerceScreenReader.Capture)? = null,
    private val onEmptyBody:()->Unit = {},
) {
    fun finished(page:WalletWindow):Boolean = budget.retryAfter(page.key,clock(),loadingRecovery=true)==null

    private fun unreadable(expected: WalletWindow) {
        if (expected.samePage(current()) && (expected.preferScreenshot || WalletOcrPolicy.reviewableDetail(expected.pkg,expected.nodeText)))
            onUnreadable(expected)
    }
    suspend fun run(expected: WalletWindow, departingLauncher:Boolean=false) {
        try { runOcr(expected,departingLauncher) }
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

    private suspend fun reserve(expected:WalletWindow,loadingRecovery:Boolean,profileRetry:Boolean,bodyRetry:Boolean):Long? {
        var at=clock()
        if(budget.acquire(expected.key,at,loadingRecovery,profileRetry,bodyRetry))return at
        val wait=budget.retryAfter(expected.key,at,loadingRecovery,profileRetry,bodyRetry)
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
        return at.takeIf {budget.acquire(expected.key,it,loadingRecovery,profileRetry,bodyRetry)}
    }

    // Learn a stricter OEM interval once for this service. Never spend an
    // extra failed screenshot on every visit or across unrelated windows.
    @Volatile private var conservativeBodyInterval=false
    private suspend fun runOcr(expected: WalletWindow, departingLauncher:Boolean) {
        val visitStarted=clock()
        var previousOrdinary=false
        var previousLoading=false
        var initialCaptureTimedOut=false
        var lastTimeoutProbe=false
        var settleOnce=false
        var nextFrameAt=0L
        var profileRetry=false
        var allowEarlyProfile=android.os.Build.VERSION.SDK_INT>=34
        var attempt=-1
        var awaitingBody=false
        var fastBody=!conservativeBodyInterval && expected.waitForBody && expected.pkg==kapi.core.auto.WechatPaymentResult.PACKAGE &&
            android.os.Build.VERSION.SDK_INT>=34
        var bodyRetry=false
        while(++attempt<5) {
            // Early frames may contain only the wallet's loading spinner. Keep
            // the normal second attempt, then only explicitly loading frames may
            // continue. Slow cold WebViews can finish after the first three probes.
            // This is bounded to 5.5 seconds plus one OCR, never an idle-page poller.
            val readyAt=listOf(0L,600L,1_400L,3_000L,5_500L)[attempt]
            val target=if(nextFrameAt!=0L) nextFrameAt else visitStarted+readyAt
            nextFrameAt=0L
            // A click on the opaque WeChat feed can precede its new window by
            // ~100 ms. Let it replace the outgoing page before reserving the
            // global capture slot. Reused windows still get their normal read.
            pause(if(attempt==0 && !awaitingBody) {
                when {
                    // An opaque merchant applet animates its tabs and receipt together.
                    // Avoid committing the first scaled title before the window settles.
                    expected.pkg==kapi.core.auto.WechatPaymentResult.PACKAGE && expected.opaqueNativeRoot &&
                        expected.nodeText.isBlank() && expected.activity=="com.tencent.mm.plugin.appbrand.ui.AppBrandPluginUI" -> 320L
                    departingLauncher && expected.pkg==kapi.core.auto.WechatPaymentResult.PACKAGE &&
                        expected.activity==WalletOcrPolicy.OPAQUE_NATIVE_RECOVERY && expected.opaqueNativeRoot -> 190L
                    else -> 80L
                }
            } else maxOf(80L,target-clock()))
            if (!stillEligible(expected)) return
            reserve(expected,loadingRecovery=attempt>=3,profileRetry=profileRetry,bodyRetry=bodyRetry) ?: run {unreadable(expected);return}
            val started = clock()
            report("capture-start window=${expected.windowId} generation=${expected.generation}")
            // The compositor can lose a later callback even after returning the
            // first frame. Bound each Alipay window read, including loading retries.
            // Keep the older display-capture path and all visit limits intact.
            val frame = when {
                attempt==0 && !awaitingBody && expected.pkg==kapi.core.auto.AlipayPaymentResult.PACKAGE &&
                    alipayInitialCapture!=null -> alipayInitialCapture.invoke(expected.windowId)
                (attempt==0 && !awaitingBody) || lastTimeoutProbe -> firstCapture(expected.windowId)
                (alipayInitialCapture!=null || (attempt==1 && initialCaptureTimedOut)) &&
                    expected.pkg==kapi.core.auto.AlipayPaymentResult.PACKAGE &&
                    timeoutRetryCapture!=null -> timeoutRetryCapture.invoke(expected.windowId)
                else -> capture(expected.windowId)
            }
            report("capture-finished elapsedMs=${clock()-started} success=${frame.bitmap!=null}")
            val bitmap = frame.bitmap
            if (bitmap == null) {
                report("capture-failed error=${frame.error}")
                // If both callbacks timed out without returning pixels, the window
                // compositor may still be settling. Use the remaining normal slot
                // once, with the short timeout and the same foreground/page guard.
                // Never extend the budget for a protected window or a denied read.
                if (attempt == 0) {
                    initialCaptureTimedOut = frame.error == CommerceScreenReader.CAPTURE_TIMEOUT
                    if(initialCaptureTimedOut && expected.pkg==kapi.core.auto.AlipayPaymentResult.PACKAGE &&
                        alipayInitialCapture!=null) nextFrameAt=started+500L
                }
                if (attempt == 1 && (initialCaptureTimedOut ||
                    (alipayInitialCapture!=null && expected.pkg==kapi.core.auto.AlipayPaymentResult.PACKAGE)) &&
                    frame.error == CommerceScreenReader.CAPTURE_TIMEOUT && clock()-visitStarted < 4500L &&
                    stillEligible(expected)) {
                    lastTimeoutProbe=true
                    nextFrameAt=clock()+250L
                    report("timeout-recheck generation=${expected.generation}")
                    continue
                }
                // Some OEMs require longer between window reads. Use the
                // remaining normal slot at a conservative interval, once.
                if(bodyRetry && frame.error==android.accessibilityservice.AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                    bodyRetry=false
                    fastBody=false
                    conservativeBodyInterval=true
                    if(clock()-visitStarted<5500 && budget.deferEmpty(expected.key,rapid=true)) {
                        nextFrameAt=started+550L
                        attempt--
                        continue
                    }
                    budget.stop(expected.key)
                    return
                }
                if(profileRetry && frame.error==android.accessibilityservice.AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                    profileRetry=false
                    allowEarlyProfile=false
                    if(attempt<2) {
                        nextFrameAt=started+550L
                        continue
                    }
                }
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
                continue
            }
            initialCaptureTimedOut=false
            val checks=WalletOcrPolicy.FrameChecks(expected.pkg)
            val text = try {
                currentCoroutineContext().ensureActive()
                if (!expected.samePage(current())) return
                val state=WalletBodyProbe.inspect(expected,bitmap,attempt==0)
                if(state==WalletBodyProbe.BANNER) {
                    val elapsed=clock()-visitStarted
                    report("banner-wait elapsedMs=$elapsed")
                    if(lastTimeoutProbe || elapsed>=5500 || !budget.deferObscured(expected.key)) {
                        budget.stop(expected.key)
                        return
                    }
                    // Discard everything, including a previous list vote. Never infer
                    // a missing title from another frame, a prior visit or the banner.
                    previousOrdinary=false
                    previousLoading=false
                    awaitingBody=true
                    profileRetry=false
                    bodyRetry=false
                    nextFrameAt=started+500L
                    attempt--
                    continue
                }
                bodyRetry=false
                if(state!=WalletBodyProbe.READY) {
                    val elapsed=clock()-visitStarted
                    val kind=if (state==WalletBodyProbe.EMPTY) "EMPTY" else "COVERED"
                    report("body-wait elapsedMs=$elapsed reason=$kind")
                    if(lastTimeoutProbe || elapsed>=5500 || !budget.deferEmpty(expected.key,rapid=fastBody)) {
                        budget.stop(expected.key)
                        return
                    }
                    if(!awaitingBody && expected.waitForBody && state==WalletBodyProbe.EMPTY)onEmptyBody()
                    awaitingBody=true
                    // The probe can only defer work. Use the fast same-window
                    // interval from the first confirmed blank frame.
                    bodyRetry=fastBody
                    nextFrameAt=started+if(bodyRetry) kapi.core.auto.WalletOcrBudget.BODY_INTERVAL_MS else 500L
                    attempt--
                    continue
                }
                report("body-ready elapsedMs=${clock()-visitStarted}")
                recognizeFrame?.invoke(expected,bitmap,checks) ?: recognize(bitmap)
            } finally { bitmap.recycle() }
            currentCoroutineContext().ensureActive()
            if (!stillEligible(expected)) return
            val decision=WalletOcrPolicy.inspectForWindow(expected.pkg,expected.activity,expected.nodeText,text,expected.opaqueNativeRoot,checks)
            val accepted = decision.text
            val loading=accepted==null && (WalletOcrPolicy.loadingFrame(text) ||
                (expected.waitForBody && decision.reason==kapi.core.auto.ReceiptEvidence.Reason.LOADING &&
                    "加载中" in text && !kapi.core.auto.PaymentGate.authenticationPending(text)))
            val partial=accepted==null && attempt<2 && WalletOcrPolicy.partialMerchantPage(
                expected.pkg,expected.activity,expected.opaqueNativeRoot,text,decision.reason)
            val headerRecovery=attempt==1 && expected.opaqueNativeRoot &&
                (WalletOcrPolicy.sparseHeaderFrame(text) || partial)
            report("local-ocr elapsedMs=${clock()-started} accepted=${accepted != null} decision=${decision.evidence.verdict.name} reason=${decision.reason.name} reviewCount=${decision.evidence.reviewFields.size} loading=$loading headerRecovery=$headerRecovery chars=${text.length} attempt=${attempt+1} activity=${expected.activity} nodeChars=${expected.nodeText.length} opaque=${expected.opaqueNativeRoot}")
            if (accepted != null) {
                budget.stop(expected.key)
                if(submit(expected.pkg, accepted, System.currentTimeMillis()))onSubmitted(expected,accepted)
                return
            }
            if (lastTimeoutProbe) {
                budget.stop(expected.key)
                if (!loading && !kapi.core.auto.PaymentPageIdentity.isKnownNonDetail(text)) unreadable(expected)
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
            // A WeChat merchant title may precede the receipt by a few frames.
            // Bring the existing third probe forward; never grant a new attempt.
            val earlyHeader=headerRecovery && expected.pkg==kapi.core.auto.WechatPaymentResult.PACKAGE
            // Move existing window reads only. Do not extend the budget,
            // combine fields or apply shortened spacing to unrelated pages.
            profileRetry=allowEarlyProfile && partial && expected.nodeText.isBlank()
            if(profileRetry) {
                nextFrameAt=started+WalletOcrBudget.PROFILE_INTERVAL_MS
            } else if(transition || earlyHeader || (expected.opaqueNativeRoot && loading && (attempt<3 || expected.waitForBody))) {
                nextFrameAt=started+500L
            }
            if(expected.waitForBody && loading && clock()-visitStarted>=5500) {
                budget.stop(expected.key)
                return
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

// A blank WeChat WebView often has only a close button and a centered spinner.
// Ignore system chrome and the spinner. Any legible detail outside that box
// releases the gate. This check can defer work, never authorize a receipt.
internal object WalletBodyProbe {
    const val READY=0
    const val EMPTY=1
    const val COVERED=2
    const val BANNER=3
    suspend fun empty(frame:android.graphics.Bitmap):Boolean = state(frame)!=READY
    suspend fun inspect(page:WalletWindow,frame:android.graphics.Bitmap,first:Boolean=true):Int {
        if(page.pkg!=kapi.core.auto.WechatPaymentResult.PACKAGE &&
            page.pkg!=kapi.core.auto.AlipayPaymentResult.PACKAGE)return READY
        return state(frame,first && page.waitForBody)
    }
    // A floating card over the app bar has two inset vertical edges, a top
    // and a bottom edge. Check the shape, never the contents. A normal full-width
    // app bar, the status pill and a receipt panel continuing below it are exempt.
    private fun headerCovered(rgb:IntArray):Boolean {
        fun tone(x:Int,y:Int)=android.graphics.Color.green(rgb[y*144+x])
        fun band(y:Int):Int {
            val points=IntArray(9){tone(28+it*11,y)}
            points.sort()
            return points[4]
        }
        // A system activity can expand down from a small pill. The wide
        // card can extend below the title and cover the merchant, while the
        // collapsed pill never reaches these rows. Defer only: do not cut or
        // splice any part of a receipt. Check both shapes on the same frame.
        fun darkBand(y:Int,from:Int,to:Int):Boolean {
            var dark=0
            for (x in from..to) if (tone(x,y)<80) dark++
            return dark*4 >= (to-from+1)*3
        }
        fun lightSide(from:Int)= (from..from+11).count { x -> tone(x,24)>140 } >= 6
        if (band(15)>140 && lightSide(31) && lightSide(101) &&
            darkBand(21,54,89) && darkBand(28,54,89) && darkBand(34,54,89) &&
            !darkBand(42,54,89)) return true
        if (band(14)>140 && (69..83 step 3).any {band(it)>140} && darkBand(22,21,122) &&
            darkBand(40,21,122) && darkBand(55,21,122)) {
            val edges=(24..54 step 5).count { y ->
                tone(1,y)>140 && tone(142,y)>140 && tone(10,y)<80 && tone(133,y)<80
            }
            if (edges>=5) return true
        }
        for(edge in 4..13) {
            var run=0
            var sign=0
            for(y in 13..44) {
                val left=tone(edge+2,y)-tone(edge-3,y)
                val right=tone(141-edge,y)-tone(146-edge,y)
                val s=when {
                    left>=13 && right>=13 -> 1
                    left<=-13 && right<=-13 -> -1
                    else -> 0
                }
                run=if(s==0)0 else if(s==sign)run+1 else 1
                sign=s
                if(run>=8 && y-run+1<=26 && y in 26..35) {
                    val inside=band(y-3)
                    if((inside-band(15))*s>=8 && (38..49 step 2).any { (inside-band(it))*s>=8 })return true
                }
            }
        }
        return false
    }

    suspend fun state(frame:android.graphics.Bitmap,checkBody:Boolean=true):Int {
        if(frame.width<320 || frame.height<frame.width)return READY
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val small=android.graphics.Bitmap.createScaledBitmap(frame,144,288,true)
            try {
                val pixels=if(small.config==android.graphics.Bitmap.Config.HARDWARE)
                    small.copy(android.graphics.Bitmap.Config.ARGB_8888,false) ?: return@withContext READY else small
                try {
                    val rgb=IntArray(144*288)
                    pixels.getPixels(rgb,0,144,0,0,144,288)
                    if(headerCovered(rgb))return@withContext BANNER
                    if(!checkBody)return@withContext READY
                    // Some builds paint a translucent loading HUD *over* the
                    // receipt before the final layout. Two sustained, symmetric
                    // edges distinguish that HUD from a price or a line of text.
                    fun green(x:Int,y:Int)=android.graphics.Color.green(rgb[y*144+x])
                    var covered=false
                    edges@ for(half in 17..34) {
                        val left=72-half
                        val right=71+half
                        var rows=0
                        for(y in 102..177) {
                            val l=green(left+2,y)
                            val r=green(right-2,y)
                            if(kotlin.math.abs(l-r)<20 && green(left-2,y)-l>30 && green(right+2,y)-r>30) {
                                if(++rows>=19){covered=true;break@edges}
                            }
                        }
                    }
                    var detail=0
                    for(y in 38..264) for(x in 5..138) {
                        if(y in 94..185 && x in 34..109)continue
                        val i=y*144+x
                        val value=android.graphics.Color.green(rgb[i])
                        if(kotlin.math.abs(value-android.graphics.Color.green(rgb[i-1]))>26 ||
                            kotlin.math.abs(value-android.graphics.Color.green(rgb[i-144]))>26)
                            if(++detail>=12)return@withContext if(covered) COVERED else READY
                    }
                    EMPTY
                } finally {if(pixels!==small)pixels.recycle()}
            } finally {small.recycle()}
        }
    }
}
