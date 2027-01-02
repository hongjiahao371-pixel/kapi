package kapi.ledger.llm

import android.content.Context
import kapi.core.llm.ReceiptFieldConsensus
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kapi.ledger.diagnostics.DiagnosticLog as Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognizer
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * 端侧截图文字识别（OCR）。2026-10-04 加，动机是用户那句
 * "端侧的截图识别……也不一定非得云端"。
 *
 * 选型是 **ML Kit 文字识别中文 bundled 变体**：
 *  - 模型（约 20MB）直接打进 APK，**运行时不联网、不依赖 Play 服务**——
 *    国内 ROM（realme/OPPO 这两台都没有可用的 GMS）也能跑，这正是选它
 *    而不是 Play Services 变体的原因；
 *  - 识别质量对账单这种"大字号+高对比"的截图绰绰有余，识别出的全文交给
 *    [kapi.core.llm.LocalTextParser]——它本来就是在无障碍读屏的账单全文上
 *    长大的，字段（金额/方向/商户/时间）和截图页完全同源。
 *
 * 云端大模型（[LlmClient]）没有被替代，而是**降级为兜底**：端侧读不出
 * 可用金额、或置信度太低时才走云端（见 AddTransactionScreen 的识别链）。
 * 日常高频路径零流量、零费用、零等待。
 */
object OcrRecognizer {

    private const val TAG = "OcrRecognizer"

    /** 长边压到这个值再喂模型：ML Kit 对超大图会自己缩，但先缩好省内存也省时间。 */
    private const val MAX_EDGE = 1600

