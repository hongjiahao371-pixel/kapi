package kapi.nasimport

import kapi.core.io.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import org.junit.Assert.*
import java.io.File
class BankPdfReaderTest {
    @Test fun suppliedBankPdfEveryPageBalancesAndSafeRowsMatchIndependentReader() {
        val path=System.getProperty("bankPdfFixture")
        assumeTrue(!path.isNullOrBlank())
        val table=BankPdfReader.inspect(File(path).readBytes())
        assertEquals(6,table.sheetReports.size);assertEquals(128,table.records.size)
        val preview=SmartBillParser.preview(table)
        assertEquals(83,preview.rows.size);assertEquals(45,preview.issues.size)
        assertEquals(3,preview.rows.count {it.direction=="INCOME"})
        assertTrue(preview.rows.all {it.merchant==null && it.externalKey!!.startsWith("BANK_ICBC:")})
        assertEquals(83,preview.rows.map {it.externalKey}.toSet().size)
        assertEquals(table, BankPdfReader.inspect(File(path).readBytes()))
        val matches=NasImportMain.execute(NasImportMain.Request("match",ledgerId="L1",rows=preview.rows,
            existing=preview.rows.mapIndexed {i,r ->NasImportMain.Existing("existing-$i","L1",false,r)}))
        assertTrue(matches.candidates.all {it.match=="DUPLICATE"})
    }
}
