package kapi.core.io
import org.junit.Assert.*
import org.junit.Test
class ImportReviewTest {
    private val text="支付宝账单\n交易时间,交易分类,收/支,金额,交易订单号\n不是时间,交通出行,支出,15.9,123456789012\n2026-10-10 12:00,餐饮美食,支出,1.005,123456789013"
    @Test fun correctionIsImmutableAndRevalidatesEveryRow() {
        val original=SmartBillParser.inspect(text)
        val timeFixed=ImportReview.repair(original,1,mapOf(SmartBillParser.Field.TIME to "2026-10-10 12:00"))
        assertEquals("不是时间",original.records[0][0]);assertEquals(1,timeFixed.rows.size);assertEquals(1590L,timeFixed.rows.single().amountMinor)
        assertEquals("交通出行",timeFixed.rows.single().category);assertEquals(1,timeFixed.issues.size)
        val both=ImportReview.repair(timeFixed.table,2,mapOf(SmartBillParser.Field.AMOUNT to "1.80"))
        assertEquals(2,both.rows.size);assertEquals(1770L,both.expenseMinor);assertTrue(both.issues.isEmpty())
        val invalid=ImportReview.repair(both.table,2,mapOf(SmartBillParser.Field.AMOUNT to "-1.005"))
        assertEquals(1,invalid.rows.size);assertEquals(1,invalid.issues.size)
    }
    @Test fun repairCannotChangeIdentityOrBypassDirectionAndCurrency() {
        val table=SmartBillParser.inspect(text)
        assertTrue(runCatching {ImportReview.repair(table,0,mapOf(SmartBillParser.Field.TIME to "2026-10-10"))}.isFailure)
        assertTrue(runCatching {ImportReview.repair(table,1,mapOf(SmartBillParser.Field.ID to "other"))}.isFailure)
        val t=SmartBillParser.inspect("日期,收支,金额,币种\n2026-10-10,收入,-1,USD")
        val p=ImportReview.repair(t,1,mapOf(SmartBillParser.Field.CURRENCY to "CNY"))
        assertTrue(p.rows.isEmpty());assertFalse(p.issues.isEmpty())
    }
    @Test fun duplicateCorrectionIsCheckedAndSelectedMoneyIsExact() {
        val t=SmartBillParser.inspect("日期,收支,金额,交易号\n2026-10-10,支出,0.29,ALIPAY_TXN:123456789012\n错误,支出,0.29,ALIPAY_TXN:123456789012")
        val p=ImportReview.repair(t,2,mapOf(SmartBillParser.Field.TIME to "2026-10-10"))
        assertEquals(1,p.rows.size);assertEquals(1,p.duplicates)
        val rows=listOf(TransferRow(1,"INCOME",29),TransferRow(2,"EXPENSE",1590),TransferRow(3,"EXPENSE",500,toAccount="银行卡"))
        assertEquals(29L to 1590L,ImportReview.totals(rows,setOf(0,1,2)))
        assertTrue(runCatching {ImportReview.totals(rows,setOf(3))}.isFailure)
    }
}
