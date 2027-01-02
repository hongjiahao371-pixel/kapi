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

/** Recheck only named cells from a single image. Never rewrite numbers, card types or identifiers. */
internal object WalletLineRefinement {
    private val amount=Regex("""[-−][¥￥]?\s*[0-9,]+[.][0-9]{2}""")
    // A candidate only. Never strip the tail and use the result as an account.
    private val walletCandidate=Regex("""(零[一-鿿]{1,3})(?:\(?[OiIo0①ⓘ1]\)?)?""")
    private val shop=Regex("""[一-鿿a-zA-Z0-9·() -]{2,46}""")
    private val marketplace=Regex("""[-－—]\s*(美团|饿了么|京东|淘宝|抖音|拼多多)(?:App|APP|外卖)?[-－—]?$""")
    private val bad=listOf("交易关闭","失败","取消","待支付","未支付","未付款","待付款","转账备注","对方账户","退款处理中","聊天记录","付款码","筛选")
    private fun clean(s:String)=ReceiptOcrScript.normalize(s.trim()).replace('（','(').replace('）',')')
    private fun header(s:String)=clean(s).trimStart('く','<','〈','‹','|','丨',' ')
    private fun differs(a:String,b:String)=a.length==b.length && a.indices.count {a[it]!=b[it]}==1

    // Use the whole right-hand row, not a prefix of a potentially clipped ML Kit box.
    // Include every dark glyph. The faint circled information icon is not part of the word.
    private fun walletInk(bitmap:Bitmap,label:OcrLine,value:OcrLine,chars:Int):OcrLine? {
        val unit=(label.right-label.left)/4
        val center=(label.top+label.bottom)/2
        val x0=label.right+unit/2
        val y0=center-unit*3/4
        val w=bitmap.width-x0
        val h=unit*3/2
        if(unit !in 16..100 || x0<0 || w<=0 || y0<0 || y0+h>bitmap.height || w.toLong()*h>350_000)return null
        val box=inkBounds(bitmap,value,x0,y0,w,h) ?: return null
        val l=box.left-x0;val r=box.right-x0-1;val t=box.top-y0;val b=box.bottom-y0-1
        if(l<unit/4 || r>=w-unit/4 || t<=0 || b>=h-1 ||
            kotlin.math.abs(l+x0-value.left)>unit/2 ||
            kotlin.math.abs((r-l+1)-chars*unit)>unit*.40 ||
            b-t+1 !in unit*2/3..unit*5/4)return null
        return box
    }

    // All coordinates are in the unscaled receipt. Reject clipped strokes or
    // a dark background instead of treating an arbitrary patch as a full line.
    private fun inkBounds(bitmap:Bitmap,line:OcrLine,x0:Int,y0:Int,w:Int,h:Int):OcrLine? {
        if(x0<0 || y0<0 || w<=0 || h<=0 || w.toLong()*h>350_000 ||
            w>bitmap.width-x0 || h>bitmap.height-y0)return null
        val pixels=IntArray(w*h)
        bitmap.getPixels(pixels,0,w,x0,y0,w,h)
        var l=w;var r=-1;var t=h;var b=-1
        for(i in pixels.indices) {
            val rgb=pixels[i]
            // Keep blue funding links without admitting the pale trailing icon.
            val luma=299*((rgb ushr 16) and 255)+587*((rgb ushr 8) and 255)+114*(rgb and 255)
            if(luma>=160000)continue
            val x=i%w;val y=i/w
            l=minOf(l,x);r=maxOf(r,x);t=minOf(t,y);b=maxOf(b,y)
        }
        if(l<=0 || t<=0 || r>=w-1 || b>=h-1 || r-l<19 || b-t<11)return null
        return line.copy(left=x0+l,right=x0+r+1,top=y0+t,bottom=y0+b+1)
    }

    private fun tightRow(bitmap:Bitmap,line:OcrLine):OcrLine? {
        val h=line.bottom-line.top
        val w=line.right-line.left
        if(h !in 12..180 || w !in 20..2400)return null
        val pad=h/3
        val visible=inkBounds(bitmap,line,line.left-pad,line.top-pad,w+2*pad,h+2*pad) ?: return null
        return visible.takeIf { it.bottom-it.top in h*2/3..h*4/3 && it.right-it.left in w-h/2..w+h/2 }
    }

