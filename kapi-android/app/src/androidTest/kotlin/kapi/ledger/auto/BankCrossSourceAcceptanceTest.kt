package kapi.ledger.auto

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kapi.core.auto.*
import kapi.core.io.*
import kapi.core.llm.ForeignMoney
import kapi.ledger.data.*
import kapi.ledger.sync.LocalEditWriter
import kapi.ledger.ui.DraftsViewModel
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

/** No device accounts, real payment apps, or production database are used. */
@RunWith(AndroidJUnit4::class)
class BankCrossSourceAcceptanceTest {
    private lateinit var db: KapiDatabase
    private lateinit var editor: LocalEditWriter
    private lateinit var repo: LedgerRepository
    private lateinit var transfer: LedgerImportExport
    private val receipt = requireNotNull(BankReceipt.read("com.icbc",
        "交易详情\n交易金额 -15.50元\n交易时间 2026-06-13 10:25:15\n摘要 微信支付\n商户名称 春晖咖啡\n交易账户 工商银行储蓄卡(1234)\n流水号 202600000001"))
    private val bank = AutoDraftEntity("b","L1",1550,"EXPENSE",receipt.paidAt,"春晖咖啡",
        accountId="testCard",source="A11Y",fingerprint="bank",createdAt=receipt.paidAt+60000,
        originPackage="com.icbc",rawText=receipt.text,note=receipt.memo)
    private val wallet = bank.copy(id="w", fingerprint="wx", originPackage=WechatPaymentResult.PACKAGE,
        accountId="A4", rawText="账单详情\n支付时间 2026-06-13 10:25:15\n付款方式 工商银行储蓄卡(1234)")
    private val row = TransferRow(receipt.paidAt, "EXPENSE", 1550, merchant="春晖咖啡", account="零钱通",
        source=BankBillParser.SOURCE_WECHAT, externalKey="WECHAT_TXN:420000000000001",
        timeEvidence=TransactionTime.Evidence(receipt.paidAt,"PAYMENT"))

