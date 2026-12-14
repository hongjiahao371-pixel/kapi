package kapi.core.io

import org.junit.Test
import org.junit.Assert.*
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

class ArchiveCompatibilityTest {
    // Synthetic stream-style ZIP: STORED directories/files with EXT descriptors,
    // the packing convention in the runtime iCost sample. No personal fixture.
    private fun archive(corrupt:Boolean=false,count:Int=2,size:Long?=null):ByteArray {
        val out=ByteArrayOutputStream();val directory=ByteArrayOutputStream()
        fun ByteArrayOutputStream.le(v:Long,n:Int){repeat(n){write((v shr (8*it)).toInt() and 255)}}
        fun entry(name:String,data:ByteArray){
            val offset=out.size();val nameBytes=name.toByteArray();val crc=CRC32().apply {update(data)}.value
            out.le(0x04034b50,4);out.le(20,2);out.le(0x808,2);out.le(0,2);out.le(0,4)
            out.le(0,4);out.le(0,4);out.le(0,4);out.le(nameBytes.size.toLong(),2);out.le(0,2)
            out.write(nameBytes);out.write(data)
            out.le(0x08074b50,4);out.le(crc,4);out.le(data.size.toLong(),4);out.le(data.size.toLong(),4)
            directory.le(0x02014b50,4);directory.le(20,2);directory.le(20,2);directory.le(0x808,2);directory.le(0,2);directory.le(0,4)
            directory.le(if(corrupt && data.isNotEmpty()) crc xor 1 else crc,4);directory.le(data.size.toLong(),4);directory.le(size ?: data.size.toLong(),4)
            directory.le(nameBytes.size.toLong(),2);directory.le(0,2);directory.le(0,2);directory.le(0,2);directory.le(0,2);directory.le(0,4);directory.le(offset.toLong(),4);directory.write(nameBytes)
        }
        entry("xl/media/",byteArrayOf())
        entry("bill.csv","日期,类型,金额\n2026-10-10,支出,-12.300".toByteArray())
        val offset=out.size();out.write(directory.toByteArray())
        out.le(0x06054b50,4);out.le(0,2);out.le(0,2);out.le(count.toLong(),2);out.le(count.toLong(),2)
        out.le(directory.size().toLong(),4);out.le(offset.toLong(),4);out.le(0,2)
        return out.toByteArray()
    }
    @Test fun storedEntriesWithDescriptorsAreReadable() {
        val p=SmartBillParser.preview(BillFileReader.inspect(archive()))
        assertEquals(1,p.rows.size);assertEquals(1230L,p.expenseMinor);assertTrue(p.issues.isEmpty())
    }
    @Test fun corruptContentCannotBecomeAValidBill(){assertTrue(runCatching {BillFileReader.inspect(archive(corrupt=true))}.isFailure)}
    @Test fun oversizedArchiveMetadataRejectedBeforeReading(){assertTrue(runCatching {BillFileReader.inspect(archive(size=BillFileReader.MAX_BYTES+1L))}.isFailure)}
    @Test fun excessiveDirectoryCountRejected(){assertTrue(runCatching {BillFileReader.inspect(archive(count=513))}.isFailure)}
    @Test fun truncatedDirectoryRejected(){
        listOf(4,10,20,archive().size-1).forEach {length ->assertTrue(runCatching {BillFileReader.inspect(archive().copyOf(length))}.isFailure)}
    }
    @Test fun icostSignatureKeepsSignedDecimalsCategoryAndLedgerContext() {
        val header="日期,类型,金额,一级分类,二级分类,账户1,账户2,备注,货币,标签,账本,位置,退款,优惠,手续费,图片链接1,图片附件1"
        val p=SmartBillParser.preview(SmartBillParser.inspect(header+"\n2026/10/10 13:19:09,支出,-12.300,餐饮,午餐,,,验收,CNY,,测试账本,,,,,,"))
        assertEquals("iCost",p.sourceName);assertTrue(p.issues.isEmpty());assertEquals(1230L,p.expenseMinor)
        assertEquals("餐饮/午餐",p.rows.single().category);assertNull(p.rows.single().account)
        assertTrue(p.rows.single().note!!.contains("账本：测试账本"))
    }
    @Test fun unknownDiscountSemanticsRequireReview() {
        val p=SmartBillParser.preview(SmartBillParser.inspect("日期,类型,金额,优惠\n2026-10-10,支出,-20.000,5"))
        assertTrue(p.rows.isEmpty());assertEquals(1,p.issues.size)
    }
}
