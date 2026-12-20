package kapi.ledger.llm

import android.graphics.Bitmap
import kapi.core.auto.*
import kapi.core.llm.OcrNameConsensus
import kapi.core.llm.ReceiptOcrScript
import kapi.core.llm.ScreenshotBillParser
import kapi.ledger.llm.OcrRecognizer.OcrLine
import kapi.ledger.llm.OcrRecognizer.OcrText
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Recheck only named cells from a single image. No numeric cell, account or identifier is writable. */
internal object WalletLineRefinement {
    private val amount=Regex("""[-−][¥￥]?\s*[0-9,]+[.][0-9]{2}""")
    private val shop=Regex("""[一-鿿a-zA-Z0-9·() -]{2,46}""")
    private val marketplace=Regex("""[-－—]\s*(美团|饿了么|京东|淘宝|抖音|拼多多)(?:App|APP|外卖)?[-－—]?$""")
    private val bad=listOf("交易关闭","失败","取消","待支付","未支付","未付款","待付款","转账备注","对方账户","退款处理中","聊天记录","付款码","筛选")
    private fun clean(s:String)=ReceiptOcrScript.normalize(s.trim()).replace('（','(').replace('）',')')
    private fun header(s:String)=clean(s).trimStart('く','<','〈','‹','|','丨',' ')
    private fun differs(a:String,b:String)=a.length==b.length && a.indices.count {a[it]!=b[it]}==1

    suspend fun refine(bitmap:Bitmap,ocr:OcrText,engine:()->ReceiptLineReader):OcrText {
        val lines=ocr.lines
        if(lines.size !in 7..100)return ocr
        // Exclude status/navigation bars before interpreting page-level blockers.
        val text=ocr.copy(lines=lines.filter { it.top>=bitmap.height*.05 && it.bottom<=bitmap.height*.97 }).rowText()
        if(bad.any(text::contains) || PaymentGate.authenticationPending(text))return ocr
        val refund="退款进度" in text && "银行处理成功" in text && "退款方式" in text && "创建时间" in text
        if(!refund && (("支付时间" !in text && "付款时间" !in text) ||
            ("支付方式" !in text && "付款方式" !in text)))return ocr
        val edits=mutableMapOf<OcrLine,String>()
        var budget=8
        var uncertain=false
        suspend fun read(line:OcrLine,pad:Float):ReceiptLineReader.Read? {
            currentCoroutineContext().ensureActive()
            if(budget--<=0)return null
            return engine().read(bitmap,line,pad)
        }
        suspend fun agree(line:OcrLine, expected:String):Boolean {
            if(budget<2)return false
            return listOf(.12f,.04f).all { pad ->
                val r=read(line,pad) ?: return@all false
                header(r.text)==expected && r.mean>=.97f && r.weakest>=.88f
            }
        }
        fun output():OcrText {
            if(edits.isEmpty() && !uncertain)return ocr
            val changed=lines.map {l->edits[l]?.let {l.copy(text=it)} ?: l}
            return ocr.copy(text=changed.joinToString("\n"){it.text},lines=changed,merchantDisputed=uncertain)
        }
        if(refund) {
            val status=lines.singleOrNull {it.top<bitmap.height*.49 && it.text.matches(Regex("退[一-鿿]{2}功"))} ?: return ocr
            if(status.text=="退款成功" || !agree(status,"退款成功"))return ocr
            edits[status]="退款成功"
            val candidate=output()
            // Only a complete bank timeline may lead to a REVIEW, never a confirmed credit.
            return if(AlipayRefundReceipt.canonical(AlipayPaymentResult.PACKAGE,candidate.rowText())!=null)candidate else ocr
        }
        val paid=lines.filter {it.top<bitmap.height*.43 && amount.matches(it.text.trim())}
            .minByOrNull {it.top} ?: return ocr
        val title=lines.filter {it.bottom<=paid.top && it.top>bitmap.height*.10 && it.left<bitmap.width*.5 &&
            it.right>bitmap.width*.5}.maxByOrNull {it.bottom} ?: return ocr
        if(paid.top-title.bottom > bitmap.height*.09 || "退款" in text)return ocr
        val heading=header(title.text)
        val labels=lines.filter {it.left<bitmap.width*.22 && it.top>paid.bottom}
        if("商品说明" in text && "交易成功" in text && lines.count {amount.matches(it.text.trim())}>1) {
            val order=labels.singleOrNull { differs(header(it.text),"订单金额") && header(it.text).startsWith("订单") }
            if(order!=null && agree(order,"订单金额"))edits[order]="订单金额"
            if(labels.any {header(it.text)=="订单金额"} || edits.isNotEmpty()) {
                val page=lines.singleOrNull {it.top in (bitmap.height*.05).toInt()..title.top &&
                    header(it.text).startsWith("账单详") && header(it.text).length in 4..5}
                if(page!=null && header(page.text)!="账单详情" && agree(page,"账单详情"))edits[page]="账单详情"
                if(edits.isNotEmpty() && ReceiptAmountBreakdown.read(ScreenshotBillParser.normalize(output().rowText()))==null)
                    edits.clear()
            }
        }
        if(!shop.matches(heading) || !MerchantConsensus.specific(heading) && heading !in setOf("美团","京东","淘宝","拼多多","抖音","饿了么"))return output()
        suspend fun recheck(line:OcrLine,store:Boolean=false) {
            val original=clean(line.text)
            if(store && marketplace.find(original)==null)return
            if(original.length !in 4..48 || budget<2)return
            val a=read(line,.12f) ?: return
            if(clean(a.text)==original)return
            val b=read(line,.04f) ?: return
            val suggestion=clean(a.text)
            if(clean(b.text)==original)return
            if(store && (marketplace.find(original)?.value!=marketplace.find(suggestion)?.value ||
                marketplace.find(original)?.value!=marketplace.find(clean(b.text))?.value)) {
                uncertain=true
                return
            }
            if(suggestion==clean(b.text) && minOf(a.mean,b.mean)>=.97f && minOf(a.weakest,b.weakest)>=.88f &&
                OcrNameConsensus.similarName(original,suggestion) &&
                OcrNameConsensus.choose(original,listOf(suggestion,clean(b.text)))==suggestion) {
                edits[line]=suggestion
            } else if(kotlin.math.abs(suggestion.length-original.length)<=1 &&
                kotlin.math.abs(clean(b.text).length-original.length)<=1 &&
                suggestion.count {it in '一'..'鿿'}>=3 && clean(b.text).count {it in '一'..'鿿'}>=3) uncertain=true
        }
        if(heading.length>=4 && heading==clean(title.text) && MerchantConsensus.specific(heading)) {
            recheck(title)
            if(title in edits) {
                // A repeated legal name must be independently verified at its own position.
                val duplicates=lines.filter {it!==title && clean(it.text)==heading && it.top>paid.bottom}
                val duplicate=duplicates.singleOrNull()
                if(duplicate!=null)recheck(duplicate)
                if(duplicates.size>1 || (duplicate!=null && edits[duplicate]!=edits[title])) {
                    if(duplicate!=null)edits.remove(duplicate)
                    edits.remove(title)
                    uncertain=true
                }
            }
        }
        val product=labels.singleOrNull {header(it.text)=="商品"}
        if(product!=null)lines.singleOrNull {it.left>product.right &&
            kotlin.math.abs((it.top+it.bottom)-(product.top+product.bottom))<product.bottom-product.top &&
            marketplace.find(it.text)?.groupValues?.get(1)==heading}?.let {recheck(it,true)}
        return output()
    }
}