    @Before fun start() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "kapi.ledger.verify")
        db = Room.inMemoryDatabaseBuilder(context, KapiDatabase::class.java).build()
        editor = LocalEditWriter(db)
        repo = LedgerRepository(db,editor)
        repo.ensureSeeded()
        db.accountDao().upsertAll(listOf(AccountEntity("testCard","L1","工行(1234)","DEBIT")))
        transfer = LedgerImportExport(db,editor)
    }

    @After fun finish() { if (::db.isInitialized) db.close() }

    private suspend fun preview() = transfer.preview(SmartBillParser.Preview(
        SmartBillParser.Table(listOf("金额"),emptyList(),emptyMap(),row.source),listOf(row),emptyList(),0,0,0))

    @Test fun oppositeDraftsBlockEachOthersShortcutsInBothOrders() = runBlocking<Unit> {
        assertEquals("testCard",BankCrossSource.account(db,"L1",receipt))
        for ((a,b) in listOf(bank to wallet, wallet to bank)) {
            db.autoDraftDao().upsert(a)
            val next = BankCrossSource.review(db,b) { _,_ -> true }
            assertTrue(CaptureEntryPolicy.weakMatch(next))
            assertTrue(CaptureEntryPolicy.weakMatch(requireNotNull(db.autoDraftDao().byId(a.id))))
            assertNull(next.likelyDuplicateOf)
            db.autoDraftDao().delete(a.id)
        }
        assertEquals(0,db.txnDao().allNotDeleted().size)
    }

    @Test fun walletDebitingTheActualCardPreservesReviewAndRejectsContradictions() = runBlocking<Unit> {
        for ((pkg, channel) in listOf(WechatPaymentResult.PACKAGE to "微信支付", AlipayPaymentResult.PACKAGE to "支付宝")) {
            val debit = bank.copy(rawText=receipt.text.replace("微信支付", channel), note=channel)
            val paid = wallet.copy(originPackage=pkg, accountId=debit.accountId,
                rawText="账单详情\n支付时间 2026-06-13 10:25:15\n付款账户 工行借记卡(1234)")
            for ((first, second) in listOf(debit to paid, paid to debit)) {
                db.autoDraftDao().upsert(first)
                val otherCard=second.copy(accountId=null, rawText=second.rawText!!.replace("(1234)","(9876)"))
                assertEquals(otherCard,BankCrossSource.review(db,otherCard) { _,_ -> true })
                assertEquals(first,db.autoDraftDao().byId(first.id))
                val checked=BankCrossSource.review(db,second) { _,_ -> true }
                assertTrue(CaptureEntryPolicy.weakMatch(checked))
                assertTrue(CaptureEntryPolicy.weakMatch(requireNotNull(db.autoDraftDao().byId(first.id))))
                assertNull(checked.likelyDuplicateOf)
                db.autoDraftDao().upsert(checked)
                assertEquals(checked,BankCrossSource.review(db,checked) { _,_ -> true })
                assertEquals(2,db.autoDraftDao().count())
                db.autoDraftDao().delete(first.id)
                db.autoDraftDao().delete(second.id)
            }
        }
        assertEquals(0,db.txnDao().allNotDeleted().size)
    }

    @Test fun identifiedCnyAndBankDraftsRemainSeparatePendingComparisonInBothOrders() = runBlocking<Unit> {
        val debit = bank.copy(rawText=receipt.text.replace("微信支付", "云闪付"), note="云闪付")
        val card = "工商银行储蓄卡[1234]"
        val time = "2026-06-13 10:25:15"
        for (raw in listOf(
            "银联交易详情\n-¥15.50\n收款方 春晖咖啡\n卡号 $card\n交易时间 $time\n订单金额 ¥15.50\n交易类别 消费\n受理网络 银联",
            "云闪付交易详情\n-¥15.50\n当前状态 交易成功\n订单金额 ¥15.50\n收款方 春晖咖啡\n付款方式 $card\n订单描述 堂食\n订单时间 $time\n订单编号 202606130000000000001\n商户订单号 202606130000000000002",
        )) {
            val local = requireNotNull(ForeignReceipt.automaticCny(raw))
            val union = wallet.copy(originPackage=UnionPayReceipt.PACKAGE, accountId=null,
                rawText=raw, currencyConversionJson=local.encode(), fingerprint="union")
            assertFalse(BankCrossSource.similarDrafts(debit, union.copy(rawText=raw.replace("1234","9876"))))
            assertFalse(BankCrossSource.similarDrafts(debit, union.copy(currencyConversionJson=local.copy(baseAmountMinor=1551).encode())))
            assertFalse(BankCrossSource.similarDrafts(debit, union.copy(currencyConversionJson=
                ForeignMoney.settled("USD","2.10",1550,"2026-06-13").encode())))
            for ((first,second) in listOf(debit to union, union to debit)) {
                db.autoDraftDao().upsert(first)
                val checked = BankCrossSource.review(db,second) { _,_ -> true }
                assertTrue(CaptureEntryPolicy.weakMatch(checked))
                assertTrue(CaptureEntryPolicy.weakMatch(requireNotNull(db.autoDraftDao().byId(first.id))))
                assertNull(checked.likelyDuplicateOf)
                db.autoDraftDao().upsert(checked)
                assertEquals(2,db.autoDraftDao().count())
                assertEquals(local.encode(),db.autoDraftDao().byId(union.id)?.currencyConversionJson)
                db.autoDraftDao().delete(first.id)
                db.autoDraftDao().delete(second.id)
            }
        }
        assertEquals(0,db.txnDao().allNotDeleted().size)
    }

    @Test fun bankConfirmationPreservesIdentityAndBlocksStaleFilePreview() = runBlocking<Unit> {
        val before = preview()
        db.autoDraftDao().upsert(bank)
        val vm = DraftsViewModel(db,repo,editor,{"test"})
        withContext(Dispatchers.Main) { vm.confirm(bank) }
        withTimeout(8000) { while (vm.busy.value) delay(10) }
        assertFalse(vm.feedback.value,vm.feedbackIsError.value)
        val posted = db.txnDao().allNotDeleted().single()
        assertEquals("BANK_TXN:工商银行:202600000001",posted.externalKey)
        assertEquals(BankScreenMatch.SOURCE,posted.source)
        assertEquals("testCard",posted.accountId)
        assertEquals(LedgerImportExport.Match.SUSPECTED,preview().candidates.single().match)
        assertEquals(0,(transfer.commit(before,setOf(0),null,"test") as LedgerImportExport.ImportResult.Ok).added)
        assertEquals(posted.id,BankCrossSource.review(db,wallet){ _,_ -> true }.likelyDuplicateOf)
        val sameCard=wallet.copy(accountId=posted.accountId)
        assertEquals(posted.id,BankCrossSource.review(db,sameCard){ _,_ -> true }.likelyDuplicateOf)
        val differentCard=wallet.copy(accountId=null,rawText=wallet.rawText!!.replace("(1234)","(9876)"))
        assertEquals(differentCard,BankCrossSource.review(db,differentCard){ _,_ -> true })
        val genericHits = listOf(posted.id)
        for (pkg in listOf(WechatPaymentResult.PACKAGE, AlipayPaymentResult.PACKAGE)) {
            suspend fun hits(method:String) = BankCrossSource.filterPosted(db,genericHits,"付款账户 $method",pkg,"EXPENSE")
            assertEquals(genericHits,hits("工商银行储蓄卡(1234)"))
            assertEquals(genericHits,hits("银行卡"))
            assertTrue(hits("工行借记卡(9876)").isEmpty())
            assertTrue(hits("建行借记卡(1234)").isEmpty())
            assertTrue(hits("工行信用卡(1234)").isEmpty())
        }
        val credit=wallet.copy(accountId=null,rawText=wallet.rawText!!.replace("储蓄卡","信用卡"))
        assertEquals(credit,BankCrossSource.review(db,credit){ _,_ -> true })
        assertEquals(wallet,BankCrossSource.review(db,wallet){ _,_ -> false })
        assertEquals(posted,db.txnDao().allNotDeleted().single())
    }

    @Test fun fileFirstAndLateArrivingFilesBothLinkToAPendingDraft() = runBlocking<Unit> {
        db.autoDraftDao().upsert(bank)
        val p = preview()
        assertEquals(1,(transfer.commit(p,setOf(0),null,"test",true) as LedgerImportExport.ImportResult.Ok).added)
        val payment = db.txnDao().allNotDeleted().single()
        val checked = requireNotNull(db.autoDraftDao().byId(bank.id))
        assertEquals(payment.id, checked.likelyDuplicateOf)
        assertTrue(CaptureEntryPolicy.weakMatch(checked))
        assertEquals(checked,BankCrossSource.review(db,bank){ _,_ -> true })
        val elsewhere = bank.copy(ledgerId="L2")
        assertEquals(elsewhere,BankCrossSource.review(db,elsewhere){ _,_ -> true })
        assertEquals(0,(transfer.commit(p,setOf(0),null,"test") as LedgerImportExport.ImportResult.Ok).added)
        assertEquals(payment,db.txnDao().allNotDeleted().single())
    }

    @Test fun correctingBankCategoryPreservesBothLearningAndReviewWithoutSerial() = runBlocking<Unit> {
        val target = db.categoryDao().allForPush().first { it.ledgerId=="L1" && it.kind=="EXPENSE" && !it.deleted }
        val posted=editor.createTransaction(amountMinor=bank.amountMinor, direction=bank.direction,
            accountId="testCard", occurredAt=bank.occurredAt, ledgerId="L1", deviceId="test",
            merchant=bank.merchant, note=bank.note, source=BankScreenMatch.SOURCE)
        assertTrue(PersonalCategoryLearning(db).samples("L1").isEmpty())
        assertTrue(editor.editField(posted.id,"category_id","\"${target.id}\"","test"))
        assertEquals(posted.id,PersonalCategoryLearning(db).samples("L1").single().id)
        assertEquals(posted.id,BankCrossSource.review(db,wallet){ _,_ -> true }.likelyDuplicateOf)
        assertEquals(LedgerImportExport.Match.SUSPECTED,preview().candidates.single().match)
        assertEquals(1,db.txnDao().allNotDeleted().size)
    }
}
