package kapi.ledger.data

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kapi.core.io.*
import kotlin.math.abs

/** Reads embedded text only, locally. Diagonal watermarks and seals cannot contaminate the table. */
object AndroidBankPdfReader {
    fun initialize(context:Context)=PDFBoxResourceLoader.init(context.applicationContext)
    fun inspect(bytes:ByteArray):SmartBillParser.Table {
        require(bytes.size<=BillFileReader.MAX_BYTES) {"PDF 超过 20 MB"}
        PDDocument.load(bytes).use {doc ->
            require(!doc.isEncrypted && doc.currentAccessPermission.canExtractContent()) {"请导出无密码、允许读取文字的银行 PDF"}
            require(doc.numberOfPages in 1..50) {"PDF 页数超过 50 页，请分批导入"}
            val pages=mutableListOf<MutableList<BankPdfTable.Glyph>>();var count=0
            val stripper=object:PDFTextStripper() {
                var rotation=0

                override fun startPage(page:PDPage) {super.startPage(page);rotation=page.rotation;pages+=mutableListOf<BankPdfTable.Glyph>()}
                override fun processTextPosition(t:TextPosition) {
                    require(++count<=500000) {"PDF 文字过多"}
                    val m=t.textMatrix
                    val angle=(Math.toDegrees(kotlin.math.atan2(m.shearY.toDouble(),m.scaleX.toDouble()))+360)%360
                    val delta=abs(angle-rotation)
                    if(minOf(delta,360-delta)<0.05)
                        pages.last()+=BankPdfTable.Glyph(t.unicode,t.xDirAdj,t.yDirAdj,t.widthDirAdj)
                }
            }
            stripper.getText(doc)
            return BankPdfTable.inspect(pages.map {BankPdfTable.Page(it)})
        }
    }
}
