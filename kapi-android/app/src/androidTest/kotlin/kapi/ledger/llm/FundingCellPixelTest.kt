package kapi.ledger.llm

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import kapi.ledger.auto.IsolatedOcrConsentRule
import kapi.ledger.llm.OcrRecognizer.OcrLine
import kapi.ledger.llm.OcrRecognizer.OcrText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Only local synthetic pixels. Inject a one-glyph first-pass error while keeping
 * the actual image and the production recognition sessions independent of it. */
class FundingCellPixelTest {
    @get:Rule val consent=IsolatedOcrConsentRule()

    @Test fun originalImageCanCorrectADamagedMethodButNeverSelectAnotherCard()=runBlocking<Unit> {
        val bitmap=Bitmap.createBitmap(1440,3000,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bitmap)
        val ink=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.BLACK; textSize=56f }
        try {
            ReceiptLineCascade().use { engine ->
                suspend fun check(ali:Boolean,noise:String,visible:String,expected:String,extra:OcrLine?=null) {
                    canvas.drawColor(Color.WHITE)
                    val w=ink.measureText(visible).toInt()
                    canvas.drawText(visible,480f,1248f,ink)
                    val cell=OcrLine(noise,480,1200,480+w,1256)
                    val lines=buildList {
                        add(OcrLine("示例",660,410,780,466))
                        add(OcrLine("-23.56",570,520,870,620))
                        fun pair(key:String,text:String,y:Int) {
                            add(OcrLine(key,80,y,304,y+56))
                            add(OcrLine(text,480,y,1260,y+56))
                        }
                        if(ali)add(OcrLine("交易成功",600,700,840,756))
                        else pair("当前状态","支付成功",700)
                        pair("支付时间","2026年10月25日 12:18:29",880)
                        if(!ali)pair("商品","测试餐饮",1050)
                        add(OcrLine(if(ali)"付款方式" else "支付方式",80,1200,304,1256))
                        add(cell)
                        extra?.let(::add)
                        if(ali)pair("商品说明","测试餐饮",1470)
                        pair(if(ali)"交易号" else "交易单号","202610251234560000000001",1660)
                    }
                    val raw=OcrText("",lines.size,lines)
                    val result=WalletLineRefinement.refine(bitmap,raw,MerchantRetry.Frame()){engine}
                    engine.finishFrame()
                    assertEquals("ali=$ali initial=$noise image=$visible",expected,result.lines[lines.indexOf(cell)].text)
                    assertEquals(lines.map { if(it===cell)it.copy(text=expected) else it },result.lines)
                }
                val broken="招商银衍储蓄卡(0123)"
                val card="招商银行储蓄卡(0123)"
                check(false,broken,card,card)
                check(true,"余领宝","余额宝","余额宝")
                check(true,broken,"招商银行储蓄卡(0124)",broken)
                check(false,broken,"招商银行信用卡(0123)",broken)
                check(true,broken,card,broken,OcrLine("另付余额",480,1320,704,1376))
                check(false,card,"招商银行信用卡(0123)",card)
                check(true,"余领宝","余额宝+花呗","余领宝")
            }
        } finally { bitmap.recycle() }
    }
}
