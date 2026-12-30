package kapi.ledger.auto

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kapi.core.auto.*
import kapi.core.io.BankBillParser
import kapi.core.io.ImportReview
import kapi.core.io.SmartBillParser
import kapi.core.io.TransferRow
import kapi.ledger.data.*
import kapi.ledger.privacy.PrivacyAccess
import kapi.ledger.sync.LocalEditWriter
import kapi.ledger.ui.DraftsViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

/** Synthetic receipts only. Neither the database nor the replay cache belongs to the installed ledger. */
@RunWith(AndroidJUnit4::class)
class CategoryChannelAcceptanceTest {
    private lateinit var db: KapiDatabase
    private lateinit var writer: LocalEditWriter
    private lateinit var repo: LedgerRepository
    private lateinit var store: AutoBookStore
    private lateinit var prefs: Context
    private var priorPrivacy: Boolean? = null
    private val prefix = "category-${UUID.randomUUID()}-"
    private val merchant = "示例馄饨店"
    private val bank = "com.bankcomm.Bankcomm"
    private val serial = "0000000000000000000000000001011"

    @Before fun setup() = runBlocking<Unit> {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        check(base.packageName == "kapi.ledger.verify")
        prefs = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences(prefix + name, mode)
        }
        priorPrivacy = PrivacyAccess.allowed
        PrivacyAccess.update(true)
        db = Room.inMemoryDatabaseBuilder(base, KapiDatabase::class.java).build()
        writer = LocalEditWriter(db)
        repo = LedgerRepository(db, writer)
        repo.ensureSeeded()
        store = AutoBookStore(prefs).apply {
            accessibilityEnabled = true
            bankDetailsEnabled = true
            autoBookEligibleDrafts = false
            autoPostHighConfidence = false
        }
        db.accountDao().upsertAll(listOf(AccountEntity("card", "L1", "交通银行信用卡(5678)", "CREDIT")))
    }

    @After fun tearDown() {
        if (::db.isInitialized) db.close()
        priorPrivacy?.let { PrivacyAccess.update(it) }
        if (::prefs.isInitialized) {
            prefs.deleteSharedPreferences(prefix + "kapi_auto")
            prefs.deleteSharedPreferences(prefix + "import-category-mapping-v1")
        }
    }

    private fun pipeline(cache: AutoBookStore = store) = AutoCapturePipeline(db, repo, writer, cache) { "category-test" }
    private fun input(pkg: String, raw: String) = AutoCapturePipeline.CaptureInput(
        AutoBook.CaptureChannel.A11Y, pkg, raw, System.currentTimeMillis()
    )
    private fun bankInput(name: String) = input(bank, listOf(
        "支付宝-$name", "￥", "31.56", "已入账", "信用卡", "交通银行信用卡 尾号 5678",
        "交易模式", "消费", "入账金额", "¥31.56", "积分", "31积分", "交易时间", "2025.02.03 09:14:15",
        "入账日期", "2025.02.05", "交易流水号", serial, "信用卡账单"
    ).joinToString("\n"))

    private suspend fun decision(d: AutoDraftEntity) = AutoCategory.decision(
        db, d.ledgerId, d.merchant, CaptureEntryPolicy.categoryText(d), d.direction, d.accountId
    )

    @Test fun everyBuiltinPathExistsOnceAfterRepeatedSeeding() = runBlocking<Unit> {
        repo.ensureSeeded()
        val categories = db.categoryDao().allForPush().filter { !it.deleted && it.ledgerId == "L1" }
        for (kind in listOf("INCOME", "EXPENSE")) {
            val rows = categories.filter { it.kind == kind }
            for (major in CategoryRules.majors(kind == "INCOME")) {
                val parents = rows.filter { it.parentId == null && it.name == major }
                assertEquals("$kind $major", 1, parents.size)
                if (kind == "EXPENSE") for (minor in CategoryRules.minors(major)) {
                    assertEquals("$major / $minor", 1, rows.count { it.parentId == parents.single().id && it.name == minor })
                }
            }
        }
    }

    @Test fun sameMerchantAcrossFourChannelsKeepsOneDraftPerDistinctReceipt() = runBlocking<Unit> {
        val receipts = listOf(
            input(WechatPaymentResult.PACKAGE, "账单详情\n$merchant\n-16.00\n当前状态 支付成功\n支付时间 2025-06-13 10:25:18\n" +
                "商品 消费\n商户全称 ${merchant}有限公司\n收单机构 某某支付服务有限公司\n支付方式 零钱通\n交易单号 4500000000202506130000000001\n商户单号 SHOP1234567890121"),
            input(AlipayPaymentResult.PACKAGE, "账单详情\n商户全称：$merchant\n-29.00\n交易成功\n支付时间 2025-10-14 10:15:20\n" +
                "付款方式 支付宝余额\n商品说明 消费\n交易号 2025101422001234567890999999"),
            input(UnionPayReceipt.PACKAGE, "银联交易详情\n财付通(银联云闪付)\n-¥34.87\n优惠信息 银联优惠-¥0.13\n收款方 $merchant\n" +
                "卡号 招商银行银联储蓄卡[3456]\n交易时间 2025-03-05 12:00:00\n订单金额 ¥35.00\n交易类别 消费\n受理网络 银联"),
            bankInput(merchant)
        )
        val reader = pipeline()
        val snapshot = AutoCategory.snapshot(db, "L1")
        for ((index, receipt) in receipts.withIndex()) {
            repeat(2) { reader.capture(receipt) }
            val drafts = db.autoDraftDao().observeAll().first()
            assertEquals(receipt.originPackage, index + 1, drafts.size)
            val d = drafts.single { it.originPackage == receipt.originPackage }
            assertEquals(receipt.originPackage, merchant, d.merchant)
            if (d.originPackage == bank) assertEquals("消费 · 支付宝", d.note)
            val choice = decision(d)
            assertEquals("${d.originPackage} $choice", "餐饮 / 正餐", choice.categoryId?.let(snapshot::path))
            assertEquals(choice.categoryId, choice.candidates.first().categoryId)
            assertFalse(choice.needsReview)
        }
        assertTrue(db.txnDao().allIncludingDeleted().isEmpty())
    }

    @Test fun unionPayOrderAndNetworkViewsShareOneReviewedConsumption() = runBlocking<Unit> {
        val pkg = UnionPayReceipt.PACKAGE
        val payee = "云杉示例门店"
        val card = "招商银行银联储蓄卡[9876]"
        val appPage = listOf(
            "返回", "云闪付交易详情", "客服按钮", "财付通(银联云闪付)", "-¥34.87",
            "优惠信息", "云闪付立减至高9.9元，招行储蓄卡日享1笔-¥0.13", "当前状态", "交易成功",
            "订单金额", "¥35.00", "收款方", payee, "付款方式", card, "订单描述", "【堂食】_示例广场",
            "订单时间", "2025年07月18日 12:35:46", "订单编号", "100000000000000000001",
            "商户订单号", "200000000000000000002", "在此商户的交易"
        ).joinToString("\n")
        val networkPage = "银联交易详情\n财付通(银联云闪付)\n-¥34.87\n优惠信息 银联优惠-¥0.13\n" +
            "收款方 $payee\n卡号 $card\n交易时间 2025-07-18 12:35:46\n订单金额 ¥35.00\n交易类别 消费\n受理网络 银联"
        val accounts = db.accountDao().allForPush()
        val reader = pipeline()
        // Check before a good capture so duplicate suppression cannot mask a false positive.
        val conflict = reader.capture(input(pkg, appPage.replace("-¥0.13", "-¥0.12")))
        assertTrue(conflict.toString(), conflict is AutoCapturePipeline.Outcome.Ignored && !conflict.duplicate)
        assertEquals(0, db.autoDraftDao().count())

        val result = reader.capture(input(pkg, appPage))
        check(result is AutoCapturePipeline.Outcome.Drafted) { result.toString() }
        val draft = requireNotNull(db.autoDraftDao().byId(result.draftId))
        assertEquals(payee, draft.merchant)
        assertEquals(3487L, draft.amountMinor)
        assertEquals("EXPENSE", draft.direction)
        assertNull(draft.accountId)
        assertEquals(TransactionTime.timestamp("2025-07-18 12:35:46"), draft.occurredAt)
        val evidence = ReceiptEvidence.evaluate(pkg, draft.rawText.orEmpty(), draft.createdAt)
        assertTrue(evidence.requiresReview && ReceiptEvidence.Field.PAYMENT_TIME in evidence.reviewFields)
        assertNull(evidence.time?.paidAt)
        val snapshot = AutoCategory.snapshot(db, "L1")
        val choice = decision(draft)
        assertEquals(choice.toString(), "餐饮", choice.categoryId?.let(snapshot::path))

        for (text in listOf(appPage, networkPage, appPage)) {
            pipeline(AutoBookStore(prefs)).capture(input(pkg, text))
            val only = db.autoDraftDao().observeAll().first().single()
            assertEquals(draft.id, only.id)
            assertEquals(3487L, only.amountMinor)
            assertEquals(payee, only.merchant)
        }
        pipeline(AutoBookStore(prefs)).capture(input(pkg,appPage.replace("100000000000000000001","100000000000000000003")))
        assertEquals("different order at the same instant",2,db.autoDraftDao().count())

        // Older drafts were captured from the network statement. Revisiting the
        // same payment in the app adds product evidence only for presentation.
        val networkFirst=reader.capture(input(pkg,networkPage.replace("12:35:46","12:40:30")))
        check(networkFirst is AutoCapturePipeline.Outcome.Drafted) { networkFirst.toString() }
        val previous=requireNotNull(db.autoDraftDao().byId(networkFirst.draftId))
        assertNull(decision(previous).categoryId)
        val app=appPage.replace("12:35:46","12:40:30").replace("100000000000000000001","100000000000000000004")
        val reread=reader.capture(input(pkg,app))
        assertTrue(reread.toString(),reread is AutoCapturePipeline.Outcome.Merged)
        assertEquals(previous,db.autoDraftDao().byId(previous.id))
        val oldText=CaptureEntryPolicy.categoryText(previous)
        val enriched=store.categoryText(previous,oldText)
        assertEquals("餐饮",snapshot.decide(previous.merchant,enriched,previous.direction).categoryId?.let(snapshot::path))
        assertEquals(oldText,store.categoryText(previous.copy(note="用户已编辑"),oldText))
        assertEquals(oldText,store.categoryText(previous.copy(ledgerId="L2"),oldText))
        assertEquals(oldText,AutoBookStore(prefs).categoryText(previous,oldText))
        assertEquals(3,db.autoDraftDao().count())
        assertTrue(db.txnDao().allIncludingDeleted().isEmpty())
        assertEquals(accounts, db.accountDao().allForPush())
    }

    @Test fun productBeatsPlatformAndPaymentRailInDraftAndFileImport() = runBlocking<Unit> {
        val fromFile = AutoCategory.importDecisionResolver(db, "L1")
        val snapshot = AutoCategory.snapshot(db, "L1")
        val reader = pipeline()
        for ((index, item) in listOf("手机话费充值" to "通讯 / 话费", "蓝牙耳机" to "购物 / 数码").withIndex()) {
            val (product, path) = item
            val raw = "账单详情\n商户全称：京东\n-59.0$index\n交易成功\n支付时间 2025-10-14 10:15:2$index\n" +
                "付款方式 支付宝余额\n商品说明 $product\n交易号 202510142200123456789099999$index"
            val outcome = reader.capture(input(AlipayPaymentResult.PACKAGE, raw))
            check(outcome is AutoCapturePipeline.Outcome.Drafted) { outcome.toString() }
            val d = requireNotNull(db.autoDraftDao().byId(outcome.draftId))
            val choice = decision(d)
            assertEquals("$product $choice", path, choice.categoryId?.let(snapshot::path))
            assertEquals(choice.categoryId, fromFile("京东", product, "EXPENSE", d.accountId).categoryId)
        }
        assertEquals(2, db.autoDraftDao().count())
        assertTrue(db.txnDao().allIncludingDeleted().isEmpty())
    }

    @Test fun learningAndExplicitRulesAreLedgerScopedAndConflictsRequireReview() = runBlocking<Unit> {
        db.categoryDao().upsertAll(listOf(
            CategoryEntity("learned", "L1", name = "自定义餐补"),
            CategoryEntity("manual", "L1", name = "自定义差旅"),
            CategoryEntity("other", "L2", name = "餐饮"),
            CategoryEntity("meal", "L2", parentId = "other", name = "正餐")
        ))
        db.txnDao().upsertAll((1..3).map {
            TxnEntity("history$it", "L1", 100L * it, "EXPENSE", "A1", categoryId = "learned",
                occurredAt = it * 86400000L, merchant = merchant, source = "MANUAL")
        })
        val before = db.txnDao().allIncludingDeleted()
        val text = BankReceipt.categoryEvidence("消费 · 支付宝", "EXPENSE")
        suspend fun resolve(ledger: String) = AutoCategory.decision(db, ledger, merchant, text, "EXPENSE")
        val learned = resolve("L1")
        assertEquals("learned", learned.categoryId)
        assertEquals("RECENT_LEARNING", learned.source)
        val rule = CategoryRuleEntity("r1", "L1", "MERCHANT_EXACT", merchant, "manual", 1)
        db.categoryRuleDao().upsert(rule)
        val manual = resolve("L1")
        assertEquals("manual", manual.categoryId)
        assertEquals("USER_RULE", manual.source)
        db.categoryRuleDao().upsert(rule.copy(id = "r2", categoryId = "learned"))
        val conflict = resolve("L1")
        assertTrue(conflict.needsReview)
        assertNull(conflict.categoryId)
        assertEquals(setOf("manual", "learned"), conflict.candidates.map { it.categoryId }.toSet())
        val foreign = resolve("L2")
        assertEquals("meal", foreign.categoryId)
        assertEquals(listOf("meal"), foreign.candidates.map { it.categoryId })
        assertEquals(before, db.txnDao().allIncludingDeleted())
    }

    @Test fun staleBlanketMappingsCannotMaskLearningRulesOrLateConflicts() = runBlocking<Unit> {
        val mappings = ImportCategoryPreferences(prefs)
        val transfer = LedgerImportExport(db, writer, categoryPreferences = mappings)
        val categories = transfer.importCategories().filter { it.kind == "EXPENSE" }
        val history = categories.single { it.name == "正餐" }.id
        val target = categories.single { it.name == "数码" }.id
        val fallback = categories.single { it.name == "快递" }.id
        val shop = "测试门店"
        db.txnDao().upsertAll((1..3).map {
            TxnEntity("previous$it", "L1", 100L * it, "EXPENSE", "A1", categoryId = history,
                occurredAt = it * 86400000L, merchant = shop, source = "MANUAL")
        })
        val before = db.txnDao().allIncludingDeleted()
        val labels = listOf("其他", "自定义测试分类", "商户消费", "未分类")
        val rows = labels.mapIndexed { i, label ->
            TransferRow(1748900000000L + i * 60000L, "EXPENSE", 1800L + i, merchant = shop, category = label,
                account = "支付宝余额", source = BankBillParser.SOURCE_ALIPAY, externalKey = "ALIPAY_TXN:202506012200123456789099999$i")
        }
        val parsed = SmartBillParser.Preview(SmartBillParser.Table(listOf("金额"), emptyList(), emptyMap(),
            BankBillParser.SOURCE_ALIPAY), rows, emptyList(), 0, 0, 0)
        val saved = rows.take(3).associate { requireNotNull(ImportReview.categoryKey(it)) to fallback }
        mappings.remember("L1", saved)
        val first = transfer.preview(parsed)
        assertEquals(listOf(history, fallback, history, history), first.candidates.map { it.categoryId })
        assertEquals("IMPORT_MAPPING", first.candidates[1].classification?.source)
        val rule = CategoryRuleEntity("user", "L1", "MERCHANT_EXACT", shop, target, 1)
        db.categoryRuleDao().upsert(rule)
        val explicit = transfer.preview(parsed)
        assertTrue(explicit.candidates.all { it.categoryId == target && it.classification?.source == "USER_RULE" })
        db.categoryRuleDao().upsert(rule.copy(id = "conflict", categoryId = history))
        val disputed = transfer.preview(parsed)
        assertEquals(rows.size, disputed.unresolvedCategories)
        assertTrue(disputed.candidates.all { it.categoryId == null && it.classification?.needsReview == true })
        assertTrue(transfer.commit(explicit, setOf(1), "A3", "category-test") is LedgerImportExport.ImportResult.Failed)
        assertEquals(before, db.txnDao().allIncludingDeleted())
        val confirmed = transfer.applyCategories(disputed, mapOf(3 to history))
        val result = transfer.commit(confirmed, setOf(3), "A3", "category-test") as LedgerImportExport.ImportResult.Ok
        assertEquals(1, result.added)
        assertEquals(history, db.txnDao().allNotDeleted().single { it.externalKey == rows[3].externalKey }.categoryId)
        assertEquals(saved, mappings.load("L1"))
        assertEquals(LedgerImportExport.Match.DUPLICATE, transfer.preview(parsed).candidates[3].match)
        assertEquals(0, (transfer.commit(confirmed, setOf(3), "A3", "category-test") as LedgerImportExport.ImportResult.Ok).added)
        assertEquals(before.size + 1, db.txnDao().allIncludingDeleted().size)
    }

    @Test fun bankChannelLabelDoesNotOverrideMerchantAndConfirmReplayDoesNotPostTwice() = runBlocking<Unit> {
        val receipt = bankInput("顺丰速运")
        val reader = pipeline()
        repeat(2) { reader.capture(receipt) }
        val draft = db.autoDraftDao().observeAll().first().single()
        assertEquals("card", draft.accountId)
        assertEquals("消费 · 支付宝", draft.note)
        val choice = decision(draft)
        val snapshot = AutoCategory.snapshot(db, "L1")
        assertEquals(choice.toString(), "通讯 / 快递", choice.categoryId?.let(snapshot::path))
        assertEquals(choice.categoryId, choice.candidates.first().categoryId)
        assertTrue(CaptureEntryPolicy.requiresQueue(draft))
        assertTrue(db.txnDao().allIncludingDeleted().isEmpty())
        val vm = DraftsViewModel(db, repo, writer, { "category-test" }, store)
        withContext(Dispatchers.Main) {
            vm.confirm(draft)
            vm.confirm(draft)
        }
        withTimeout(8000) { while (vm.busy.value) delay(10) }
        assertFalse(vm.feedback.value, vm.feedbackIsError.value)
        val posted = db.txnDao().allIncludingDeleted().single()
        assertEquals("BANK_TXN:交通银行:$serial", posted.externalKey)
        assertEquals("card", posted.accountId)
        assertEquals(3156L, posted.amountMinor)
        assertEquals(choice.categoryId, posted.categoryId)
        val replay = pipeline(AutoBookStore(prefs)).capture(receipt)
        check(replay is AutoCapturePipeline.Outcome.Ignored) { replay.toString() }
        assertTrue(replay.duplicate)
        assertEquals(posted.id, replay.duplicateOf)
        assertEquals(0, db.autoDraftDao().count())
        assertEquals(posted, db.txnDao().allIncludingDeleted().single())
    }
}
