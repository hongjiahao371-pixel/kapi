package kapi.ledger.auto

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kapi.ledger.llm.OcrRecognizer
import kotlin.coroutines.resume

/** In-memory local OCR. Wallet fallback uses the target window to exclude overlays. */
internal object CommerceScreenReader {
    const val CAPTURE_TIMEOUT = -3
    const val SENSITIVE_INPUT = -4
    /** A public accessibility password attribute is sufficient to refuse a frame.
     * Do not rely exclusively on the OEM compositor redacting protected layers. */
    internal fun containsPassword(root:android.view.accessibility.AccessibilityNodeInfo?):Boolean {
        if(root==null)return false
        val stack=java.util.ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>();stack.add(root)
        var visited=0
        while(stack.isNotEmpty() && visited++<900) {
            val node=stack.removeLast()
            if(node.isPassword && (node.isVisibleToUser || node.isFocused))return true
            for(i in 0 until node.childCount)node.getChild(i)?.let(stack::addLast)
        }
        return false
    }
    data class Capture(val bitmap: Bitmap? = null, val error: Int? = null)
    private fun captureAllowed(service: AccessibilityService): Boolean =
        (service as? KapiAccessibilityService)?.mayTakeAutomaticScreenshot() == true

    // One stalled initial window callback should not consume the full slow-device retry.
    internal const val FIRST_WINDOW_TIMEOUT_MS = 650L
    // Window only. One bounded retry still waits for the global capture slot.
    internal const val ALIPAY_FIRST_WINDOW_MS = 450L
    suspend fun windowFrame(service: AccessibilityService, window: Int, timeoutMs:Long=3_000L): Capture {
        if (!captureAllowed(service)) return Capture(error = -31)
        if (Build.VERSION.SDK_INT < 30) return Capture(error = -30)
        val start=SystemClock.elapsedRealtime()
        val root=service.windows.firstOrNull {it.id==window}?.root ?: service.rootInActiveWindow
        if(containsPassword(root))return Capture(error=SENSITIVE_INPUT)
        var delivered:Capture?=null
        return try {
            // The framework deadline must not include the serial reader queue.
            // Only the completion flag crosses the dispatcher boundary. Until
            // the caller resumes this function owns any delivered pixels.
            var requestedAt=0L
            var callbackAt=0L
            var completedAt=0L
            val complete=withContext(Dispatchers.IO) {
                requestedAt=SystemClock.elapsedRealtime()
                withTimeoutOrNull(timeoutMs) {
                    delivered=suspendCancellableCoroutine<Capture> { continuation ->
                        val callback = object : AccessibilityService.TakeScreenshotCallback {
                            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                                callbackAt=SystemClock.elapsedRealtime()
                                val buffer = result.hardwareBuffer
                                if (!continuation.isActive) { buffer.close(); return }
                                val bitmap = try { Bitmap.wrapHardwareBuffer(buffer, result.colorSpace) }
                                    finally { buffer.close() }
                                if (continuation.isActive && captureAllowed(service)) continuation.resume(Capture(bitmap), onCancellation = { _, value, _ -> value.bitmap?.recycle() }) else { bitmap?.recycle(); if (continuation.isActive) continuation.resume(Capture(error = -31)) }
                            }
                            override fun onFailure(errorCode: Int) {
                                callbackAt=SystemClock.elapsedRealtime()
                                if (continuation.isActive) continuation.resume(Capture(error = errorCode))
                            }
                        }
                        try {
                            if (!captureAllowed(service)) {
                                continuation.resume(Capture(error = -31))
                                return@suspendCancellableCoroutine
                            }
                            if (Build.VERSION.SDK_INT >= 34) service.takeScreenshotOfWindow(window, Dispatchers.IO.asExecutor(), callback)
                            else service.takeScreenshot(Display.DEFAULT_DISPLAY, Dispatchers.IO.asExecutor(), callback)
                        } catch (_: SecurityException) {
                            if (continuation.isActive) continuation.resume(Capture(error = -1))
                        } catch (_: IllegalStateException) {
                            if (continuation.isActive) continuation.resume(Capture(error = -2))
                        }
                    }
                    true
                }.also { completedAt=SystemClock.elapsedRealtime() }
            }
            val callbackMs=if(complete==true && callbackAt>0L) callbackAt-requestedAt else -1L
            kapi.ledger.diagnostics.DiagnosticLog.d("WalletOcr",
                "window-frame preflightMs=${requestedAt-start} callbackMs=$callbackMs " +
                "waitMs=${completedAt-requestedAt} resumeMs=${SystemClock.elapsedRealtime()-completedAt}")
            if(complete==true) requireNotNull(delivered).also {delivered=null}
            else Capture(error = CAPTURE_TIMEOUT)
        } finally {
            // Timeout can also win as the coroutine returns a delivered frame.
            delivered?.bitmap?.recycle()
        }
    }

    suspend fun walletText(bitmap: Bitmap): String = walletText(bitmap,null)

    suspend fun walletText(bitmap:Bitmap,checks:kapi.core.auto.WalletOcrPolicy.FrameChecks?):String {
        val pixels = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
        return try {
            // Scope disagreement to this bitmap only, across all resolutions and fallbacks.
            val frame=kapi.ledger.llm.MerchantRetry.Frame()
            var disputed=false
            fun carry(text:String)=kapi.core.auto.MerchantConsensus.carryReview(text,disputed)
            fun rows(result:OcrRecognizer.OcrText):String {
                disputed=disputed || result.merchantDisputed
                val raw=result.copy(lines = result.lines.filter {
                    it.top >= bitmap.height * .05 && it.bottom <= bitmap.height * .97
                }).rowText()
                val normalized=kapi.core.llm.ReceiptOcrScript.normalize(raw)
                if(raw!=normalized)kapi.ledger.diagnostics.DiagnosticLog.d("WalletOcr","script-normalized changedChars=${raw.zip(normalized).count {it.first!=it.second}}")
                return carry(normalized)
            }
            // A fallback may ask for the compact resolution again to verify a status.
            // Keep only this frame's text and reapply any disagreement from later passes.
            var compact:String?=null
            suspend fun compactRead():String {
                compact?.let { return carry(it) }
                val text=try { rows(OcrRecognizer.recognizeReceiptBitmap(pixels,1920,frame)) }
                    catch(e:OcrRecognizer.OcrFailed) { if(e.noText) "" else throw e }
                compact=text
                return text
            }
            // Status bar and bottom gesture bar cannot become payment amounts or names.
            // Try the lighter pass only on high-resolution WeChat frames. A
            // complete provider ID, exact time, method, amount and clean verdict
            // are all mandatory. Otherwise retain the full existing path.
            if(checks?.pkg==kapi.core.auto.WechatPaymentResult.PACKAGE && pixels.height>2400 &&
                pixels.width>=1080 && pixels.height<=pixels.width*2.4) {
                val quick=compactRead()
                // The outer reader still requires two independent negative frames.
                if(kapi.core.auto.WalletOcrPolicy.isClearWechatStatement(checks.pkg,quick))return quick
                if(WalletReadPass.isClearRefund(quick,checks))return quick
                val receipt=checks.acceptedText(quick)
                if(receipt!=null) {
                    val proof=checks.evidence(receipt)
                    if(proof.strictDetailProof && !proof.requiresReview && proof.time?.precision=="SECOND" &&
                        proof.time?.source in setOf("PAYMENT","REFUND") && proof.identity!=null &&
                        !kapi.core.auto.WalletOcrPolicy.shortWechatNumber(proof.identity?.provider) &&
                        proof.fact(kapi.core.auto.ReceiptEvidence.Field.ACCOUNT).confidence==kapi.core.auto.ReceiptEvidence.Confidence.VERIFIED &&
                        proof.fact(kapi.core.auto.ReceiptEvidence.Field.PAID_AMOUNT).confidence==kapi.core.auto.ReceiptEvidence.Confidence.VERIFIED) {
                        val source=when {
                            WalletReadPass.needsOriginalCells(proof) -> {
                                kapi.ledger.diagnostics.DiagnosticLog.d("WalletOcr","stage=RECHECK_CELLS")
                                null
                            }
                            proof.merchantProof?.retry!=true -> "VERIFIED_DETAIL"
                            WalletReadPass.corroboratedDetail(proof) -> "CORROBORATED_DETAIL"
                            WalletReadPass.onlyOrderReference(proof) -> "ORDER_REFERENCE_ONLY"
                            else -> null
                        }
                        if(source!=null) {
                            kapi.ledger.diagnostics.DiagnosticLog.d("WalletOcr","source=$source")
                            return quick
                        }
                    }
                }
            }
            val first=try {
                rows(OcrRecognizer.recognizeReceiptBitmap(pixels,frame=frame))
            }
                catch(e:OcrRecognizer.OcrFailed) {if(e.noText)return "" else throw e}
            val longest=maxOf(pixels.width,pixels.height)
            val edge=if(checks!=null && longest>2400)kapi.core.auto.WalletOcrPolicy.alternateEdge(first,checks) else null
            if(edge!=null && checks!=null) {
                val alternate=try {rows(OcrRecognizer.recognizeReceiptBitmap(pixels,edge,frame))}
                    catch(e:OcrRecognizer.OcrFailed) {""}
                kapi.core.auto.WalletOcrPolicy.shopRead(first,alternate,checks)?.let {return carry(it)}
                if(edge==3200 && checks.acceptedText(first)!=null)return carry(first)
            }
            if(longest>2400 && checks!=null && WalletReadPass.unclearPayment(first,checks)) {
                val full=try { rows(OcrRecognizer.recognizeReceiptBitmap(pixels,3200,frame)) }
                    catch(e:OcrRecognizer.OcrFailed) { return carry(first) }
                return if(WalletReadPass.verifiedPaymentRead(first,full,checks)) carry(full) else carry(first)
            }
            if(compact!=null && checks!=null && WalletReadPass.keepDisputedDetail(first,checks)) {
                kapi.ledger.diagnostics.DiagnosticLog.d("WalletOcr","source=RETAIN_DISPUTE")
                return first
            }
            val retryMerchant=checks?.evidence(first)?.merchantProof?.retry==true
            if((longest>2400 || retryMerchant && longest>=1600) && kapi.core.auto.WalletOcrPolicy.needsSharperRead(first,checks)) {
                if(checks!=null && kapi.core.auto.WalletOcrPolicy.retryStatus(checks,first)) {
                    val alternate=compactRead()
                    if(kapi.core.auto.WalletOcrPolicy.verifiedStatusRead(checks,first,alternate))return alternate
                }
                val high=try {rows(OcrRecognizer.recognizeReceiptBitmap(pixels,if(longest>2400)3200 else longest*4/5,frame))}
                    catch(e:OcrRecognizer.OcrFailed) {return carry(first)}
                carry(kapi.core.auto.WalletOcrPolicy.clearerRead(first,high,checks))
            } else carry(first)
        } finally { if (pixels !== bitmap) pixels.recycle() }
    }
    suspend fun frame(service: AccessibilityService): Bitmap? {
        if(Build.VERSION.SDK_INT < 30 || !captureAllowed(service)) return null
        return withTimeoutOrNull(3_000) {
            suspendCancellableCoroutine<Bitmap?> { continuation ->
                if (!captureAllowed(service)) {
                    continuation.resume(null)
                    return@suspendCancellableCoroutine
                }
                service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor,
                    object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                            val buffer=result.hardwareBuffer
                            // Bitmap retains the buffer; static-page checks avoid a full CPU readback.
                            val frame=try { Bitmap.wrapHardwareBuffer(buffer,result.colorSpace) }
                                finally { buffer.close() }
                            if(continuation.isActive && captureAllowed(service)) continuation.resume(frame)
                            else { frame?.recycle(); if(continuation.isActive) continuation.resume(null) }
                        }
                        override fun onFailure(errorCode:Int) { if(continuation.isActive) continuation.resume(null) }
                    })
            }
        }
    }
    fun signature(bitmap:Bitmap):Int {
        val top=(bitmap.height/10).coerceAtMost(bitmap.height-1)
        val height=(bitmap.height-top-bitmap.height/16).coerceAtLeast(1)
        // Crop + resize in a single render, avoiding a full-size intermediate GPU surface.
        val matrix=android.graphics.Matrix().apply { setScale(64f/bitmap.width,128f/height) }
        val scaled=Bitmap.createBitmap(bitmap,0,top,bitmap.width,height,matrix,true)
        val small=if(scaled.config==Bitmap.Config.HARDWARE) scaled.copy(Bitmap.Config.ARGB_8888,false) else scaled
        return try {
            val pixels=IntArray(64*128);small.getPixels(pixels,0,64,0,0,64,128)
            pixels.fold(1) { hash,pixel -> 31*hash + ((pixel ushr 20 and 0xf) shl 8) + ((pixel ushr 12 and 0xf) shl 4) + (pixel ushr 4 and 0xf) }
        } finally {
            if(small!==scaled) small.recycle()
            if(scaled!==bitmap) scaled.recycle()
        }
    }
    suspend fun text(bitmap:Bitmap):String {
        // Full-resolution software pixels are needed only for OCR and numeric badge refinement.
        val pixels=if(bitmap.config==Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888,false) else bitmap
        return try { OcrRecognizer.recognizeBitmap(pixels,3200,refineNumbers=true).rowText() }
            finally { if(pixels!==bitmap) pixels.recycle() }
    }
}
