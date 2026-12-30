package kapi.core.io

import kapi.core.auto.ImportCategoryHints
import kapi.core.finance.*
import org.junit.Test
import org.junit.Assert.*
import java.time.ZoneId

class ImportStatsRegressionTest {
    private val zone=ZoneId.of("Asia/Shanghai")
    private fun preview(text:String)=SmartBillParser.preview(SmartBillParser.inspect(text))
    @Test fun signedBankScreenshotRowsPreserveCentsDatesAndDescriptions() {
        val p=preview("""序号,摘要,币别,钞汇,交易日期,交易金额,账户余额
1,支付机构提现,人民币元,钞,20261009,200.00,289.81
2,汇兑,人民币元,钞,20261010,93.90,383.71
3,ETC通行费,人民币元,钞,20261010,-12.35,371.36
4,ETC通行费,人民币元,钞,20261010,-106.40,264.96
5,ETC通行费,人民币元,钞,20261011,-2.58,262.38
6,ETC通行费,人民币元,钞,20261012,-19.95,242.43
7,ETC通行费,人民币元,钞,20261012,-22.80,219.63
8,ETC通行费,人民币元,钞,20261012,-111.15,108.48
9,ETC通行费,人民币元,钞,20261015,-30.13,78.35
10,ETC通行费,人民币元,钞,20261016,-25.79,52.76""")
        assertEquals(SmartBillParser.SOURCE_BANK_TABLE,p.table.source)
        assertEquals(2,p.issues.size);assertEquals(8,p.rows.size)
        assertEquals(0L,p.incomeMinor);assertEquals(33115L,p.expenseMinor)
        assertEquals("ETC通行费",p.rows[0].note)
        assertEquals("DATE",p.rows[0].timeEvidence!!.precision)
        assertEquals(SmartBillParser.parseTime("2026-10-10",zone),p.rows[0].occurredAt)
        assertNull(p.rows[0].externalKey)
    }
    @Test fun genericUnsignedIncomeStillRequiresDirectionAndCurrenciesStayStrict() {
        assertTrue(preview("交易日期,交易金额,摘要\n20261010,93.90,汇兑").rows.isEmpty())
        assertTrue(preview("序号,摘要,币别,账户余额,交易日期,交易金额\n1,商户,USD,3,20261010,-2").rows.isEmpty())
        assertTrue(preview("序号,摘要,币别,账户余额,交易日期,交易金额\n1,商户,人民币,3,20260230,-2").rows.isEmpty())
    }
    @Test fun unicodeMinusAndCompactDateClockWorkWithoutRounding() {
        val p=preview("日期,金额\n20261010 12:30:45,−１２.３５\n20261010,－2.５８\n20261010,-1.005")
        assertEquals(listOf(1235L,258L),p.rows.map {it.amountMinor});assertEquals(1,p.issues.size)
        assertEquals("SECOND",p.rows[0].timeEvidence!!.precision)
    }
    @Test fun budgetFlagsAndExcludedIncomeHaveDifferentSemantics() {
        val p=preview("日期,类型,金额,计入预算,计入收支\n2026-10-10,支出,12,否,是\n2026-10-10,支出,5,是,是\n2026-10-10,支出,10,否,否\n2026-10-10,支出,0,是,是")
        assertEquals(2,p.rows.size);assertEquals(1700L,p.expenseMinor);assertEquals(1,p.neutral);assertEquals(1,p.issues.size)
        assertTrue(p.rows[0].excludeFromBudget);assertFalse(p.rows[1].excludeFromBudget)
    }
    @Test fun budgetMetadataSurvivesJsonAndCsvAndLegacyCsv() {
        val row=TransferRow(1791609549000,"EXPENSE",1235,account="现金",excludeFromBudget=true)
        assertTrue((LedgerJson.parse(LedgerJson.toJson(listOf(row),0)) as LedgerJson.Parsed.Ok).rows.single().excludeFromBudget)
        assertTrue(preview(LedgerCsv.toCsv(listOf(row),zone)).rows.single().excludeFromBudget)
        assertFalse(preview("时间,收支,金额,商户,分类,账户,转入账户,备注,交易号,时间依据\n2026-10-10,支出,-12.35,,,现金,,,,").rows.single().excludeFromBudget)
    }
    @Test fun categoryDetailRowsReconcileAcrossMonthsAndUncategorized() {
        val original=Entry("o",5000,"EXPENSE","a",1,"food")
        val expense=Entry("e",3000,"EXPENSE","a",2,"food")
        val refund=Entry("r",1200,"INCOME","a",3,"wrong",refundOf="o")
        val neutral=Entry("t",10000,"EXPENSE","a",3,"food",toAccount="b")
        val rows=listOf(expense,refund,neutral,Entry("i",99,"INCOME","a",4,"food"),Entry("d",10,"EXPENSE","a",4,"food",deleted=true),Entry("u",101,"EXPENSE","a",4))
        val all=(rows+original).associateBy {it.id}
        val detail=Finance.categoryEntries(rows,"food",all)
        assertEquals(listOf("r","e"),detail.map {it.id})
        assertEquals(Finance.byCategory(rows,all)["food"],Finance.totals(detail,all).expense)
        assertEquals(listOf("u"),Finance.categoryEntries(rows,null,all).map {it.id})
    }
    @Test fun excludedExpensesAndTheirRefundsDoNotConsumeBudgetButDoMoveBalance() {
        val o=Entry("o",5000,"EXPENSE","a",1,"food",excludeFromBudget=true)
        val r=Entry("r",1000,"INCOME","a",2,refundOf="o")
        val e=Entry("e",3000,"EXPENSE","a",3,"food")
        val all=listOf(o,r,e);val originals=all.associateBy {it.id}
        assertEquals(7000L,Finance.totals(all).expense)
        assertEquals(3000L,Finance.totals(Finance.budgetEntries(all),originals).expense)
        assertEquals(-7000L,Finance.balance("a",0,0,all))
        assertEquals(0L,Finance.totals(Finance.budgetEntries(listOf(r),originals),originals).expense)
    }
    @Test fun repeatedSignedBankImportStillGetsReviewWhenAccountWasChosenOnFirstImport() {
        val row=preview("序号,摘要,币别,交易日期,交易金额,账户余额\n1,ETC通行费,人民币,20261010,-12.35,371.36").rows.single()
        val existing=row.copy(account="银行卡",category="过路费")
        assertEquals(ImportDuplicateMatcher.Reason.SAME_IMPORT_NOTE,ImportDuplicateMatcher(listOf(existing)).suspected(row).single().reason)
        assertTrue(ImportDuplicateMatcher(listOf(existing.copy(occurredAt=row.occurredAt+86400000))).suspected(row).isEmpty())
    }
    @Test fun platformHintsDoNotFabricateCustomCategories() {
        assertEquals("餐饮",ImportCategoryHints.path("餐饮美食",false)!!.major)
        assertNull(ImportCategoryHints.path("待识别的私人类目",false))
        assertNull(ImportCategoryHints.path("餐饮美食",true))
        assertNull(ImportCategoryHints.path("充值缴费",false))
        assertEquals("话费",ImportCategoryHints.path("通讯话费",false)!!.minor)
        assertEquals("工资",ImportCategoryHints.path("工资薪资",true)!!.major)
        assertEquals("数码",ImportCategoryHints.path("数码电器",false)!!.minor)
        assertTrue("快餐" in ImportCategoryHints.aliases("正餐"))
        assertTrue(ImportCategoryHints.placeholder("未分类"))
    }
}
