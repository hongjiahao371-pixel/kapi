package kapi.ledger.data

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kapi.core.llm.Direction
import kapi.core.llm.TransactionDraft
import kapi.ledger.sync.LocalEditWriter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.After
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class BillScreenshotFieldsTest {
    private lateinit var db:KapiDatabase
    private val now=LocalDateTime.of(2026,10,10,22,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val text="大米先生\n-14.75\n当前状态 支付成功\n支付时间 2026年10月10日12:10:30\n商品 【称重】示例中心店\n支付方式 零钱"
    private val draft=TransactionDraft(1475,Direction.EXPENSE,merchant="大米先生",confidence=0.55)
    @Before fun setup()=runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName=="kapi.ledger.verify")
        db=Room.inMemoryDatabaseBuilder(context,KapiDatabase::class.java).build()
        LedgerRepository(db,LocalEditWriter(db)).ensureSeeded()
        Unit
    }
    @After fun finish(){db.close()}
    private suspend fun suggest(raw:String=text,d:TransactionDraft=draft)=suggestBillScreenshot(db,"L1",d,raw,true,now)
    @Test fun photoAccountUsesTheSameBankAndCardConstraints()=runBlocking<Unit> {
        val writer=LocalEditWriter(db)
        val card=requireNotNull(db.accountDao().byId("A2"))
        writer.saveAccount(card.copy(name="招行 1234"),"fixture")
        assertEquals("A2",suggest(text.replace("零钱","招商银行借记卡(1234)")).accountId)
        assertNull(suggest(text.replace("零钱","招商银行信用卡(1234)")).accountId)
        assertNull(suggest(text.replace("支付方式 零钱","")).accountId)
        assertNull(suggest(text.replace("零钱","微信支付")).accountId)
        assertTrue(db.txnDao().allNotDeleted().isEmpty())
    }
    @Test fun knownBillSuggestsAllFieldsWithoutWritingAnything()=runBlocking {
        val bills=db.txnDao().allIncludingDeleted();val accounts=db.accountDao().allForPush();val categories=db.categoryDao().allForPush()
        val s=suggest()
        assertEquals("餐饮/正餐",s.categoryPath);assertEquals("A4",s.accountId);assertEquals("微信",s.accountName)
        assertEquals("零钱",s.paymentMethod)
        assertEquals(LocalDateTime.of(2026,10,10,18,48,50).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),s.draft.occurredAt)
        assertEquals("PAYMENT",s.time.source);assertFalse(s.time.requiresReview)
        assertEquals(bills,db.txnDao().allIncludingDeleted());assertEquals(accounts,db.accountDao().allForPush());assertEquals(categories,db.categoryDao().allForPush())
    }
    @Test fun walletReceiptsSharePlatformButRetainPaymentMethod()=runBlocking {
        for ((method,id) in listOf("零钱" to "A4","零钱通" to "A4","余额" to "A3",
            "账户余额" to "A3","余额宝" to "A3","花呗" to "A10")) {
            val expense=suggest(text.replace("零钱",method))
            assertEquals(method,id,expense.accountId)
            assertEquals(method,expense.paymentMethod)
            val refund=suggest("退款方式 $method",draft.copy(direction=Direction.INCOME))
            assertEquals(method,id,refund.accountId)
        }
        assertNull(suggest("支付方式 零钱线通").accountId)
        assertTrue(db.txnDao().allIncludingDeleted().isEmpty())
    }
    @Test fun ocrPaymentRepairLeavesOtherFieldsAndMixedPaymentsAlone()=runBlocking {
        for (method in listOf("余颖宝>", "余颜宝>", "余领宝〉")) {
            val raw=text.replace("零钱",method)
            val s=suggest(raw)
            assertEquals("余额宝",s.paymentMethod)
            assertEquals("A3",s.accountId)
            assertEquals("大米先生",s.draft.merchant)
            assertEquals(raw,s.evidenceText)
        }
        for (method in listOf("余颖宝便利店","余颜宝+花呗","余额宝+银行卡","余领宝信用卡(1234)")) {
            assertNull(method,suggest(text.replace("零钱",method)).accountId)
        }
        assertNull(suggest("商品说明 余颜宝>").accountId)
        assertTrue(db.txnDao().allIncludingDeleted().isEmpty())
    }
    @Test fun walletSuggestionsStayInTheirOwnFamilySpace()=runBlocking {
        val family="family:one:L1"
        suspend fun account(ledger:String)=suggestBillScreenshot(db,ledger,draft,text,true,now).accountId
        assertNull(account(family))
        db.accountDao().upsertAll(listOf(AccountEntity("family:one:A4",family,"微信","DEBIT")))
        assertEquals("family:one:A4",account(family))
        assertNull(account("family:two:L1"))
        assertEquals("A4",account("L1"))
    }
    @Test fun explicitUserRuleOverridesBuiltinAndCloudCategory()=runBlocking {
        val other=db.categoryDao().allForPush().single {it.name=="其他" && it.parentId==null && it.kind=="EXPENSE"}
        db.categoryRuleDao().upsert(CategoryRuleEntity("custom","L1","MERCHANT","大米先生",other.id,0))
        assertEquals(other.id,suggest(d=draft.copy(category="餐饮/正餐")).categoryId)
    }
    @Test fun automaticGuessesDoNotTeachThemselvesButManualCorrectionsDo()=runBlocking {
        val other=db.categoryDao().allForPush().single {it.name=="其他" && it.parentId==null && it.kind=="EXPENSE"}
        val rows=(1..3).map {TxnEntity("s$it","L1",1475,"EXPENSE","A4",categoryId=other.id,occurredAt=now,merchant="大米先生",source="LOCAL_FALLBACK")}
        db.txnDao().upsertAll(rows);assertEquals("餐饮/正餐",suggest().categoryPath)
        // Three copies of one payment must not teach a preference.
        db.txnDao().upsertAll(rows.map {it.copy(source="MANUAL")})
        assertEquals("餐饮/正餐",suggest().categoryPath)
        db.txnDao().upsertAll(rows.mapIndexed {i,row -> row.copy(source="MANUAL",occurredAt=now-i*60_000L)})
        assertEquals(other.id,suggest().categoryId)
    }
    @Test fun unknownFieldsAndPhoneClockStayExplicitlyUncertain()=runBlocking {
        val s=suggest("13:24\n全部账单\n未知商户\n-14.75\n当前状态 支付成功",draft.copy(merchant="未知商户"))
        assertNull(s.categoryId);assertNull(s.accountId);assertEquals("READ_TIME",s.time.source);assertTrue(s.time.requiresReview)
        assertEquals(now,s.draft.occurredAt)
    }
    @Test fun dateOnlyAndMalformedDatesRequireReview()=runBlocking {
        val date=suggest(text.replace("2026年10月10日12:10:30","2026-10-09"))
        assertEquals("DATE",date.time.precision);assertTrue(date.time.requiresReview)
        val invalid=suggest(text.replace("2026年10月10日12:10:30","2026-13-40 26:71:92"))
        assertTrue(invalid.time.requiresReview);assertEquals("READ_TIME",invalid.time.source)
    }
    @Test fun onlyAnUnambiguousDebitCanUseTheGenericCard()=runBlocking {
        val bank=suggest(text.replace("支付方式 零钱","商品备注 零钱\n支付方式 招商银行储蓄卡(1234)"))
        assertEquals("A2",bank.accountId)
        assertNull(suggest(text.replace("零钱","招商银行信用卡(1234)")).accountId)
        assertNull(suggest(text.replace("零钱","银行卡")).accountId)
        val debit=requireNotNull(db.accountDao().byId("A2"))
        LocalEditWriter(db).saveAccount(debit.copy(id="extra",name="工行储蓄卡 5678"),"fixture")
        assertNull(suggest(text.replace("零钱","招商银行储蓄卡(1234)")).accountId)
        val row=db.accountDao().byId("A4")!!;db.accountDao().update(row.copy(hidden=true))
        assertNull(suggest().accountId)
    }
    @Test fun otherLedgerAndExpenseRulesCannotSupplyAnIncomeCategory()=runBlocking {
        val s=suggest(d=draft.copy(direction=Direction.INCOME))
        assertNull(s.categoryId);assertNull(s.accountId)
        val other=suggestBillScreenshot(db,"other-ledger",draft,text,true,now)
        assertNull(other.categoryId)
    }
}
