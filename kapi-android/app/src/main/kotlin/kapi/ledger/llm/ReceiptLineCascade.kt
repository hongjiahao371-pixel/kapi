package kapi.ledger.llm

import android.graphics.Bitmap
import android.os.SystemClock
import kapi.ledger.diagnostics.DiagnosticLog
import kapi.ledger.llm.ReceiptLineReader.Read
import kapi.ledger.privacy.PrivacyAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * One session at a time, serialized by OcrRecognizer's engine lock. Tiny may
 * corroborate the unchanged first read. It never supplies a new name, amount,
 * time, status or payment method. Only unresolved merchant votes can enter the Medium path.
 */
internal class ReceiptLineCascade : AutoCloseable {
    private var reader:ReceiptLineReader?=null
    private var usingTiny=false
    private var tinyUnavailable=false
    private var started=0L
    private var tiny=0
    private var fast=0
    private var small=0
    private var medium=0
    private var mediumMs=0L
    private var mediumUnavailable=false

    private fun model(useTiny:Boolean):ReceiptLineReader {
        if(reader!=null && usingTiny!=useTiny)close()
        return reader ?: ReceiptLineReader.open(useTiny).also {
            usingTiny=useTiny
            reader=it
        }
    }

    fun prepareTiny() {
        if(reader==null && !tinyUnavailable && PrivacyAccess.allowed)model(true)
    }

    suspend fun read(bitmap:Bitmap, line:OcrRecognizer.OcrLine, margin:Float, original:String?):Read? {
        currentCoroutineContext().ensureActive()
        if(!PrivacyAccess.allowed)return null
        if(tiny+small==0)started=SystemClock.elapsedRealtime()
        // Once this frame needs small, reuse that session for all remaining crops.
        if(original!=null && small==0 && !tinyUnavailable) {
            tiny++
            val vote=try {
                model(true).read(bitmap,line,margin)
            } catch(e:CancellationException) {
                throw e
            } catch(_:Exception) {
                tinyUnavailable=true
                null
            } catch(_:LinkageError) {
                tinyUnavailable=true
                null
            }
            currentCoroutineContext().ensureActive()
            if(!PrivacyAccess.allowed)return null
            if(vote!=null && corroborates(original,vote)) {
                fast++
                return vote
            }
        }
        small++
        val result=model(false).read(bitmap,line,margin)
        currentCoroutineContext().ensureActive()
        return result?.takeIf {PrivacyAccess.allowed}
    }

    /** Called only after two Small readings on the same merchant line. No prewarming. */
    suspend fun merchantPair(bitmap:Bitmap,line:OcrRecognizer.OcrLine):Pair<Read,Read>? {
        currentCoroutineContext().ensureActive()
        if(small<2 || medium!=0 || mediumUnavailable || !PrivacyAccess.allowed)return null
        val start=SystemClock.elapsedRealtime()
        medium++
        return try {
            // Release Small before mapping Medium, and release Medium before returning.
            close()
            ReceiptLineReader.openMedium().use { model ->
                suspend fun vote(pad:Float):Read? {
                    currentCoroutineContext().ensureActive()
                    if(!PrivacyAccess.allowed || SystemClock.elapsedRealtime()-start>550L)return null
                    return model.read(bitmap,line,pad)
                }
                val a=vote(.12f) ?: return null
                val b=vote(.04f) ?: return null
                currentCoroutineContext().ensureActive()
                if(PrivacyAccess.allowed)a to b else null
            }
        } catch(e:CancellationException) {
            throw e
        } catch(_:LinkageError) {
            mediumUnavailable=true
            null
        } catch(_:Exception) {
            mediumUnavailable=true
            null
        } finally {
            mediumMs=SystemClock.elapsedRealtime()-start
        }
    }

    fun finishFrame() {
        if(tiny+small>0) {
            DiagnosticLog.d("OcrRecognizer","line-cascade tiny=$tiny fast=$fast small=$small medium=$medium mediumMs=$mediumMs elapsedMs=${SystemClock.elapsedRealtime()-started}")
            tiny=0
            fast=0
            small=0
            medium=0
            mediumMs=0
        }
    }

    override fun close() {
        val old=reader
        reader=null
        old?.close()
    }

    companion object {
        fun corroborates(original:String,vote:Read):Boolean =
            original.isNotBlank() && vote.text==original &&
                vote.mean in .985f..1f && vote.weakest in .94f..1f
    }
}