    suspend fun refine(bitmap:Bitmap,ocr:OcrText,frame:MerchantRetry.Frame,engine:()->ReceiptLineCascade):OcrText {
        val lines=ocr.lines
        if(lines.size !in 7..100)return ocr
        // Exclude status/navigation bars before interpreting page-level blockers.
        val text=ocr.copy(lines=lines.filter { it.top>=bitmap.height*.05 && it.bottom<=bitmap.height*.97 }).rowText()
        if(bad.any(text::contains) || PaymentGate.authenticationPending(text))return ocr
        val refund="退款进度" in text && "银行处理成功" in text && "退款方式" in text && "创建时间" in text
        val credit="退款状态" in text && "已退款" in text && "退款方式" in text && "退款时间" in text &&
            "退款单号" in text && "交易单号" in text && "原订单" in text && "支付时间" !in text
        if(!credit && !refund && (("支付时间" !in text && "付款时间" !in text) ||
            ("支付方式" !in text && "付款方式" !in text && "支付万式" !in text && "付歆方式" !in text)))return ocr
        val edits=mutableMapOf<OcrLine,String>()
        var budget=8
        var uncertain=ocr.merchantDisputed
        suspend fun read(line:OcrLine,pad:Float,original:String?=null):ReceiptLineReader.Read? {
            currentCoroutineContext().ensureActive()
            if(budget--<=0)return null
            return engine().read(bitmap,line,pad,original)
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
        if(credit) {
            val paid=lines.singleOrNull {it.top<bitmap.height*.43 && it.text.trim().startsWith("+") &&
                amount.matches("-"+it.text.trim().drop(1))} ?: return ocr
            val title=lines.singleOrNull {it.bottom<=paid.top && it.top>bitmap.height*.10 &&
                it.left<bitmap.width*.5 && it.right>bitmap.width*.5 && OcrNameConsensus.refundLabel(it.text).endsWith("-退款")} ?: return ocr
            if(paid.top-title.bottom>bitmap.height*.09 || !OcrNameConsensus.needsRefundVote(title.text))return ocr
            val box=tightRow(bitmap,title)
            val a=read(box ?: title,.12f) ?: return ocr
            val b=read(box ?: title,.04f) ?: return ocr
            val strong=minOf(a.mean,b.mean)>=.97f && minOf(a.weakest,b.weakest)>=.88f
            val fixed=if(strong)OcrNameConsensus.refundTitle(title.text,a.text,b.text) else null
            val decision=when {
                !strong -> "LOW"
                fixed!=null -> "MATCH"
                a.text!=b.text -> "CONFLICT"
                else -> "DIFFERENT"
            }
            kapi.ledger.diagnostics.DiagnosticLog.d("OcrRecognizer","stage=REFUND_TITLE result=$decision reason="+
                if(box==null)"ORIGINAL" else "TIGHT")
            edits[title]=fixed ?: return ocr
            return output()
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
        // WeChat paid detail only. Verify the exact two-column layout before a pixel vote.
        suspend fun checkWechatCells() {
            // A vertical stroke can be attached to a standalone left-column
            // label. Never strip characters from the right-hand value or ID.
            fun label(name:String)=labels.singleOrNull { header(it.text)==name }
            fun valueOf(key:OcrLine)=lines.singleOrNull {
                it!==key && kotlin.math.abs((it.top+it.bottom)-(key.top+key.bottom))<key.bottom-key.top
            }?.takeIf {it.left>key.right && it.right<bitmap.width}
            val state=label("当前状态") ?: return
            val success=valueOf(state)?.takeIf {clean(it.text)=="支付成功"} ?: return
            val time=label("支付时间") ?: return
            val goods=label("商品")
            val method=labels.singleOrNull {
                header(it.text) in setOf("支付方式","支付万式","付款方式","付款账户","支付账户")
            }?.takeIf { header(it.text) in setOf("支付方式","支付万式") } ?: return
            val order=label("交易单号") ?: return
            // Shop and QR receipts put the funding and timestamp rows in
            // different orders. Require a distinct, complete layout for each.
            val shopOrder=goods!=null && state.bottom<time.top && time.bottom<goods.top &&
                goods.bottom<method.top && method.bottom<order.top
            val qrOrder=goods==null && state.bottom<method.top && method.bottom<time.top &&
                time.bottom<order.top && WechatQrCounterparty.hasPeerHeading(text)
            if((!shopOrder && !qrOrder) || lines.count {amount.matches(it.text.trim())}!=1)return
            val tolerance=(state.right-state.left)/8
            fun aligned(key:OcrLine)=kotlin.math.abs(key.left-state.left)<=tolerance &&
                kotlin.math.abs(key.right-state.right)<=tolerance
            suspend fun verified(box:OcrLine,expected:String):Boolean {
                if(budget<2)return false
                return listOf(.12f,.04f).all { pad ->
                    val r=read(box,pad) ?: return@all false
                    r.text==expected && r.mean>=.97f && r.weakest>=.88f
                }
            }
            val company=if(!shopOrder)null else labels.singleOrNull {
                it.top>goods.bottom && it.bottom<method.top && aligned(it) &&
                    it.text.matches(Regex("商户[一-鿿]{2}")) && differs(it.text,"商户全称")
            }
            if(company!=null && label("商户全称")==null && valueOf(company)?.let {
                    kotlin.math.abs(it.left-success.left)<=tolerance
                }==true && verified(company,"商户全称"))edits[company]="商户全称"
            if(!aligned(method))return
            val value=valueOf(method) ?: return
            val token=clean(value.text).filterNot(Char::isWhitespace)
            if(kotlin.math.abs(value.left-success.left)>tolerance ||
                token=="零钱" || token=="零钱通" || "卡" in token || "银行" in token ||
                "组合支付" in text || "组合付款" in text || "混合支付" in text)return
            val word=walletCandidate.matchEntire(token)?.groupValues?.get(1) ?: return
            val next=if(qrOrder)time else order
            // No second funding leg, wrapped card number, or unexplained child row.
            if(lines.any {it!==value && it!==method && it.top>method.bottom && it.top<next.top &&
                    it.bottom<next.top} || valueOf(time)==null || valueOf(order)==null)return
            // A longer token can never become 零钱. The width and both complete
            // pixel reads must support the same wallet name, without extra characters.
            val expected=if(word.length==2)"零钱" else "零钱通"
            val ink=walletInk(bitmap,method,value,expected.length) ?: return
            if(verified(ink,expected)) {
                edits[method]="支付方式"
                edits[value]=expected
            }
        }
        checkWechatCells()
        // The merchant keeps priority for the existing per-image budget. Recognize a
        // damaged method only when the complete row is visible in the source image.
        suspend fun finish():OcrText {
            if(budget<2 || lines.count {amount.matches(it.text.trim())}!=1)return output()
            val target=FundingCellRetry.target(lines,bitmap.width,paid,text) ?: return output()
            val line=target.value
            val h=line.bottom-line.top
            val left=target.label.right+h/2
            val box=inkBounds(bitmap,line,left,line.top-h/3,bitmap.width-left,h+h*2/3) ?: return output()
            if(kotlin.math.abs(box.left-line.left)>h/2 || kotlin.math.abs(box.right-line.right)>h/2 ||
                box.bottom-box.top !in h*2/3..h*4/3)return output()
            val a=read(box,.12f) ?: return output()
            val b=read(box,.04f) ?: return output()
            val fixed=FundingCellRetry.verified(line.text,target.ali,a,b)
            kapi.ledger.diagnostics.DiagnosticLog.d("OcrRecognizer",
                "stage=FUNDING_CELL result="+if(fixed==null)"UNRESOLVED" else "AGREED")
            if(fixed!=null)edits[line]=fixed
            return output()
        }
        if(!shop.matches(heading) || !MerchantConsensus.specific(heading) && heading !in setOf("美团","京东","淘宝","拼多多","抖音","饿了么"))return finish()
        suspend fun recheck(line:OcrLine,store:Boolean=false) {
            val original=clean(line.text)
            if(store && marketplace.find(original)==null)return
            // A short name needs both high-confidence crops and a complete
            // payment layout. Never reinterpret a short peer, platform or method.
            val short=original.length==3
            if(original.length !in 3..48 || budget<2 || short && (store ||
                !original.all { it in '一'..'鿿' } || !MerchantConsensus.specific(original) ||
                !(("交易成功" in text && "商品说明" in text && "收款方全称" in text) ||
                  ("当前状态" in text && "支付成功" in text && "交易单号" in text))))return
            val a=read(line,.12f,original.takeUnless {uncertain || store || edits.isNotEmpty()}) ?: return
            if(MerchantRetry.confirmed(original,a) || ReceiptLineCascade.corroborates(original,a))return
            val b=read(line,.04f) ?: return
            if(store && MerchantRetry.sameProduct(original,a) && MerchantRetry.sameProduct(original,b))return
            val suggestion=clean(a.text)
            if(store && (marketplace.find(original)?.value!=marketplace.find(suggestion)?.value ||
                marketplace.find(original)?.value!=marketplace.find(clean(b.text))?.value)) {
                uncertain=true
                return
            }
            val complete=("当前状态" in text && "支付成功" in text && "交易单号" in text) ||
                ("交易成功" in text && "商品说明" in text && "收款方全称" in text)
            val result=MerchantRetry.decide(original,a,b,complete && !uncertain,frame) {
                engine().merchantPair(bitmap,tightRow(bitmap,line) ?: line)
            }
            when(result.reason) {
                MerchantRetry.Reason.REVIEW -> uncertain=true
                MerchantRetry.Reason.RECHECKED, MerchantRetry.Reason.AGREED ->
                    result.replacement?.let { edits[line]=it }
                MerchantRetry.Reason.KEEP -> Unit
            }
        }
        if(heading.length>=3 && heading==clean(title.text) && MerchantConsensus.specific(heading)) {
            recheck(title)
            if (title in edits && "当前状态" in text && "交易单号" in text) {
                val company=labels.singleOrNull { header(edits[it] ?: it.text)=="商户全称" }
                if (company!=null && lines.singleOrNull {
                        it.left>company.right && kotlin.math.abs((it.top+it.bottom)-(company.top+company.bottom))<
                            company.bottom-company.top
                    }?.let { WechatMerchantLayout.sameCompany(heading,clean(it.text)) }==true) {
                    // Two close crops of one word cannot outvote two independent rows.
                    edits.remove(title)
                    uncertain=true
                }
            }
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
        return finish()
    }
}
