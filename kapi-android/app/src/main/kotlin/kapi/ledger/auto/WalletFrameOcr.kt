package kapi.ledger.auto

import android.graphics.Bitmap
import android.os.SystemClock
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlinx.coroutines.*
import kapi.core.auto.WalletOcrPolicy

/** Reuse only pixel-identical, freshly captured wallet content. No receipt result,
 * draft, account or classification is cached. Every consumer still passes the
 * foreground/window, receipt, category and dedup gates in WalletOcrFallback.
 * One independent model job survives repaint cancellation; it owns its bitmap.
 */
internal class WalletFrameOcr(
    private val scope:CoroutineScope,
    private val recognize:suspend (Bitmap)->String = CommerceScreenReader::walletText,
    private val retain:(String,String)->Boolean = {pkg,text->WalletOcrPolicy.accepted(pkg,text)!=null},
    private val clock:()->Long = SystemClock::elapsedRealtime,
    private val report:(String)->Unit = {},
) {
    private data class Cached(val key:String,val text:String,val at:Long)
    private data class Pending(val key:String,val result:Deferred<String>)
    private sealed interface Choice {
        data class Hit(val text:String):Choice
        data class Wait(val result:Deferred<String>,val created:Boolean):Choice
        data object Direct:Choice
    }
    private val guard=Any()
    private var epoch=0L
    private var cached:Cached?=null
    private var pending:Pending?=null

    suspend fun read(pkg:String,frame:Bitmap):String {
        require(pkg in WalletOcrPolicy.packages)
        var owned:Bitmap?=null
        try {
            val started=clock()
            val key=withContext(Dispatchers.Default) {
                // The caller may cancel/recycle its frame while the shared model is
                // finishing. Its worker must own an independent software bitmap.
                owned=requireNotNull(frame.copy(Bitmap.Config.ARGB_8888,false))
                "$pkg/${fingerprint(requireNotNull(owned))}"
            }
            currentCoroutineContext().ensureActive()
            val choice=synchronized(guard) {
                val saved=cached?.takeIf {it.key==key && clock()-it.at in 0..2_000}
                val running=pending
                when {
                    saved!=null -> Choice.Hit(saved.text)
                    running?.key==key -> Choice.Wait(running.result,false)
                    running!=null -> Choice.Direct // never queue/retain another old frame
                    else -> {
                        val pixels=requireNotNull(owned);owned=null
                        val visitEpoch=epoch
                        val task=scope.async(start=CoroutineStart.LAZY) {
                            val text=recognize(pixels)
                            currentCoroutineContext().ensureActive()
                            if(retain(pkg,text)) synchronized(guard) {
                                if(epoch==visitEpoch)cached=Cached(key,text,clock())
                            }
                            text
                        }
                        pending=Pending(key,task)
                        task.invokeOnCompletion {
                            // Completion follows non-cancellable ML image reads.
                            // It also runs if cancellation happened before LAZY start.
                            pixels.recycle()
                            synchronized(guard) {if(pending?.result===task)pending=null}
                        }
                        Choice.Wait(task,true)
                    }
                }
            }
            report("frame-check elapsedMs=${clock()-started} reuse=${choice is Choice.Hit || choice is Choice.Wait && !choice.created}")
            return when(choice) {
                is Choice.Hit -> choice.text
                is Choice.Wait -> {choice.result.start();choice.result.await()}
                Choice.Direct -> {
                    owned?.recycle();owned=null
                    recognize(frame)
                }
            }
        } finally {owned?.recycle()}
    }
    fun clear() {
        val job=synchronized(guard) {epoch++;cached=null;pending?.result.also {pending=null}}
        job?.cancel()
    }
    internal fun fingerprint(bitmap:Bitmap):String {
        val digest=MessageDigest.getInstance("SHA-256")
        val top=(bitmap.height*.05).toInt();val end=(bitmap.height*.97).toInt().coerceAtLeast(top+1)
        digest.update(ByteBuffer.allocate(16).putInt(bitmap.width).putInt(bitmap.height).putInt(top).putInt(end).array())
        // Exact content pixels, not a thumbnail/perceptual hash. The excluded bars
        // are the same regions excluded by CommerceScreenReader.walletText.
        val height=minOf(32,end-top)
        val pixels=IntArray(bitmap.width*height)
        val bytes=ByteBuffer.allocate(pixels.size*4)
        var y=top
        while(y<end) {
            val rows=minOf(height,end-y);val length=bitmap.width*rows
            bitmap.getPixels(pixels,0,bitmap.width,0,y,bitmap.width,rows)
            bytes.clear();bytes.asIntBuffer().put(pixels,0,length)
            digest.update(bytes.array(),0,length*4);y+=rows
        }
        return digest.digest().joinToString("") {"%02x".format(it.toInt() and 255)}
    }
}
