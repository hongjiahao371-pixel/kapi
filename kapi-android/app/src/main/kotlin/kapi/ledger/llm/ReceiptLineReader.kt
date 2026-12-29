package kapi.ledger.llm

import ai.onnxruntime.*
import android.graphics.Bitmap
import java.nio.FloatBuffer
import java.nio.channels.FileChannel
import kapi.ledger.privacy.PrivacyAccess
import kotlin.math.roundToInt

/** Single PP-OCR recognition session with the alphabet of the selected model. The caller owns layout, lifetime and serialization. */
internal class ReceiptLineReader private constructor(private val env:OrtEnvironment, private val session:OrtSession) : AutoCloseable {
    private val alphabet=listOf("") + session.metadata.customMetadata.getValue("character").split('\n') + " "
    private val input=session.inputNames.single()
    data class Read(val text:String,val mean:Float,val weakest:Float)
    fun read(bitmap:Bitmap,line:OcrRecognizer.OcrLine,margin:Float=.12f):Read? {
        val h=line.bottom-line.top
        val w=line.right-line.left
        if(h !in 12..180 || w !in 20..2400 || w>h*28 || !PrivacyAccess.allowed)return null
        val pad=(h*margin).roundToInt()
        val left=(line.left-pad).coerceAtLeast(0)
        val right=(line.right+pad).coerceAtMost(bitmap.width)
        val top=(line.top-pad).coerceAtLeast(0)
        val bottom=(line.bottom+pad).coerceAtMost(bitmap.height)
        if(right<=left || bottom<=top)return null
        val width=((right-left)*48f/(bottom-top)).roundToInt().coerceIn(32,1280)
        val stride=((width+7)/8)*8
        val size=stride*48
        val data=FloatBuffer.allocate(3*size)
        val crop=Bitmap.createBitmap(bitmap,left,top,right-left,bottom-top)
        val colors=IntArray(width*48)
        try {
            val scaled=Bitmap.createScaledBitmap(crop,width,48,true)
            try {scaled.getPixels(colors,0,width,0,0,width,48)}
            finally {if(scaled!==crop && scaled!==bitmap)scaled.recycle()}
        } finally {if(crop!==bitmap)crop.recycle()}
        for(i in colors.indices) {
            val pixel=colors[i]
            val j=i/width*stride+i%width
            // The RapidOCR recognizer expects BGR, CHW normalized to [-1, 1].
            data.put(j,(pixel and 255)/127.5f-1)
            data.put(j+size,((pixel ushr 8) and 255)/127.5f-1)
            data.put(j+2*size,((pixel ushr 16) and 255)/127.5f-1)
        }
        OnnxTensor.createTensor(env,data,longArrayOf(1,3,48,stride.toLong())).use { tensor ->
            session.run(mapOf(input to tensor)).use { result ->
                val out=result[0] as OnnxTensor
                val cols=out.info.shape.last().toInt()
                check(cols==alphabet.size)
                val logits=out.floatBuffer
                val row=FloatArray(cols)
                val name=StringBuilder()
                var sum=0f;var low=1f;var count=0;var last=0
                while(logits.hasRemaining()) {
                    logits.get(row)
                    var best=0
                    for(i in 1 until cols)if(row[i]>row[best])best=i
                    if(best!=0 && best!=last) {
                        name.append(alphabet[best])
                        low=minOf(low,row[best]);sum+=row[best];count++
                    }
                    last=best
                }
                return if(count>0)Read(name.toString().trim(),sum/count,low) else null
            }
        }
    }
    override fun close()=session.close()
    companion object {
        fun open(tiny:Boolean=false)=openAsset(if(tiny)"tiny" else "small")
        fun openMedium()=openAsset("medium")

        private fun openAsset(name:String):ReceiptLineReader {
            val assets=checkNotNull(PrivacyAccess.receiptAssets())
            // Map the signed APK entry directly. No 77 MB byte[] or extracted model on disk.
            val model=assets.openFd("PP-OCRv6_rec_${name}.onnx").use { fd ->
                fd.createInputStream().use { stream ->
                    stream.channel.map(FileChannel.MapMode.READ_ONLY,fd.startOffset,fd.length)
                }
            }
            PrivacyAccess.requireConsent()
            val env=OrtEnvironment.getEnvironment()
            val session=OrtSession.SessionOptions().use {
                it.setIntraOpNumThreads(2);it.setInterOpNumThreads(1)
                it.setMemoryPatternOptimization(false)
                env.createSession(model,it)
            }
            return try {ReceiptLineReader(env,session)} catch(e:Throwable){session.close();throw e}
        }
    }
}
