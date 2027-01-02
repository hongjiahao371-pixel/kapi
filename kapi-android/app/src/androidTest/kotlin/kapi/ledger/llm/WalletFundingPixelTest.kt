package kapi.ledger.llm

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import kapi.ledger.auto.IsolatedOcrConsentRule
import kapi.ledger.llm.OcrRecognizer.OcrLine
import kapi.ledger.llm.OcrRecognizer.OcrText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Synthetic fixtures only. The initial recognition and the visible pixels may disagree. */
class WalletFundingPixelTest {
    @get:Rule val consent=IsolatedOcrConsentRule()

    @Test fun walletBadgeNeedsTwoPixelVotesInTheCorrectRow()=runBlocking<Unit> {
        val bitmap=Bitmap.createBitmap(1080,2160,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bitmap)
        val ink=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.rgb(86,105,150); textSize=48f }
        val badge=Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style=Paint.Style.STROKE; color=Color.LTGRAY; strokeWidth=2f
        }
        try {
            ReceiptLineCascade().use { reader ->
                suspend fun check(qr:Boolean, noise:String, actual:String, expected:String?,
                                  extra:OcrLine?=null, settled:Boolean=true) {
                    val y=if(qr)900 else 1100
                    val label=if(qr)"|支付万式" else "支付方式"
                    val lines=buildList {
                        add(OcrLine(if(qr)"扫二维码付款-给示例" else "示例",280,250,800,298))
                        add(OcrLine("-12.34",400,350,680,418))
                        fun row(left:String,right:String,top:Int) {
                            add(OcrLine(left,80,top,272,top+48))
                            add(OcrLine(right,380,top,620,top+48))
                        }
                        row("当前状态",if(settled)"支付成功" else "待支付",600)
                        row("支付时间","2026年10月08日 18:00:04",if(qr)1100 else 740)
                        if(!qr)row("商品","示例",900)
                        row(label,noise,y)
                        row("交易单号","4500000000202610080000000001",1300)
                        extra?.let { add(it) }
                    }
                    canvas.drawColor(Color.WHITE)
                    canvas.drawText(actual,380f,y+41f,ink)
                    canvas.drawCircle(560f,y+24f,18f,badge)
                    val original=OcrText("",lines.size,lines)
                    val result=WalletLineRefinement.refine(bitmap,original,MerchantRetry.Frame()) {reader}
                    assertEquals(lines.map { line ->
                        when {
                            expected==null -> line
                            line.text==noise -> line.copy(text=expected)
                            line.text==label -> line.copy(text="支付方式")
                            else -> line
                        }
                    },result.lines)
                    reader.finishFrame()
                }
                check(true,"零线通(0","零钱通","零钱通")
                check(false,"零钱通(O","零钱通","零钱通")
                check(true,"零钱线通(0","零钱通","零钱通")
                check(true,"零线通(0","零钱",null)
                check(false,"零线通(0","零钱通+银行卡",null)
                check(false,"零钱通+银行卡","零钱通",null)
                check(true,"零线通(0","零钱通",null,OcrLine("尾号1234",380,983,580,1031))
                check(true,"零线通(0","零钱通",null,OcrLine("付款方式",80,1450,272,1498))
                check(false,"零钱通(O","零钱通",null,settled=false)
            }
        } finally { bitmap.recycle() }
    }
}