    // Serialize model work and reuse engines across refinements / nearby screenshots.
    // Close after a short idle interval; no screenshot or recognized text is cached.
    private val engineLock=Mutex()
    private val engineScope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
    @Volatile private var chineseEngine:TextRecognizer?=null
    private var latinEngine:TextRecognizer?=null
    private var idleClose:Job?=null
    internal const val ENGINE_IDLE_MS=15_000L
    private suspend fun <T> withEngine(block:suspend ()->T):T=engineLock.withLock {
        kapi.ledger.privacy.PrivacyAccess.initializeOcr()
        idleClose?.cancel()
        try {block()} finally {
            idleClose=engineScope.launch {
                delay(ENGINE_IDLE_MS)
                engineLock.withLock {closeEngines()}
            }
        }
    }
    // Overlap cold model loading with the first eligible wallet window. A tiny
    // generated white image is the only input. Never queue behind a real read.
    internal suspend fun prepareWalletEngine() {
        if (chineseEngine!=null || engineLock.isLocked || !kapi.ledger.privacy.PrivacyAccess.allowed) return
        withContext(Dispatchers.IO) {
            withEngine {
                if (chineseEngine!=null) return@withEngine
                val blank=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888)
                try {
                    blank.eraseColor(android.graphics.Color.WHITE)
                    val engine=TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                    chineseEngine=engine
                    engine.process(InputImage.fromBitmap(blank,0)).awaitImageRead()
                } finally {blank.recycle()}
            }
        }
    }

    // Accessed under engineLock only. A missing ABI/model falls back to the existing reader.
    private var lineReader:ReceiptLineCascade?=null
    private var unavailable=false
    // A blank WeChat WebView leaves one probe interval to load Tiny. Never
    // displace a warm Small model, request another frame or retain a second model.
    internal suspend fun prepareLineReader() {
        if(engineLock.isLocked || !kapi.ledger.privacy.PrivacyAccess.allowed)return
        try {
            withEngine {
                if(!unavailable && lineReader==null && kapi.ledger.privacy.PrivacyAccess.allowed)
                    lineReader=ReceiptLineCascade().also { it.prepareTiny() }
            }
        } catch(e:CancellationException) {throw e}
        catch(_:LinkageError) { /* Optional. A real read still has its normal fallback. */ }
        catch(_:Exception) { /* Retry on the first eligible crop. */ }
    }
    private suspend fun secondReader(bitmap:Bitmap,ocr:OcrText,frame:MerchantRetry.Frame):OcrText {
        if(unavailable || !kapi.ledger.privacy.PrivacyAccess.allowed)return ocr
        return try {
            WalletLineRefinement.refine(bitmap,ocr,frame) {
                lineReader ?: ReceiptLineCascade().also {lineReader=it}
            }
        } catch(e:CancellationException){throw e}
        catch(e:LinkageError){unavailable=true;ocr}
        catch(e:Exception){Log.w(TAG,"本地复核跳过 "+e.javaClass.simpleName);ocr}
        finally {lineReader?.finishFrame()}
    }
    private fun closeEngines() {
        try {lineReader?.close()} catch(_:Exception){} finally {lineReader=null}
        chineseEngine?.close();latinEngine?.close()
        chineseEngine=null;latinEngine=null
    }
    internal suspend fun releaseIdleEngines()=engineLock.withLock {
        idleClose?.cancel();idleClose=null;closeEngines()
    }
    fun releaseOnMemoryPressure() {engineScope.launch {releaseIdleEngines()} }
    // ML Kit owns the bitmap until its task completes, even when its caller cancels.
    // Wait for that completion before allowing a crop to be recycled or an engine closed.
    private suspend fun Task<Text>.awaitImageRead():Text {
        val result=withContext(NonCancellable) {await()}
        currentCoroutineContext().ensureActive()
        return result
    }

    class OcrFailed(msg: String, cause: Throwable? = null, val noText: Boolean = false) : Exception(msg, cause)

    /** Bounds always refer to the input bitmap, even when the model reads a scaled copy. */
    data class OcrLine(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int)
    private fun cellText(read:Text,target:OcrLine,left:Int,top:Int,factor:Int):String {
        val lines=read.textBlocks.flatMap {it.lines}.mapNotNull {line->line.boundingBox?.let {b->
            kapi.core.llm.ScreenshotBillParser.Line(line.text,left+b.left/factor,top+b.top/factor,
                left+b.right/factor,top+b.bottom/factor)}}
        return kapi.core.llm.ScreenshotBillParser.cellText(lines,
            kapi.core.llm.ScreenshotBillParser.Line(target.text,target.left,target.top,target.right,target.bottom))
    }
    data class OcrText(val text: String, val blockCount: Int, val lines: List<OcrLine> = emptyList(), val merchantDisputed:Boolean=false) {
        fun holdingCandidates() = kapi.core.investment.HoldingScreenshotParser.parse(rowText().ifBlank { text },
            lines.map { kapi.core.investment.HoldingScreenshotParser.Line(it.text,it.left,it.top,it.right,it.bottom) })
        /** 按可见行拼接左右字段，避免 OCR 把整列标签与整列金额分开。 */
        fun rowText(): String {
            val rows = mutableListOf<MutableList<OcrLine>>()
            for (line in lines.sortedWith(compareBy<OcrLine> { (it.top+it.bottom)/2 }.thenBy { it.left })) {
                val row = rows.lastOrNull()
                val center = (line.top+line.bottom)/2
                val anchor = row?.firstOrNull()
                if (anchor != null && kotlin.math.abs(center-(anchor.top+anchor.bottom)/2) <=
                    maxOf(line.bottom-line.top,anchor.bottom-anchor.top)/2) row += line
                else rows += mutableListOf(line)
            }
            val body=rows.joinToString("\n") { row -> row.sortedBy { it.left }.joinToString(" ") { it.text } }
            return if(merchantDisputed && body.isNotEmpty()) body+"\n"+kapi.core.auto.MerchantConsensus.OCR_REVIEW else body
        }
    }

    /** 识别一张截图，返回按版面拼好的全文。 */
    suspend fun recognize(context: Context, uri: Uri, maxEdge: Int = MAX_EDGE): OcrText = withContext(Dispatchers.IO) {
        val bitmap = decodeScaled(context, uri, maxEdge)
        try { recognizeBitmap(bitmap, maxEdge) } finally { bitmap.recycle() }
    }

    data class BillResult(val ocr: OcrText, val parsed: kapi.core.llm.LocalTextParser.LocalParseResult?)

    data class HoldingResult(val ocr:OcrText,val candidates:List<kapi.core.investment.HoldingScreenshotParser.Candidate>) {
        val text get()=ocr.text
        fun rowText()=ocr.rowText()+"\n\n端侧多遍核对名称：\n"+candidates.joinToString("\n") {it.name}
        fun holdingCandidates()=candidates
    }
    /** Investment screenshots need small names and separate amount/profit columns at readable resolution. */
    suspend fun recognizeHoldings(context:Context,uri:Uri):HoldingResult = withContext(Dispatchers.IO) {
        val started=android.os.SystemClock.elapsedRealtime()
        fun finish(ocr:OcrText,candidates:List<kapi.core.investment.HoldingScreenshotParser.Candidate>,stage:String):HoldingResult {
            Log.i(TAG,"holding_ocr stage=$stage blocks=${ocr.blockCount} lines=${ocr.lines.size} chars=${ocr.text.length} candidates=${candidates.size} elapsed_ms=${android.os.SystemClock.elapsedRealtime()-started}")
            return HoldingResult(ocr,candidates)
        }
        val bounds=BitmapFactory.Options().apply {inJustDecodeBounds=true}
        openStream(context.contentResolver,uri).use {BitmapFactory.decodeStream(it,null,bounds)}
        Log.i(TAG,"holding_ocr stage=decode width=${bounds.outWidth} height=${bounds.outHeight}")
        if(bounds.outHeight>2400 && bounds.outHeight>bounds.outWidth*3.3) {
            val ocr=recognizeLongBill(context,uri,true)
            return@withContext finish(ocr,ocr.holdingCandidates(),"long_image")
        }
        val first=try {recognize(context,uri)} catch(e:CancellationException){throw e} catch(_:OcrFailed){null}
        val bitmap=decodeScaled(context,uri,2400)
        try {
            val clearer=try {refineReverseRepoFields(bitmap,refineBrokerFields(bitmap,refineHoldingFields(bitmap,recognizeReadable(bitmap))))} catch(e:CancellationException){throw e}
                catch(_:OcrFailed){return@withContext first?.let {finish(it,it.holdingCandidates(),"first_pass_fallback")} ?: throw OcrFailed("截图文字不清楚，请换清晰截图")}
            // Never splice amounts or shares from different reads. Choose one complete interpretation.
            val best=if(first==null || holdingQuality(clearer)>=holdingQuality(first)) clearer else first
            val chosen=best.holdingCandidates()
            if(chosen.isEmpty())return@withContext finish(best,chosen,"no_candidates")
            val old=first?.let {runCatching {it.holdingCandidates()}.getOrDefault(emptyList())}.orEmpty()
            val high=clearer.holdingCandidates();val cropped=readHoldingListNames(bitmap,clearer)
            val matcher=try {kapi.core.investment.FundNameMatcher(kapi.ledger.investment.FundCatalogRepository.load(context).entries)}
                catch(e:CancellationException){throw e} catch(_:Exception){null}
            val candidates=chosen.mapIndexed {i,p ->
                fun same(list:List<kapi.core.investment.HoldingScreenshotParser.Candidate>)=list.size==chosen.size && list[i].marketValueMinor==p.marketValueMinor && list[i].holdingProfitMinor==p.holdingProfitMinor
                val variants=(listOf(p.name)+if(same(old)) listOf(old[i].name) else emptyList())+
                    (if(same(high)) listOf(high[i].name) else emptyList())+(if(same(high) && cropped.size==high.size) listOfNotNull(cropped[i]) else emptyList())
                // Catalog ranks OCR readings, never substitutes a guessed canonical name or code here.
                val name=if(p.market!="FUND") p.name else variants.distinct().maxByOrNull {matcher?.match(it,p.code)?.choices?.firstOrNull()?.score ?: 0} ?: p.name
                p.copy(name=name,warnings=(p.warnings+(if(variants.distinct().size>1) listOf("名称已多遍端侧重读，请对照截图核对") else emptyList())).distinct())
            }
            finish(best,candidates,if(best===clearer) "refined" else "first_pass")
        } finally {bitmap.recycle()}
    }

    private fun holdingQuality(ocr:OcrText):Int = runCatching {
        val repos=kapi.core.investment.ReverseRepoParser.parse(ocr.lines.map {kapi.core.investment.HoldingScreenshotParser.Line(it.text,it.left,it.top,it.right,it.bottom)})
        if(repos.isNotEmpty())return@runCatching repos.sumOf {40+(if(it.principalMinor!=null)20 else 0)+(if(it.ratePercent!=null)20 else 0)+(if(it.interestMinor!=null)20 else 0)}
        ocr.holdingCandidates().sumOf {p -> 40+
            (if(p.code!=null)20 else 0)+(if(p.quantity!=null)20 else 0)+
            (if(p.costMinor!=null)20 else 0)+(if(p.marketValueMinor!=null)20 else 0)+
            (if(p.holdingProfitMinor!=null)20 else 0)-(if(p.warnings.any {it.contains("不一致") || it.contains("冲突")})80 else 0)}
    }.getOrDefault(-1)

    /** Two bounded Chinese cell reads recover a small repo header and relative
     * dates. Monetary digits are retained from the original coherent table pass. */
    private suspend fun refineReverseRepoFields(bitmap:Bitmap,ocr:OcrText):OcrText {
        fun compact(s:String)=java.text.Normalizer.normalize(s,java.text.Normalizer.Form.NFKC).replace(Regex("\\s+"),"")
        if(!ocr.lines.any {compact(it.text).contains("逆回购")})return ocr
        val profit=ocr.lines.firstOrNull {compact(it.text).contains("到期收益")} ?: return ocr
        val available=ocr.lines.firstOrNull {compact(it.text).contains("可用/可取") && kotlin.math.abs(it.top-profit.top)<maxOf(it.bottom-it.top,profit.bottom-profit.top)} ?: return ocr
        val products=ocr.lines.filter {it.top>profit.bottom && Regex("[沪深滬]市\\s*\\d{1,3}\\s*[天无夭]期").containsMatchIn(it.text)}
        if(products.isEmpty())return ocr
        suspend fun read(left:Int,top:Int,right:Int,bottom:Int,factor:Int):List<OcrLine> {
            if(right<=left || bottom<=top)return emptyList()
            val cell=Bitmap.createBitmap(bitmap,left,top,right-left,bottom-top)
            val zoom=Bitmap.createScaledBitmap(cell,cell.width*factor,cell.height*factor,true)
            return try {recognizeBitmap(zoom,4000).lines.map {it.copy(left=left+it.left/factor,right=left+it.right/factor,top=top+it.top/factor,bottom=top+it.bottom/factor)}}
                finally{zoom.recycle();cell.recycle()}
        }
        val additions=mutableListOf<OcrLine>()
        if(ocr.lines.none {Regex("(?:本金|本全)/利率").containsMatchIn(compact(it.text))}) {
            val height=maxOf(profit.bottom-profit.top,available.bottom-available.top)
            additions+=read(0,(profit.top-height).coerceAtLeast(0),bitmap.width,(profit.bottom+height).coerceAtMost(bitmap.height),2)
                .filter {Regex("(?:本金|本全)/利率").containsMatchIn(compact(it.text))}
        }
        val height=products.maxOf {it.bottom-it.top}
        additions+=read((available.left-height).coerceAtLeast(0),profit.bottom,
            (available.right+height/2).coerceAtMost(bitmap.width),
            (products.last().bottom+height*3).coerceAtMost(bitmap.height),3)
            .filter {compact(it.text) in setOf("今天","明天","后天")}
        return ocr.copy(lines=(ocr.lines+additions).distinctBy {listOf(compact(it.text),it.top/8,it.left/8)})
    }

    /** Broker tables use one coherent Latin numeric pass plus Chinese name cells at identical geometry. */
    private suspend fun refineBrokerFields(bitmap:Bitmap,ocr:OcrText):OcrText {
        val header=ocr.lines.firstOrNull {it.text.replace(" ","").contains("持仓/可用")} ?: return ocr
        if(ocr.lines.none {it.text.replace(" ","").contains("成本/现价")})return ocr
        val top=(header.top-12).coerceAtLeast(0)
        val bottom=ocr.lines.filter {it.top>header.bottom && it.text.contains("查看已")}.minOfOrNull {it.top} ?: bitmap.height
        if(bottom<=top)return ocr
        val crop=Bitmap.createBitmap(bitmap,0,top,bitmap.width,bottom-top)
        val number=Regex("[+-]?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,8})?")
        val numeric=try {withEngine {
            val engine=latinEngine ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also {latinEngine=it}
            val read=engine.process(InputImage.fromBitmap(crop,0)).awaitImageRead()
            read.textBlocks.flatMap {it.lines}.flatMap {it.elements}.mapNotNull {element ->
                val text=element.text.replace('−','-').replace('，',',')
                val box=element.boundingBox ?: return@mapNotNull null
                if(!number.matches(text))null else OcrLine(text,box.left,box.top+top,box.right,box.bottom+top)
            }
        }} finally {crop.recycle()}
        val chinese=ocr.lines.filterNot {it.top>header.bottom && it.top<bottom && number.matches(it.text.replace('−','-'))}.toMutableList()
        val names=chinese.filter {it.top>header.bottom && it.top<bottom && it.left<bitmap.width*0.3 && it.text.any {ch->ch in '\u4e00'..'\u9fff'}}.take(20)
        for(line in names) {
            val left=(line.left-10).coerceAtLeast(0);val right=(line.right+10).coerceAtMost(bitmap.width)
            val upper=(line.top-10).coerceAtLeast(0);val lower=(line.bottom+10).coerceAtMost(bitmap.height)
            val cell=Bitmap.createBitmap(bitmap,left,upper,right-left,lower-upper)
            val zoom=Bitmap.createScaledBitmap(cell,cell.width*3,cell.height*3,true)
            try {
                val text=recognizeBitmap(zoom,2400).text.replace(Regex("\\s+"),"").trimStart('|')
                if(text.length in 3..80 && text.any {it in '\u4e00'..'\u9fff'} && text.none(Char::isDigit)) {
                    val index=chinese.indexOf(line);if(index>=0)chinese[index]=line.copy(text=text)
                }
            } finally {zoom.recycle();cell.recycle()}
        }
        return ocr.copy(lines=chinese+numeric)
    }

    /** Re-read only damaged labelled cells; numbers are read from the same cell, never inferred. */
    private suspend fun refineHoldingFields(bitmap:Bitmap,ocr:OcrText):OcrText {
        val labels=listOf("持有份额","持仓份额","持有份数","持仓成本","持有成本","成本金额","成本单价","成本净值","持仓市值","持有金额","持有收益","浮动盈亏")
        val value=Regex("[¥￥]?\\s*[+-]?[0-9,]+(?:\\.[0-9]+)?\\s*(?:元|份)?")
        val lines=ocr.lines.map {line ->
            val label=labels.firstOrNull {line.text.replace('額','额').startsWith(it)}
            if(label==null || !line.text.any(Char::isDigit) || value.matches(line.text.replace('額','额').removePrefix(label).trim().trimStart(':','：'))) line else {
                val left=(line.left-8).coerceAtLeast(0);val top=(line.top-8).coerceAtLeast(0)
                val right=(line.right+8).coerceAtMost(bitmap.width);val bottom=(line.bottom+8).coerceAtMost(bitmap.height)
                val crop=Bitmap.createBitmap(bitmap,left,top,right-left,bottom-top);val zoom=Bitmap.createScaledBitmap(crop,crop.width*2,crop.height*2,true)
                try {
                    val text=try {recognizeBitmap(zoom,2400).rowText().replace('\n',' ').replace('額','额').trim()}
                        catch(e:CancellationException){throw e} catch(_:OcrFailed){null}
                    if(text!=null && text.startsWith(label) && value.matches(text.removePrefix(label).trim().trimStart(':','：'))) line.copy(text=text) else line
                } finally {zoom.recycle();crop.recycle()}
            }
        }
        return ocr.copy(lines=lines)
    }

    /** Crop the name column per holding so Chinese OCR cannot fuse adjacent numeric columns. */
    private suspend fun readHoldingListNames(bitmap:Bitmap,ocr:OcrText):List<String?> {
        val header=ocr.lines.firstOrNull {it.text.replace(" ","").contains("/昨日收益")} ?: return emptyList()
        val profit=ocr.lines.firstOrNull {it.text.replace(" ","").contains("持有收益/率")} ?: return emptyList()
        val values=ocr.lines.filter {it.top>header.bottom && it.left>=header.left && it.right<profit.left && Regex("\\d+(?:\\.\\d{1,2})?").matches(it.text.trim())}.sortedBy {(it.top+it.bottom)/2}
        val out=mutableListOf<String?>()
        for(v in values) {
            val names=ocr.lines.filter {it.right<header.left && kotlin.math.abs((it.top+it.bottom-v.top-v.bottom)/2)<=(v.bottom-v.top)*3 && it.top>=v.top-(v.bottom-v.top) && it.text.any {ch->ch in '\u4e00'..'\u9fff'}}.sortedBy{it.top}
            if(names.isEmpty() || kotlin.math.abs((names.first().top+names.first().bottom-v.top-v.bottom)/2)>maxOf(names.first().bottom-names.first().top,v.bottom-v.top))continue
            val left=(names.minOf{it.left}-8).coerceAtLeast(0);val right=(header.left-8).coerceAtMost(bitmap.width)
            val top=(names.minOf{it.top}-8).coerceAtLeast(0);val bottom=(names.maxOf{it.bottom}+8).coerceAtMost(bitmap.height)
            if(right<=left || bottom<=top){out+=null;continue}
            val crop=Bitmap.createBitmap(bitmap,left,top,right-left,bottom-top);val zoom=Bitmap.createScaledBitmap(crop,crop.width*2,crop.height*2,true)
            try {
                val text=try {recognizeBitmap(zoom,2400).text.replace(Regex("\\s+"),"").trimStart('|')} catch(e:CancellationException){throw e} catch(_:OcrFailed){null}
                out+=text?.takeIf {it.length in 4..100 && it.count {ch->ch in '\u4e00'..'\u9fff'}>=4}
            } finally {zoom.recycle();crop.recycle()}
            if(out.size>=20)break
        }
        return out
    }

    private fun billResult(ocr: OcrText): BillResult {
        val rows = kapi.core.llm.ScreenshotBillParser.rows(ocr.lines.map {
            kapi.core.llm.ScreenshotBillParser.Line(it.text,it.left,it.top,it.right,it.bottom)
        },ocr.text)
        // Return the same normalized text that was parsed, so account/category/time use consistent evidence.
        val text=if(ocr.merchantDisputed)rows+"\n"+kapi.core.auto.MerchantConsensus.OCR_REVIEW else rows
        val ordered=OcrText(text,ocr.blockCount,merchantDisputed=ocr.merchantDisputed)
        val result = kapi.core.llm.ScreenshotBillParser.parse(text)
        kapi.ledger.diagnostics.DiagnosticLog.page(TAG, "用户主动截图", text)
        Log.i(TAG, "账单解析：金额=${result?.best?.isUsable==true}，商户=${!result?.merchant.isNullOrBlank()}，方向=${result?.direction}，置信度=${result?.confidence}")
        return BillResult(ordered,result)
    }

    /** Adaptive clarity pass; long screenshots are tiled to preserve readable character sizes. */
    suspend fun recognizeBill(context: Context, uri: Uri): BillResult = withContext(Dispatchers.IO) {
        val bounds=BitmapFactory.Options().apply {inJustDecodeBounds=true}
        openStream(context.contentResolver,uri).use {BitmapFactory.decodeStream(it,null,bounds)}
        if(bounds.outHeight>2400 && bounds.outHeight>bounds.outWidth*3.3) {
            return@withContext billResult(recognizeLongBill(context,uri))
        }
        // Keep original screenshot pixels for field crops. Decoding at the first
        // model's edge used to irreversibly discard detail before re-reading it.
        val bitmap=decodeScaled(context,uri,3200)
        try {
            val frame=MerchantRetry.Frame()
            val first=billResult(recognizeReceiptBitmap(bitmap,frame=frame))
            if(!kapi.core.llm.ScreenshotBillParser.needsRefinement(first.parsed,first.ocr.text) ||
                maxOf(bitmap.width,bitmap.height)<=2400)return@withContext first
            val high=try {billResult(recognizeReceiptBitmap(bitmap,3200,frame))}
                catch(e:CancellationException){throw e} catch(_:OcrFailed){return@withContext first}
            // Never select a nicer-looking second pass with different money,
            // direction, currency or transaction identity.
            val chosen=if(kapi.core.llm.ScreenshotBillParser.clearerRead(first.ocr.text,high.ocr.text)==high.ocr.text)high else first
            if(!chosen.ocr.merchantDisputed && (first.ocr.merchantDisputed || high.ocr.merchantDisputed))
                chosen.copy(ocr=chosen.ocr.copy(merchantDisputed=true,
                    text=chosen.ocr.text+"\n"+kapi.core.auto.MerchantConsensus.OCR_REVIEW))
            else chosen
        } finally {bitmap.recycle()}
    }

    /** Shared pixel/field path for selected screenshots and automatic captures. */
    internal suspend fun recognizeReceiptBitmap(bitmap:Bitmap,maxEdge:Int=2400,frame:MerchantRetry.Frame=MerchantRetry.Frame()):OcrText =
        recognizeReadable(bitmap,refineBillNames=true,maxEdge=maxEdge,refineReceiptFields=true,frame=frame)

    /** Normalize mostly-dark backgrounds, magnify small text, then restore original coordinates. */
    private suspend fun recognizeReadable(bitmap: Bitmap,refineBillNames:Boolean=false,maxEdge:Int=2400,refineReceiptFields:Boolean=false,frame:MerchantRetry.Frame?=null):OcrText {
        var dark=0
        for(y in 0..6)for(x in 0..6) {
            val pixel=bitmap.getPixel((bitmap.width-1)*x/6,(bitmap.height-1)*y/6)
            if((android.graphics.Color.red(pixel)*299+android.graphics.Color.green(pixel)*587+android.graphics.Color.blue(pixel)*114)/1000<100)dark++
        }
        val light=if(dark>=34) {
            val out=Bitmap.createBitmap(bitmap.width,bitmap.height,Bitmap.Config.ARGB_8888)
            val paint=android.graphics.Paint().apply {colorFilter=android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix(floatArrayOf(
                -1f,0f,0f,0f,255f,0f,-1f,0f,0f,255f,0f,0f,-1f,0f,255f,0f,0f,0f,1f,0f)))}
            android.graphics.Canvas(out).drawBitmap(bitmap,0f,0f,paint);out
        } else bitmap
        try {
            suspend fun read(pixels:Bitmap):OcrText {
                val full=recognizeBitmap(pixels,maxEdge,refineNumbers=refineReceiptFields,refineBillNames=refineBillNames)
                return if(refineReceiptFields) {
                    val cells=refineWalletFields(pixels,full)
                    withContext(Dispatchers.Default) {withEngine {secondReader(pixels,cells,requireNotNull(frame))}}
                } else full
            }
            val ratio=if(light.width<700)minOf(2f,maxEdge.toFloat()/maxOf(light.width,light.height)) else 1f
            if(ratio<=1f)return read(light)
            // Upscaling is not monotonically better: it can turn a thin '=' into
            // '-'. Keep a complete native-size receipt, and magnify only a weak
            // reading. Never splice numerical fields from conflicting passes.
            val native=if(refineReceiptFields)try {read(light)} catch(e:OcrFailed){null} else null
            if(native!=null && kapi.core.auto.WalletOcrPolicy.packages.any {pkg->
                    kapi.core.auto.ReceiptEvidence.evaluate(pkg,native.rowText()).verdict==kapi.core.auto.ReceiptEvidence.Verdict.READY})return native
            val zoom=Bitmap.createScaledBitmap(light,(light.width*ratio).toInt(),(light.height*ratio).toInt(),true)
            try {
                val ocr=read(zoom)
                val restored=ocr.copy(lines=ocr.lines.map {line -> line.copy(left=(line.left/ratio).toInt(),top=(line.top/ratio).toInt(),
                    right=(line.right/ratio).toInt(),bottom=(line.bottom/ratio).toInt())})
                if(native==null)return restored
                val best=if(kapi.core.llm.ScreenshotBillParser.clearerRead(native.rowText(),restored.rowText())==restored.rowText())restored else native
                return best.copy(merchantDisputed=native.merchantDisputed || restored.merchantDisputed)
            } finally {if(zoom!==light)zoom.recycle()}
        } finally {if(light!==bitmap)light.recycle()}
    }

    private suspend fun recognizeLongBill(context: Context, uri: Uri,holdingFields:Boolean=false): OcrText {
        val bitmap=decodeScaled(context,uri,9600)
        try {
            val width=minOf(bitmap.width,1200)
            val height=(bitmap.height.toLong()*width/bitmap.width).toInt().coerceAtLeast(1)
            val scaled=if(width!=bitmap.width)Bitmap.createScaledBitmap(bitmap,width,height,true) else bitmap
            try {
                val all=mutableListOf<OcrLine>();var blocks=0;var start=0
                // At most eight bounded tiles. Coordinates are restored to one image before row alignment.
                repeat(8) {
                    if(start>=scaled.height)return@repeat
                    val end=minOf(start+1600,scaled.height)
                    val crop=Bitmap.createBitmap(scaled,0,start,scaled.width,end-start)
                    try {
                        val ocr=try {recognizeReadable(crop,refineBillNames=!holdingFields).let {if(holdingFields) refineHoldingFields(crop,it) else it}} catch(e:OcrFailed){null}
                        if(ocr!=null) {
                            blocks+=ocr.blockCount
                            for(line in ocr.lines) {
                                // Overlap lets the next tile read lines touching this tile's bottom boundary.
                                if(end<scaled.height && line.bottom>end-start-80)continue
                                val restored=line.copy(top=line.top+start,bottom=line.bottom+start)
                                if(all.none {
                                    val overlap=minOf(it.right,restored.right)-maxOf(it.left,restored.left)
                                    kotlin.math.abs(it.top-restored.top)<maxOf(8,it.bottom-it.top)/2 &&
                                        overlap*2>=minOf(it.right-it.left,restored.right-restored.left)
                                })all+=restored
                            }
                        }
                    } finally {if(crop!==scaled)crop.recycle()}
                    if(end==scaled.height)start=scaled.height else start=end-160
                }
                if(all.isEmpty())throw OcrFailed("这张长图里没认出文字，请选择更清晰的截图")
                return OcrText(all.joinToString("\n"){it.text},blocks,all)
            } finally {if(scaled!==bitmap)scaled.recycle()}
        } finally {bitmap.recycle()}
    }

    /** 自动账单回退仅在内存中识别；调用方负责原始截图生命周期。 */
    suspend fun recognizeBitmap(bitmap: Bitmap, maxEdge: Int = MAX_EDGE, refineNumbers:Boolean=false,refineBillNames:Boolean=false): OcrText = withContext(Dispatchers.IO) { withEngine {
        val edge = maxOf(bitmap.width,bitmap.height)
        val scaled = if (edge > maxEdge) {
            val ratio = maxEdge.toFloat()/edge
            Bitmap.createScaledBitmap(bitmap,(bitmap.width*ratio).toInt().coerceAtLeast(1),
                (bitmap.height*ratio).toInt().coerceAtLeast(1),true)
        } else bitmap
        val image = InputImage.fromBitmap(scaled, 0)
        val recognizer = chineseEngine ?: TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()).also {chineseEngine=it}
        try {
            val visionText: Text = recognizer.process(image).awaitImageRead()
            val text = visionText.text
            if (text.isBlank()) {
                throw OcrFailed("这张图里没认出文字", noText = true)
            }
            Log.i(TAG, "端侧 OCR 完成：${bitmap.width}x${bitmap.height}，${text.length} 字")
            var lines = visionText.textBlocks.flatMap { it.lines }.mapNotNull { line ->
                line.boundingBox?.let { b -> OcrLine(line.text,b.left,b.top,b.right,b.bottom) }
            }
            if(scaled!==bitmap) {
                val x=bitmap.width.toFloat()/scaled.width;val y=bitmap.height.toFloat()/scaled.height
                lines=lines.map {it.copy(left=(it.left*x).toInt(),top=(it.top*y).toInt(),
                    right=(it.right*x).toInt(),bottom=(it.bottom*y).toInt())}
            }
            // Geometry is in original pixels before any local crop. Enlarging a
            // crop from the downscaled frame cannot recover discarded strokes.
            if(refineNumbers) lines=lines.map { line ->
                if(!line.text.contains("京东自营旗舰店")) line else {
                    // The red 自营 badge can be fused into the shop name by Chinese OCR.
                    // Remove only the visually red badge; do not guess which leading Chinese chars to drop.
                    val y=((line.top+line.bottom)/2).coerceIn(0,bitmap.height-1)
                    var badgeEnd=-1
                    for(x in line.left.coerceAtLeast(0) until minOf(line.right,bitmap.width/3)) {
                        val pixel=bitmap.getPixel(x,y);val red=android.graphics.Color.red(pixel)
                        if(red>170 && red>android.graphics.Color.green(pixel)*1.4 && red>android.graphics.Color.blue(pixel)*1.4) badgeEnd=x
                    }
                    val left=badgeEnd+12
                    if(badgeEnd<0 || left>=line.right-100) line else {
                        val top=(line.top-12).coerceAtLeast(0);val bottom=(line.bottom+12).coerceAtMost(bitmap.height)
                        val crop=Bitmap.createBitmap(bitmap,left,top,line.right.coerceAtMost(bitmap.width)-left,bottom-top)
                        val zoom=Bitmap.createScaledBitmap(crop,crop.width*3,crop.height*3,true)
                        try {
                            val shop=recognizer.process(InputImage.fromBitmap(zoom,0)).awaitImageRead().text.replace('\n',' ')
                            if(shop.contains("京东自营旗舰店")) line.copy(text=shop) else line
                        } finally { zoom.recycle();crop.recycle() }
                    }
                }
            }
            // Wallet receipts often include many long non-financial product
            // strings. Revisit only a numeric value aligned with an explicit
            // platform ID label; leave the separate commerce pipeline intact.
            val platformLabels=if(refineNumbers && refineBillNames)lines.filter {
                it.text.trim().trimEnd(':','：') in setOf("交易单号","转账单号","交易号","支付宝交易号","微信支付交易单号","付款单号")
            } else emptyList()
            if(refineNumbers) lines=lines.map { line ->
                val currency=line.text.any {it=='¥' || it=='￥'}
                if(platformLabels.isNotEmpty() && !currency) {
                    if(!ReceiptFieldConsensus.numericId(line.text))return@map line
                    val label=platformLabels.singleOrNull {it.right<=line.left &&
                        kotlin.math.abs(it.top+it.bottom-line.top-line.bottom)<=maxOf(it.bottom-it.top,line.bottom-line.top)}
                        ?: return@map line
                    if(lines.any {it!==line && it.left>=label.right && it.left<line.left &&
                        it.top<line.bottom && it.bottom>line.top})return@map line
                    val reads=mutableListOf<String>()
                    for((pad,factor) in listOf(12 to 1,20 to 2)) {
                        val l=maxOf(line.left-pad,0);val t=maxOf(line.top-pad,0)
                        val r=minOf(bitmap.width,line.right+pad);val b=minOf(bitmap.height,line.bottom+pad)
                        if(r<=l || b<=t || (r-l).toLong()*(b-t)>350_000)return@map line
                        val cell=Bitmap.createBitmap(bitmap,l,t,r-l,b-t)
                        val enlarged=if(factor==1)cell else Bitmap.createScaledBitmap(cell,cell.width*factor,cell.height*factor,true)
                        try {
                            val result=recognizer.process(InputImage.fromBitmap(enlarged,0)).awaitImageRead()
                            val reading=cellText(result,line,l,t,factor).trim()
                            if(reading==line.text.trim() || !ReceiptFieldConsensus.numericId(reading))return@map line
                            reads+=reading
                        } catch(e:CancellationException) { throw e }
                        catch(_:Exception) { return@map line }
                        finally {if(enlarged!==cell)enlarged.recycle();cell.recycle()}
                    }
                    line.copy(text=ReceiptFieldConsensus.verifiedId(line.text,reads))
                } else if(!currency && !Regex("""\d{10,}""").containsMatchIn(line.text)) line else {
                    val left=(line.left-12).coerceAtLeast(0);val top=(line.top-12).coerceAtLeast(0)
                    val right=(line.right+12).coerceAtMost(bitmap.width);val bottom=(line.bottom+12).coerceAtMost(bitmap.height)
                    if(right<=left || bottom<=top || (right-left).toLong()*(bottom-top)>350_000)return@map line
                    val crop=Bitmap.createBitmap(bitmap,left,top,right-left,bottom-top)
                    val zoom=Bitmap.createScaledBitmap(crop,crop.width*3,crop.height*3,true)
                    try {
                        var refined=recognizer.process(InputImage.fromBitmap(zoom,0)).awaitImageRead().text.replace('\n',' ')
                        val lastSymbol=maxOf(refined.lastIndexOf('¥'),refined.lastIndexOf('￥'))
                        if(lastSymbol>=0 && !Regex("""^\d+(?:\.\d{1,2})?\s*[>^)〉]*$""").matches(refined.substring(lastSymbol+1).trim())) {
                            val numbers=latinEngine ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also {latinEngine=it}
                            val latin=numbers.process(InputImage.fromBitmap(zoom,0)).awaitImageRead().text
                            val values=Regex("""[¥￥Y]\s*(\d+(?:\.\d{1,2})?)""").findAll(latin).toList()
                            val symbols=refined.count { it=='¥' || it=='￥' }
                            if(values.size==symbols) refined=refined.take(lastSymbol+1)+values.last().groupValues[1]
                        }
                        if(Regex("""\d{10,}|[¥￥]""").containsMatchIn(refined)) line.copy(text=refined) else line
                    } finally { zoom.recycle();crop.recycle() }
                }
            }
            if(refineBillNames)lines=refineBillHeading(bitmap,lines,recognizer)
            OcrText(if(refineBillNames)lines.joinToString("\n"){it.text} else text, visionText.textBlocks.size,lines)
        } catch (e: CancellationException) {
            throw e
        } catch (e: OcrFailed) {
            throw e
        } catch (e: Exception) {
            // ML Kit 内部错误（罕见：解码失败/内存不足）转成友好提示，不让上层只能看到类名。
            throw OcrFailed("端侧识别没跑起来：${e.javaClass.simpleName}", e)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    } }

    /** Local field crops use the original pixels. Full-frame downscaling can drop
     * a repeated date digit or confuse a status glyph while money remains readable. */
    internal suspend fun refineWalletFields(bitmap:Bitmap,ocr:OcrText):OcrText=withContext(Dispatchers.IO) {withEngine {
        val rows=kapi.core.llm.ScreenshotBillParser.normalize(ocr.rowText())
        val statusLabels=setOf("当前状态","交易状态","退款状态")
        val dateLabels=setOf("支付时间","付款时间","收款时间","转账时间","退款时间","退款成功时间")
        val result=ocr.lines.toMutableList()
        val recognizer=chineseEngine ?: TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()).also {chineseEngine=it}
        // The same cells are checked for status, time and currency. Never retain
        // any cropped text past this one OCR result.
        val normalizedCells=mutableMapOf<String,String>()
        fun clean(value:String)=normalizedCells.getOrPut(value) {
            kapi.core.llm.ScreenshotBillParser.normalize(kapi.core.llm.ReceiptOcrScript.normalize(value)).trim()
        }
        // A Chinese OCR model can read a large minus as 一. Re-read only that
        // isolated numeric cell with the Latin engine; never globally replace 一.
        suspend fun cellReads(target:OcrLine,engine:TextRecognizer, crops:List<Pair<Int,Int>> = listOf(16 to 1,24 to 2)):List<String> {
            val reads=mutableListOf<String>()
            for((padding,factor) in crops) {
                val l=(target.left-padding).coerceAtLeast(0);val r=(target.right+padding).coerceAtMost(bitmap.width)
                val t=(target.top-padding).coerceAtLeast(0);val b=(target.bottom+padding).coerceAtMost(bitmap.height)
                if(r<=l || b<=t || (r-l).toLong()*(b-t)>350_000)continue
                val crop=Bitmap.createBitmap(bitmap,l,t,r-l,b-t)
                val zoom=if(factor==1)crop else Bitmap.createScaledBitmap(crop,crop.width*factor,crop.height*factor,true)
                try {reads+=clean(cellText(engine.process(InputImage.fromBitmap(zoom,0)).awaitImageRead(),target,l,t,factor))}
                catch(e:CancellationException){throw e}
                catch(_:Exception){}
                finally {if(zoom!==crop)zoom.recycle();crop.recycle()}
            }
            return reads
        }
        // Read the exit control from the image, without translating damaged
        // success states or fabricating a missing payment/currency field.
        kapi.core.auto.WalletOcrPolicy.exitForRefinement(rows)?.let { tail ->
            val cell = ocr.lines.singleOrNull { clean(it.text) == tail } ?: return@withEngine ocr
            // Keep native glyph size and vary only the surrounding whitespace.
            val reads = cellReads(cell, recognizer, listOf(24 to 1, 35 to 1))
            if (reads.size != 2 || reads[0] != reads[1]) return@withEngine ocr
            val exit = reads.first().takeIf { it in setOf("完成并返回","返回商家","返回小程序","返回应用") }
                ?: return@withEngine ocr
            val candidate = ocr.copy(lines = ocr.lines.map { if (it === cell) cell.copy(text = exit) else it })
            val improved = candidate.rowText()
            if (kapi.core.auto.WalletOcrPolicy.clearerRead(rows, improved) == improved) return@withEngine candidate
            return@withEngine ocr
        }
        if(!kapi.core.auto.PaymentGate.hasAmount(rows) ||
            listOf("当前状态","交易状态","支付时间","付款时间","收款时间","转账时间").count(rows::contains)<2)return@withEngine ocr
        val damaged=ocr.lines.filter {Regex("^[一ー]\\s*[0-9]+(?:,[0-9]{3})*\\.[0-9]{1,2}$").matches(clean(it.text))}.singleOrNull()
        if(damaged!=null) {
            val numbers=latinEngine ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also {latinEngine=it}
            val chosen=ReceiptFieldConsensus.recoverSign(clean(damaged.text),cellReads(damaged,numbers))
            val index=result.indexOf(damaged)
            if(chosen!=null && index>=0)result[index]=damaged.copy(text=chosen)
            Log.d("ReceiptFieldRead","kind=AMOUNT result=${if(chosen!=null)"AGREED" else "UNRESOLVED"}")
        }
        // Original-price cells retain their own currency. A damaged currency
        // glyph cannot borrow the rate's currency or replace the actual debit.
        val originalLabel=ocr.lines.singleOrNull {clean(it.text).let {s->s=="标价" || s=="原币金额" || s.startsWith("标价 ") || s.startsWith("原币金额 ")}}
        if(originalLabel!=null) {
            val label=if(clean(originalLabel.text).startsWith("标价"))"标价" else "原币金额"
            val joined=clean(originalLabel.text).removePrefix(label).trim().trimStart(':','：').trim()
            val target=if(joined.isNotBlank())originalLabel else ocr.lines.filter {it!==originalLabel && it.left>=originalLabel.right &&
                kotlin.math.abs((it.top+it.bottom)-(originalLabel.top+originalLabel.bottom))<=maxOf(it.bottom-it.top,originalLabel.bottom-originalLabel.top)}.minByOrNull {it.left}
            val value=if(joined.isNotBlank())joined else target?.let {clean(it.text)}
            if(target!=null && value!=null && kapi.core.auto.ForeignReceipt.referenceToken(value)==null) {
                val reads=cellReads(target,recognizer).map {it.removePrefix(label).trim().trimStart(':','：').trim()}
                val chosen=kapi.core.llm.ReceiptFieldConsensus.referenceAmount(reads)
                val index=result.indexOf(target)
                if(chosen!=null && index>=0)result[index]=target.copy(text=if(joined.isNotBlank())"$label $chosen" else chosen)
                Log.d("ReceiptFieldRead","kind=ORIGINAL_AMOUNT result=${if(chosen!=null)"AGREED" else "UNRESOLVED"}")
            }
        }
        val rateLabel=ocr.lines.singleOrNull {clean(it.text).let {s->s=="汇率" || s.startsWith("汇率 ") || s.startsWith("汇率:") || s.startsWith("汇率：")}}
        if(rateLabel!=null) {
            val joined=clean(rateLabel.text).removePrefix("汇率").trim().trimStart(':','：').trim()
            val target=if(joined.isNotBlank())rateLabel else ocr.lines.filter {it!==rateLabel && it.left>=rateLabel.right &&
                kotlin.math.abs((it.top+it.bottom)-(rateLabel.top+rateLabel.bottom))<=maxOf(it.bottom-it.top,rateLabel.bottom-rateLabel.top)}.minByOrNull {it.left}
            val value=if(joined.isNotBlank())joined else target?.let {clean(it.text)}
            if(target!=null && value!=null && !kapi.core.llm.ReceiptFieldConsensus.knownExchangeRate(value)) {
                val reads=cellReads(target,recognizer).map {it.removePrefix("汇率").trim().trimStart(':','：').trim()}
                val chosen=kapi.core.llm.ReceiptFieldConsensus.exchangeRate(reads)
                val index=result.indexOf(target)
                if(chosen!=null && index>=0)result[index]=target.copy(text=if(joined.isNotBlank())"汇率 $chosen" else chosen)
                Log.d("ReceiptFieldRead","kind=EXCHANGE_RATE result=${if(chosen!=null)"AGREED" else "UNRESOLVED"}")
            }
        }
        var cells=0
        var verifiedPaidAt:String?=null
        for(labelLine in ocr.lines) {
            val normalized=clean(labelLine.text)
            val label=(statusLabels+dateLabels).firstOrNull {normalized==it || normalized.startsWith("$it ") || normalized.startsWith("$it:") || normalized.startsWith("$it：")} ?: continue
            val joined=normalized.removePrefix(label).trim().trimStart(':','：').trim()
            val target=if(joined.isNotBlank())labelLine else ocr.lines.filter {it!==labelLine && it.left>=labelLine.right &&
                kotlin.math.abs((it.top+it.bottom)-(labelLine.top+labelLine.bottom))<=maxOf(it.bottom-it.top,labelLine.bottom-labelLine.top)}.minByOrNull {it.left} ?: continue
            val original=if(joined.isNotBlank())joined else clean(target.text)
            val status=label in statusLabels
            if(status && kapi.core.llm.ReceiptFieldConsensus.knownStatus(original))continue
            if(!status && !Regex("\\d{4}[-/.年].*\\d{1,2}:\\d{2}").containsMatchIn(original))continue
            if(++cells>3)break
            // At large font sizes, doubling the status cell can distort a
            // single stroke. Read at native size with two different margins.
            // Keep the old enlarged pass for tiny text and timestamp digits.
            val crops=if(status && target.bottom-target.top>=40)
                listOf(12 to 1,24 to 1) else listOf(16 to 1,24 to 2)
            val reads=mutableListOf<String>()
            for(crop in crops) {
                reads+=cellReads(target,recognizer,listOf(crop)).map {
                    it.removePrefix(label).trim().trimStart(':','：').trim()
                }
                if(!status && ReceiptFieldConsensus.verifiedTime(original,reads)!=null)break
            }
            val chosen=if(status)ReceiptFieldConsensus.status(original,reads)
                else ReceiptFieldConsensus.verifiedTime(original,reads)
            val index=result.indexOf(target)
            if(label=="支付时间" && chosen!=null)verifiedPaidAt=chosen
            if(index>=0 && chosen!=null)result[index]=target.copy(text=if(joined.isNotBlank())"$label $chosen" else chosen)
            else if(index>=0 && !status)result[index]=target.copy(text=if(joined.isNotBlank())"$label 日期未读清" else "日期未读清")
            // One uncertain cell must not erase the whole receipt. Unknown status
            // still fails the shared gate; uncertain time requires explicit review.
            kapi.ledger.diagnostics.DiagnosticLog.d("ReceiptFieldRead","kind=${if(status)"STATUS" else "DATE"} result=${if(chosen!=null)"AGREED" else "UNRESOLVED"}")
        }
        // Only anomalous WeChat IDs pay for this retry. Require two
        // full-pixel reads, and an independently verified payment timestamp.
        val paid=verifiedPaidAt
        if(paid!=null && "交易单号" in rows && ocr.lines.count { clean(it.text).startsWith("支付时间") }==1) {
            val label=ocr.lines.singleOrNull { clean(it.text).trimEnd(':','：') in setOf("交易单号","微信支付交易单号") }
            val target=if(label!=null)ocr.lines.singleOrNull { it.left>=label.right &&
                kotlin.math.abs(it.top+it.bottom-label.top-label.bottom)<=maxOf(label.bottom-label.top,it.bottom-it.top) } else null
            val value=target?.text?.trim()
            if(target!=null && value!=null && value.length==29 && value.startsWith("4") && ReceiptFieldConsensus.numericId(value)) {
                val numbers=latinEngine ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also {latinEngine=it}
                val reads=cellReads(target,numbers,listOf(12 to 1,20 to 2))
                val chosen=ReceiptFieldConsensus.verifiedWechatCell(value,paid,reads)
                if(chosen!=null)result[ocr.lines.indexOf(target)]=target.copy(text=chosen)
                Log.d("ReceiptFieldRead","kind=WECHAT_ID result=${if(chosen!=null)"AGREED" else "UNRESOLVED"}")
            }
        }
        ocr.copy(lines=result)
    }}

    /** One visible name only, with one bounded tie-break for conflicting crops. Never re-read amount/date/id cells. */
    private suspend fun refineBillHeading(bitmap:Bitmap,lines:List<OcrLine>,recognizer:TextRecognizer):List<OcrLine> {
        val rows=OcrText("",0,lines).rowText()
        val parsed=kapi.core.llm.ScreenshotBillParser.parse(rows) ?: return lines
        val amount=parsed.best?.amountMinor ?: return lines
        // QR headings contain payment chrome that a generic store-title filter may discard.
        // Use the actual bounded line only when an independent receipt parser confirms the payee.
        val qr=kapi.core.auto.WechatQrCounterparty.read(kapi.core.llm.ScreenshotBillParser.normalize(rows))
        val target=if(qr!=null) {
            lines.singleOrNull { kapi.core.llm.OcrNameConsensus.qrName(it.text)==qr }
        } else {
            val name=kapi.core.llm.ScreenshotBillParser.displayHeading(rows,amount) ?: return lines
            lines.singleOrNull {it.text.trimEnd('>','〉','›','»',' ','　')==name}
        } ?: return lines
        val heading=target.text.trimEnd('>','〉','›','»',' ','　')
        // Reject page labels, ellipsized names and fused amount/name rows before touching pixels.
        if(heading.length !in 2..60 || heading.contains('…') || heading.contains("...") ||
            Regex("待.+确认收款").matches(heading) || kapi.core.auto.MerchantName.isInterfaceLabel(heading))return lines
        // Different padding is important: two scales of the same clipped region
        // can agree on one invented glyph and overwrite a correct full-frame name.
        val readings=mutableListOf<String>()
        try {
            for((padding,factor) in listOf(16 to 1,40 to 2,32 to 2)) {
                if(readings.size==2 && (qr!=null || readings[0]==readings[1] || heading in readings ||
                    readings.none {kapi.core.llm.OcrNameConsensus.similarName(heading,it)}))break
                val left=(target.left-padding).coerceAtLeast(0);val right=(target.right+padding).coerceAtMost(bitmap.width)
                val top=(target.top-padding).coerceAtLeast(0);val bottom=(target.bottom+padding).coerceAtMost(bitmap.height)
                if(right<=left || bottom<=top || (right-left).toLong()*(bottom-top)>300_000)return lines
                val crop=Bitmap.createBitmap(bitmap,left,top,right-left,bottom-top)
                val zoom=if(factor==1)crop else Bitmap.createScaledBitmap(crop,crop.width*factor,crop.height*factor,true)
                try {readings+=cellText(recognizer.process(InputImage.fromBitmap(zoom,0)).awaitImageRead(),target,left,top,factor)}
                finally{if(zoom!==crop)zoom.recycle();crop.recycle()}
                // Two differing-from-base, agreeing crops are required to
                // replace a name. An exact first match makes replacement impossible.
                if(readings.first()==heading)return lines
            }
        } catch(e:CancellationException){throw e}
        catch(_:Exception){return lines}
        val chosen=if(qr!=null) kapi.core.llm.OcrNameConsensus.qrHeading(heading,readings)
            else kapi.core.llm.OcrNameConsensus.choose(heading,readings)
        if(readings.size==3 && !kapi.core.llm.OcrNameConsensus.similarName(heading,chosen))return lines
        return if(chosen==heading)lines else lines.map {if(it===target)it.copy(text=chosen) else it}
    }

    /** 拿输入流。`contentResolver.openInputStream` 对某些 photo picker 的 URI 会
     * **返回 null 而不抛异常**，而 `openFileDescriptor` 对同一批 URI 是好的——
     * 这条兜底在 ScreenshotLoader 里踩过并注释了，这里必须同样带上
     * （2026-10-04 OPPO 真机：没有兜底时端侧识别 100% 失败，全走云端）。 */
    private fun openStream(
        resolver: android.content.ContentResolver,
        uri: Uri,
    ): java.io.InputStream {
        resolver.openInputStream(uri)?.let { return it }
        val fd = resolver.openFileDescriptor(uri, "r")
            ?: throw OcrFailed("打不开这张图（相册可能刚被清理了，重新选一次）")
        return try {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(fd)
        } catch (e: Exception) {
            runCatching { fd.close() }
            throw e
        }
    }

    /** 两遍解码（先量尺寸再采样），长边压到 [MAX_EDGE]。逻辑同 ScreenshotLoader，只是产物是 Bitmap。 */
    private fun decodeScaled(context: Context, uri: Uri, maxEdge: Int): Bitmap {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            openStream(resolver, uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        } catch (e: SecurityException) {
            throw OcrFailed("没有读取这张图的权限，重新选一次", e)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw OcrFailed("这张图解不开（格式不支持或文件已损坏）")
        }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge ||
            bounds.outWidth.toLong() * bounds.outHeight / sample / sample > 8_000_000) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = try {
            openStream(resolver, uri).use { BitmapFactory.decodeStream(it, null, opts) }
        } catch (e: SecurityException) {
            throw OcrFailed("没有读取这张图的权限，重新选一次", e)
        } ?: throw OcrFailed("这张图解不开，换一张试试")
        val longEdge = maxOf(decoded.width, decoded.height)
        return if (longEdge <= maxEdge) decoded else {
            val ratio = maxEdge.toFloat() / longEdge
            val scaled = Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * ratio).toInt().coerceAtLeast(1),
                (decoded.height * ratio).toInt().coerceAtLeast(1),
                true,
            )
            decoded.recycle()
            scaled
        }
    }
}
