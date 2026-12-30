package kapi.ledger.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import kapi.ledger.auto.ReceiptFieldReview
import kapi.ledger.auto.ReceiptReviewHint
import kapi.core.auto.ReceiptEvidence
import kapi.core.auto.CategoryIntelligence
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kapi.core.llm.Money
import kapi.core.auto.MerchantName
import kapi.ledger.auto.CaptureEntryPolicy
import kapi.ledger.auto.BankCrossSource
import kapi.core.io.BankScreenMatch
import kapi.ledger.auto.TransferDraftReview
import kapi.ledger.auto.AutoBookStore
import kapi.ledger.auto.AutoCategory
import kapi.ledger.auto.AutoPermissionState
import kapi.ledger.auto.AutoPermissions
import kapi.ledger.data.AutoDraftEntity
import kapi.ledger.data.KapiDatabase
import kapi.ledger.data.availableIn
import kapi.ledger.data.AccountEntity
import kapi.ledger.data.LedgerRepository
import kapi.ledger.sync.LocalEditWriter
import androidx.room.withTransaction
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// Keep the receipt evidence as captured. These are review markers, not transaction fields.
private const val RMB_AMOUNT_REVIEW_TAG = "证据金额待核对\n"
private const val MANUAL_AMOUNT_SOURCE = "MANUAL_AMOUNT"
private val rmbInput = Regex("""[0-9]{1,9}(?:\.[0-9]{1,2})?""")
private fun reviewedRmbMinor(input: String): Long? = input.trim().takeIf(rmbInput::matches)
    ?.let(Money::parse)?.minor?.takeIf { it in 1..99_999_999_999L }
private fun AutoDraftEntity.isRmbAmountReview(): Boolean =
    rawText.orEmpty().startsWith(RMB_AMOUNT_REVIEW_TAG) && currencyConversionJson == null &&
        kapi.core.auto.ForeignReceipt.review(rawText.orEmpty().removePrefix(RMB_AMOUNT_REVIEW_TAG)) == null

private val merchantPlaceholders = setOf("未知商户","没读到商户","（没读到商户）","未识别","未知","N/A")

private fun merchantInputError(input:String):String? {
    val name=input.trim()
    return when {
        name.isEmpty() -> "请输入实际商户名称"
        name.codePointCount(0,name.length)>64 -> "商户名称最多 64 个字符"
        input.any { Character.getType(it) in setOf(Character.CONTROL.toInt(), Character.FORMAT.toInt(),
            Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt()) } ->
            "商户名称不能包含换行或不可见字符"
        name in merchantPlaceholders || name.codePoints().noneMatch {Character.isLetterOrDigit(it)} ||
            MerchantName.isInterfaceLabel(name) || MerchantName.isFundingValue(name) || MerchantName.isMetadataRow(name) ->
            "请输入账单上的商户名称，不要填写页面标签或付款账户"
        else -> null
    }
}

/**
 * 待确认队列。
 *
 * 这一页是整个自动记账的**信用入口**：识别出来的东西不直接进账本，用户在这里
 * 扫一眼、点几个"记下"。所以它的设计目标不是"展示所有信息"，而是
 * **让用户在两秒内判断这一笔记得对不对**——多一个要读的字，就多一分放弃。
 */
class DraftsViewModel(
    private val db: KapiDatabase,
    private val repository: LedgerRepository,
    private val editor: LocalEditWriter,
    private val deviceId: () -> String,
    private val autoBookStore: AutoBookStore? = null,
) : ViewModel() {

    val state: StateFlow<List<AutoDraftEntity>> = db.autoDraftDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    /**
     * 确认一笔，进账本。
     *
     * 必须走 [LocalEditWriter]：pending 的编码格式全 App 只有一个正确版本，
     * 在这里手拼 JSON 迟早对不上，而对不上的表现是"同步一次金额就变成 0"，
     * 不报错、只在跨端那一跳才现形。
     */
    private val _feedback = MutableStateFlow<String?>(null)
    val feedback: StateFlow<String?> = _feedback
    private val _feedbackIsError = MutableStateFlow(false)
    val feedbackIsError: StateFlow<Boolean> = _feedbackIsError

    private fun failureReason(error: Exception): String {
        kapi.ledger.diagnostics.DiagnosticLog.e("DraftConfirmation", "待确认操作失败", error)
        return if (error is IllegalArgumentException) error.message ?: "请核对账单后重试"
            else "保存暂时失败，请稍后重试"
    }

    private fun action(block: suspend () -> Unit) {
        if (_busy.value) return
        _busy.value = true
        _feedback.value = null
        _feedbackIsError.value = false
        viewModelScope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { _feedbackIsError.value = true; _feedback.value = "操作未完成：${failureReason(e)}。未入账的草稿仍保留。" }
            finally { _busy.value = false }
        }
    }

    fun confirm(draft: AutoDraftEntity, separate: Boolean = false) = action {
        confirmNow(draft, separate = separate)
    }
    fun keepExisting(draft: AutoDraftEntity, existing: kapi.ledger.data.TxnEntity) = action {
        db.withTransaction {
            require(draft == db.autoDraftDao().byId(draft.id) && draft.likelyDuplicateOf == existing.id &&
                !existing.deleted && existing.ledgerId == draft.ledgerId && existing == db.txnDao().byId(existing.id)) {
                "记录已变化，请重新核对"
            }
            db.autoDraftDao().delete(draft.id)
        }
        autoBookStore?.retagDraftToTxn(draft.id, existing.id)
        autoBookStore?.receiptSession?.confirmed(draft.id, existing.id)
        _feedback.value = "已保留原账，未新增流水"
    }
    fun confirmReviewed(draft:AutoDraftEntity, merchant:String?, time:Long, separate:Boolean=false, accountId:String?=null) = action {
        confirmNow(draft, Reviewed(merchant?.trim(), time, accountId), separate)
    }
    internal data class Reviewed(val merchant:String?,val time:Long,val accountId:String?)

    // Keep the original snapshot and repeat the transaction checks after the dialog.
    // A pending choice is not a draft edit and must not teach or post anything.
    internal data class CategoryCheck(
        val draft: AutoDraftEntity, val reviewed: Reviewed?, val separate: Boolean,
        val decision: CategoryIntelligence.Decision, val paths: Map<String, String>,
    )
    private val _categoryCheck = MutableStateFlow<CategoryCheck?>(null)
    internal val categoryCheck: StateFlow<CategoryCheck?> = _categoryCheck
    internal fun dismissCategoryCheck(check: CategoryCheck) {
        if (_categoryCheck.value === check) _categoryCheck.value = null
    }
    internal fun confirmCategory(check: CategoryCheck, selectedId: String?) = action {
        if (_categoryCheck.value !== check) return@action
        _categoryCheck.value = null
        require(selectedId == null || selectedId in check.paths) { "请选择有效的分类" }
        confirmNow(check.draft, check.reviewed, check.separate, checked = check, selectedId = selectedId)
    }

    fun chooseDirection(draft: AutoDraftEntity, direction: String) = action {
        require(direction == "INCOME" || direction == "EXPENSE")
        db.withTransaction {
            val fresh = db.autoDraftDao().byId(draft.id) ?: return@withTransaction
            require(fresh.direction == "UNKNOWN") { "收支方向已变更，请重新核对" }
            db.autoDraftDao().upsert(fresh.copy(direction = direction,
                sources = listOf(fresh.sources, CaptureEntryPolicy.CHOSEN_BY_USER).filter { it.isNotBlank() }.joinToString(",")))
        }
    }
    fun resolveRmbAmount(draft: AutoDraftEntity, value: String) = action {
        val amount = requireNotNull(reviewedRmbMinor(value)) { "请输入大于 0、最多两位小数的人民币金额" }
        db.withTransaction {
            val fresh = db.autoDraftDao().byId(draft.id) ?: return@withTransaction
            require(fresh.isRmbAmountReview() && fresh.rawText == draft.rawText && fresh.amountMinor == draft.amountMinor) {
                "账单已更新，请重新核对金额"
            }
            require(kapi.core.auto.ReceiptSettlement.problem(fresh.rawText.orEmpty()) == null) { "交易尚未完成，不能保存" }
            val sources = (fresh.sources.split(',').map(String::trim).filter(String::isNotEmpty) + MANUAL_AMOUNT_SOURCE).distinct()
            db.autoDraftDao().upsert(fresh.copy(amountMinor = amount, sources = sources.joinToString(",")))
        }
    }
    fun resolveMerchant(draft:AutoDraftEntity, value:String)=action {
        val issue=merchantInputError(value)
        require(issue==null) { issue.orEmpty() }
        db.withTransaction {
            val fresh=requireNotNull(db.autoDraftDao().byId(draft.id)) { "这笔草稿已在别处处理" }
            require(fresh.ledgerId==draft.ledgerId && fresh.rawText==draft.rawText && fresh.merchant==draft.merchant) {
                "草稿已更新，请重新查看原账单"
            }
            require(fresh.direction!=TransferDraftReview.DIRECTION &&
                kapi.core.auto.ReceiptSettlement.problem(fresh.rawText.orEmpty())==null &&
                (BankCrossSource.bank(fresh) || ReceiptFieldReview.needsMerchant(fresh) || CaptureEntryPolicy.merchantChosen(fresh) || ReceiptFieldReview.assessment(fresh)?.merchantProof!=null)) {
                "这笔草稿不能在这里修改商户"
            }
            val sources=(fresh.sources.split(',').map(String::trim)+CaptureEntryPolicy.MERCHANT_CHOSEN_BY_USER)
                .filter(String::isNotBlank).distinct().joinToString(",")
            // This is a draft-only edit; preserve ledger, amount, direction, time and captured text.
            db.autoDraftDao().upsert(fresh.copy(merchant=value.trim(),sources=sources))
        }
    }
    fun resolveCurrency(draft:AutoDraftEntity,fx:kapi.core.llm.CurrencyConversion)=action {
        db.withTransaction {val fresh=db.autoDraftDao().byId(draft.id) ?: return@withTransaction
            require(fresh.currencyConversionJson==null) {"币种已核对，请重新打开"}
            db.autoDraftDao().upsert(fresh.copy(amountMinor=fx.baseAmountMinor,currencyConversionJson=fx.validate().encode()))}
    }
    fun discard(draft: AutoDraftEntity) = action { db.autoDraftDao().delete(draft.id) }

    fun confirmAll() = action {
        var saved = 0; var failed = 0; var reason: String? = null
        // Read the current queue even when its screen observer has not subscribed yet.
        for (draft in db.autoDraftDao().observeAll().first()) {
            try {
                require(draft.restoreTxnId==null && !draft.isRmbAmountReview() && !CaptureEntryPolicy.needsIndividualReview(draft)) {
                    "这笔草稿需要逐笔确认"
                }
                require(draft.likelyDuplicateOf == null && !kapi.core.auto.PaymentLink.needsReview(draft.rawText)) {
                    "疑似重复账单需逐笔核对"
                }
                if (confirmNow(draft, bulk = true)) saved++ else {
                    failed++
                    if (reason == null) reason = "记录已变化，请逐笔核对"
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { failed++; if (reason == null) reason = failureReason(e) }
        }
        _feedbackIsError.value = failed > 0
        _feedback.value = if (failed > 0) "已入账 $saved 笔，$failed 笔仍待确认：${reason ?: "请核对后重试"}。" else "已入账 $saved 笔。"
    }

    fun discardAll(snapshot: List<AutoDraftEntity>) = action {
        // New or edited records arriving while the dialog is open must survive.
        db.withTransaction {
        val ids = snapshot.filter { db.autoDraftDao().byId(it.id) == it }.map { it.id }
        if (ids.isNotEmpty()) db.autoDraftDao().deleteAll(ids)
        }
    }

    private suspend fun confirmNow(
        draft: AutoDraftEntity, reviewed: Reviewed? = null, separate: Boolean = false,
        bulk: Boolean = false, checked: CategoryCheck? = null, selectedId: String? = null,
    ): Boolean {
        if (draft.direction == TransferDraftReview.DIRECTION) {
            val id = TransferDraftReview.confirmOne(db, editor, draft.id, deviceId(), autoBookStore) ?: return false
            autoBookStore?.receiptSession?.confirmed(draft.id, id)
            return true
        }
        var savedId:String?=null
        val written=db.withTransaction {
                val current = db.autoDraftDao().byId(draft.id) ?: return@withTransaction false
                require(current == draft) { "账单信息已变化，请重新核对" }
                require(separate || !current.needsComparison()) { "请先核对相似记录" }
                if (!separate) {
                    // A bank statement can arrive while an older wallet draft is open (or vice versa).
                    val checked = BankCrossSource.review(db, current) { row, _ -> editor.canEdit(row) }
                    if (checked != current) {
                        db.autoDraftDao().upsert(checked)
                        _feedbackIsError.value = true
                        _feedback.value = "发现相近的银行或支付记录，请先对照再入账。"
                        return@withTransaction false
                    }
                }
                val assessment = ReceiptFieldReview.assessment(current)
                val fresh = if (reviewed == null) current else {
                    require(current == draft) {"账单信息已变化，请重新核对"}
                    val review = requireNotNull(assessment) {"识别信息已变化，请重新核对"}
                    require(review.requiresReview && ReceiptEvidence.Field.CURRENCY !in review.reviewFields &&
                        current.amountMinor > 0 && reviewed.time in 946684800000L..4133980799000L) {"请核对金额、币种和时间"}
                    val name = if (ReceiptEvidence.Field.MERCHANT in review.reviewFields) {
                        require(!reviewed.merchant.isNullOrBlank() && reviewed.merchant.length <= 100 &&
                            !kapi.core.auto.MerchantName.isInterfaceLabel(reviewed.merchant)) {"请填写实际商户或交易对方"}
                        reviewed.merchant
                    } else current.merchant
                    val account=if (ReceiptEvidence.Field.ACCOUNT in review.reviewFields) {
                        val id=requireNotNull(reviewed.accountId) { if (current.direction=="INCOME") "请选择实际收款账户" else "请选择实际付款账户" }
                        require(db.accountDao().byId(id)?.reviewableFor(current.ledgerId)==true) { "账户已变化，请重新核对" }
                        id
                    } else current.accountId
                    current.copy(merchant=name, accountId=account, occurredAt=if(ReceiptEvidence.Field.PAYMENT_TIME in review.reviewFields) reviewed.time else current.occurredAt)
                }
                if (BankCrossSource.bank(fresh)) {
                    require(assessment != null) { "银行明细无法复核，请重新打开交易详情" }
                    val id = requireNotNull(fresh.accountId) { "请先选择交易账户" }
                    require(db.accountDao().byId(id)?.reviewableFor(fresh.ledgerId) == true) { "账户已变化，请重新核对" }
                }
                require(fresh.amountMinor > 0) { "请先核对并填写大于 0 的金额" }
                if (fresh.isRmbAmountReview()) require(MANUAL_AMOUNT_SOURCE in fresh.sources.split(',').map(String::trim)) {
                    "请手动核对人民币金额"
                }
                require(fresh.direction == "EXPENSE" || fresh.direction == "INCOME") { "请先选择收入或支出" }
                require(kapi.core.auto.ReceiptSettlement.problem(fresh.rawText.orEmpty())==null) {"这条识别未通过交易核对，请移除草稿；需要时可手动记账"}
                require(reviewed!=null || assessment?.requiresReview!=true) {kapi.ledger.auto.ReceiptFieldReview.message(fresh)+"。请先编辑并核对，不能批量或直接入账"}
                require(!kapi.core.auto.PaymentAccountPolicy.requiresExplicitAccount(fresh.originPackage) || fresh.accountId!=null) {if(fresh.direction=="INCOME") "请选择实际收款账户，不能按支付通道猜账户" else "请选择实际付款账户，不能按支付通道猜账户"}
                require(fresh.currencyConversionJson!=null || kapi.core.auto.ForeignReceipt.review(fresh.rawText.orEmpty())==null) {"请先核对币种和人民币金额"}
                val conflict=(reviewed!=null || CaptureEntryPolicy.merchantChosen(fresh)) &&
                    (CaptureEntryPolicy.merchantDisputed(fresh) ||
                        assessment?.fact(ReceiptEvidence.Field.MERCHANT)?.confidence==ReceiptEvidence.Confidence.CONFLICT)
                val categories = AutoCategory.snapshot(db, fresh.ledgerId)
                val original=CaptureEntryPolicy.categoryText(fresh, discardMerchantEvidence = conflict)
                val evidence=if(!bulk && !conflict && current.merchant==fresh.merchant)
                    autoBookStore?.categoryText(current,original) ?: original else original
                val decision = categories.decide(fresh.merchant,
                    evidence,
                    fresh.direction, fresh.accountId)
                require(!bulk || !decision.needsReview) { "分类需要逐笔核对" }
                if (decision.needsReview || checked != null) {
                    val paths = decision.candidates.mapNotNull { option ->
                        categories.path(option.categoryId)?.let { option.categoryId to it }
                    }.toMap()
                    val prompt = CategoryCheck(draft, reviewed, separate, decision, paths)
                    if (checked == null) {
                        _categoryCheck.value = prompt
                        return@withTransaction false
                    }
                    require(checked == prompt) { "分类已变化，请重新核对" }
                }
                val categoryId = if (checked != null) selectedId else decision.categoryId
                val txn = editor.createTransaction(
                amountMinor = fresh.amountMinor,
                direction = fresh.direction,
                accountId = fresh.accountId ?: FALLBACK_ACCOUNT_ID,
                occurredAt = fresh.occurredAt,
                ledgerId = fresh.ledgerId,
                deviceId = deviceId(),
                note = fresh.note,
                merchant = fresh.merchant,
                categoryId = categoryId,
                source = when {
                    BankCrossSource.bank(fresh) -> if (selectedId!=null) BankScreenMatch.MANUAL else BankScreenMatch.SOURCE
                    selectedId != null -> LocalEditWriter.SOURCE_MANUAL
                    else -> LocalEditWriter.SOURCE_LOCAL_FALLBACK
                },
                confidence = fresh.confidence,
                timeEvidenceJson=if(reviewed!=null && ReceiptEvidence.Field.PAYMENT_TIME in assessment?.reviewFields.orEmpty())
                    kapi.core.auto.TransactionTime.encode(kapi.core.auto.TransactionTime.Evidence(fresh.occurredAt,"USER",capturedAt=fresh.createdAt)) else null,
                externalKey = BankCrossSource.identity(fresh),
                captureText=fresh.rawText,capturedAt=fresh.createdAt, restoreDeletedId=fresh.restoreTxnId,
                currencyConversionJson=fresh.currencyConversionJson,
                )
                // 同 confirm()：单号戳/会话锚从草稿 id 改挂到账目 id。
                autoBookStore?.retagDraftToTxn(fresh.id, txn.id)
                db.autoDraftDao().delete(fresh.id)
                BankCrossSource.linkPending(db, txn, fresh)
                savedId=txn.id
                true
        }
        if(written)savedId?.let {id->
            autoBookStore?.receiptSession?.confirmed(draft.id,id)
            if(CaptureEntryPolicy.merchantChosen(draft) ||
                (reviewed?.merchant!=null && reviewed.merchant!=draft.merchant && ReceiptFieldReview.needsMerchant(draft)))
                autoBookStore?.merchantCorrections?.remember(db,id,
                ReceiptFieldReview.assessment(draft)?.parsed?.merchant)
        }
        return written
    }

    companion object {
        /** 猜不出账户时的兜底。必须和 `LedgerRepository.ensureSeeded()` 铺的默认值一致。 */
        const val FALLBACK_ACCOUNT_ID = "A1"
    }
}

class DraftsViewModelFactory(
    private val db: KapiDatabase,
    private val repository: LedgerRepository,
    private val editor: LocalEditWriter,
    private val deviceId: () -> String,
    private val autoBookStore: AutoBookStore? = null,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        DraftsViewModel(db, repository, editor, deviceId, autoBookStore) as T
}

// ---------------------------------------------------------------------------

private fun AutoDraftEntity.needsComparison() = likelyDuplicateOf != null ||
    CaptureEntryPolicy.weakMatch(this) || kapi.core.auto.PaymentLink.needsReview(rawText)

private val timeFmt = DateTimeFormatter.ofPattern("M月d日 HH:mm")

private fun formatTime(ms: Long): String = runCatching {
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(timeFmt)
}.getOrDefault("")

@Composable
fun DraftsScreen(
    container: kapi.ledger.AppContainer,
    focusDraft:String?=null,
    listState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues,
    onOpenAutoSettings: () -> Unit,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val factory = remember(container) {
        DraftsViewModelFactory(
            container.db, container.repository, container.editor,
            { container.tokenStore.deviceId }, container.autoBookStore,
        )
    }
    val vm: DraftsViewModel = viewModel(factory = factory)
    val drafts by vm.state.collectAsState()
    androidx.compose.runtime.LaunchedEffect(focusDraft) {
        if(focusDraft!=null)listState.scrollToItem(0)
    }
    var comparing by remember { mutableStateOf<AutoDraftEntity?>(null) }
    var reviewing by remember { mutableStateOf<AutoDraftEntity?>(null) }
    var currencyDraft by remember {mutableStateOf<AutoDraftEntity?>(null)}
    var rmbDraftId by rememberSaveable { mutableStateOf<String?>(null) }
    var merchantDraftId by rememberSaveable { mutableStateOf<String?>(null) }
    val ledgerRows by remember(container.db) {container.db.ledgerDao().observeAll()}.collectAsState(initial=emptyList())
    val ledgerNames=remember(ledgerRows) {ledgerRows.associate {it.id to it.name}}
    val busy by vm.busy.collectAsState()
    val feedback by vm.feedback.collectAsState()
    val feedbackError by vm.feedbackIsError.collectAsState()

    val categoryCheck by vm.categoryCheck.collectAsState()
    categoryCheck?.let { check ->
        var selected by remember(check) { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { vm.dismissCategoryCheck(check) },
            title = { Text("核对分类") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(listOfNotNull(check.reviewed?.merchant ?: check.draft.merchant,
                        "¥" + Money.toYuanDisplay(check.draft.amountMinor)).joinToString(" · "))
                    Text(check.decision.reason)
                    check.paths.forEach { (id, path) ->
                        ChoiceChip(selected = selected == id, onClick = { selected = id }, label = { Text(path) })
                    }
                    ChoiceChip(selected = selected == null, onClick = { selected = null }, label = { Text("暂不分类") })
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = { vm.confirmCategory(check, selected) }) {
                    Text(if (selected == null) "按未分类入账" else "确认入账")
                }
            },
            dismissButton = { TextButton(onClick = { vm.dismissCategoryCheck(check) }) { Text("返回") } },
        )
    }

    var dismissQueue by remember { mutableStateOf<List<AutoDraftEntity>?>(null) }
    dismissQueue?.let { snapshot ->
        AlertDialog(onDismissRequest = { dismissQueue = null },
            title = { Text("忽略这 " + snapshot.size + " 笔草稿？") },
            text = { Text("只移除待确认草稿，已入账记录不受影响。") },
            confirmButton = { TextButton(onClick = { dismissQueue = null; vm.discardAll(snapshot) }) { Text("确认忽略") } },
            dismissButton = { TextButton(onClick = { dismissQueue = null }) { Text("取消") } })
    }
    comparing?.let { d ->
        val db = container.db
        val peer = drafts.singleOrNull { other -> other.id != d.id && other.ledgerId == d.ledgerId &&
            other.amountMinor == d.amountMinor && other.direction == d.direction && CaptureEntryPolicy.weakMatch(other) &&
            (if (BankCrossSource.bank(d) || BankCrossSource.bank(other)) BankCrossSource.similarDrafts(d, other)
            else other.merchant == d.merchant && other.originPackage == d.originPackage &&
                kotlin.math.abs(other.occurredAt - d.occurredAt) <= kapi.core.auto.AutoBook.CROSS_SOURCE_WINDOW_MS &&
                kapi.core.auto.PaymentId.importIdentity(other.rawText.orEmpty()) == null) }
        var existing by remember(d) { mutableStateOf<kapi.ledger.data.TxnEntity?>(null) }
        var lines by remember(d,peer) { mutableStateOf<List<String>>(emptyList()) }
        LaunchedEffect(d,peer) {
            val prior = d.likelyDuplicateOf?.let { db.txnDao().byId(it) }
                ?.takeIf { !it.deleted && it.ledgerId == d.ledgerId }
            suspend fun describe(label: String, name: String?, minor: Long, at: Long, account: String?, fx: String?): String {
                val wallet = account?.let { db.accountDao().byId(it)?.name } ?: "账户待核对"
                val original = kapi.core.llm.CurrencyConversion.decode(fx)?.let { " · " + it.currency + " " + it.originalAmount }.orEmpty()
                val value = if (minor > 0) "¥" + Money.toYuanDisplay(minor) else "金额待核对"
                return label + " · " + (name ?: "商户待核对") + "\n" + value + original + " · " + wallet + "\n" + formatTime(at)
            }
            val now = describe("本次识别",d.merchant,d.amountMinor,d.occurredAt,d.accountId,d.currencyConversionJson)
            val previous = when {
                prior != null -> describe("已入账",prior.merchant,prior.amountMinor,prior.occurredAt,prior.accountId,prior.currencyConversionJson)
                peer != null && d.likelyDuplicateOf == null -> describe("另一张草稿",peer.merchant,peer.amountMinor,peer.occurredAt,peer.accountId,peer.currencyConversionJson)
                else -> "没有唯一可对照的记录，请先检查账本及待确认列表。"
            }
            existing = prior
            lines = listOf(now,previous)
        }
        AlertDialog(onDismissRequest = { comparing = null }, title = { Text("是同一笔吗？") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(ledgerNames[d.ledgerId] ?: "原账本")
                lines.forEach { Text(it) }
                if (existing != null) Text("沿用原账只移除这条草稿，不修改原来的金额和账户。")
                else Text("如果是同一笔，请返回列表，只保留一张草稿。")
            }
        }, confirmButton = {
            TextButton(enabled = !busy && lines.isNotEmpty(), onClick = {
                comparing = null
                if (ReceiptFieldReview.needsReview(d)) reviewing = d else vm.confirm(d, separate = true)
            }) { Text("不同笔，另记") }
        }, dismissButton = {
            existing?.let { row ->
                TextButton(enabled = !busy, onClick = { comparing = null; vm.keepExisting(d,row) }) { Text("沿用原账") }
            } ?: TextButton(onClick = { comparing = null }) { Text("返回核对") }
        })
    }
    val perm by rememberAutoPermissions()
    val ready = captureOn(perm, container.autoBookStore)

    Column(modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding())) {
        PageHeader("待确认", onBack)
        LazyColumn(
            state = listState, modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(top = 8.dp,
                bottom = contentPadding.calculateBottomPadding() + 16.dp, start = KapiPageMargin, end = KapiPageMargin),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            feedback?.let { message -> item { Notice(message, warn = feedbackError) } }
            if (drafts.isNotEmpty()) item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${drafts.size} 笔待确认", style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                        color = InkSoft, modifier = Modifier.weight(1f))
                    MiniAction(if (busy) "处理中…" else "全部记下", Brand, enabled = !busy) { vm.confirmAll() }
                    Spacer(Modifier.width(18.dp))
                    MiniAction("全部忽略", InkSoft, enabled = !busy) { dismissQueue = drafts.toList() }
                }
            }

        if (drafts.isEmpty()) {
            item { DraftsEmptyState(ready, perm, container.autoBookStore.accessibilityEnabled, onOpenAutoSettings) }
        } else {
            items(if(focusDraft==null)drafts else drafts.sortedByDescending {it.id==focusDraft}, key = { it.id }) { d ->
                DraftCard(
                    draft = d,
                    ledgerName = ledgerNames[d.ledgerId] ?: "原账本",
                    enabled = !busy,
                    onConfirm = {
                        when {
                            d.isRmbAmountReview() && d.amountMinor<=0 -> rmbDraftId=d.id
                            d.direction==TransferDraftReview.DIRECTION -> vm.confirm(d)
                            d.currencyConversionJson==null && kapi.core.auto.ForeignReceipt.review(d.rawText.orEmpty())!=null -> currencyDraft=d
                            d.needsComparison() -> comparing=d
                            ReceiptFieldReview.needsReview(d) -> reviewing=d
                            else -> vm.confirm(d)
                        }
                    },
                    onDiscard = { vm.discard(d) },
                    onChooseDirection = { direction -> vm.chooseDirection(d, direction) },
                    onEditRmbAmount = { rmbDraftId = d.id },
                    onEditMerchant = { merchantDraftId = d.id },
                )
            }
        }
    }
    }
    reviewing?.let { d ->
        val accounts by androidx.compose.runtime.produceState<List<AccountEntity>>(emptyList(),d) {
            if (ReceiptEvidence.Field.ACCOUNT in ReceiptFieldReview.assessment(d)?.reviewFields.orEmpty())
                value=container.db.accountDao().allForPush().filter { it.reviewableFor(d.ledgerId) }
        }
        ReviewDraftDialog(d, onDismiss={reviewing=null},accounts=accounts) {name,time,account ->
            reviewing=null
            vm.confirmReviewed(d,name,time,separate=d.needsComparison(),accountId=account)
        }
    }
    drafts.firstOrNull { it.id == rmbDraftId && it.isRmbAmountReview() }?.let { draft ->
        var value by rememberSaveable(draft.id, draft.amountMinor) {
            mutableStateOf(if (draft.amountMinor > 0) Money.toYuanDisplay(draft.amountMinor) else "")
        }
        val valid = reviewedRmbMinor(value) != null
        FormDialog(
            onDismissRequest = { rmbDraftId = null },
            title = { Text("填写人民币金额") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("识别到了不一致的金额。请按实际账单填写，保存后仍需逐笔确认。")
                    FormField(
                        value = value, onValueChange = { value = it.take(14) },
                        label = { Text("实际金额（元）") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                    if (value.isNotBlank() && !valid)
                        Text("请输入大于 0、最多两位小数的金额", color = ExpenseRed)
                }
            },
            confirmButton = {
                DialogConfirmButton(onClick = {
                    vm.resolveRmbAmount(draft, value)
                    rmbDraftId = null
                }, enabled = valid && !busy) { Text("保存金额") }
            },
            dismissButton = { DialogDismissButton(onClick = { rmbDraftId = null }) { Text("取消") } },
        )
    }
    drafts.firstOrNull {it.id==merchantDraftId}?.let { draft ->
        var name by rememberSaveable(draft.id) {
            mutableStateOf(draft.merchant.orEmpty())
        }
        val suggestion by androidx.compose.runtime.produceState<String?>(null,draft) {
            value=container.autoBookStore.merchantCorrections.suggest(container.db,draft,ReceiptFieldReview.assessment(draft))
        }
        val shop=remember(draft) {
            if(CaptureEntryPolicy.merchantChosen(draft))null else ReceiptFieldReview.assessment(draft)
                ?.takeIf {it.parsed?.merchant==draft.merchant}?.let(kapi.core.auto.MerchantName::shopHint)
        }
        val issue=merchantInputError(name)
        FormDialog(
            onDismissRequest = { merchantDraftId=null },
            title = { Text("核对商户") },
            text = {
                Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    Text("账本："+(ledgerNames[draft.ledgerId] ?: "原账本"))
                    Text(if (draft.merchant.isNullOrBlank()) "请按实际账单填写商户，保存后仍需单笔确认。"
                        else "名称无误可直接保存，有误请修改。保存后仍需单笔确认。")
                    if(shop!=null && name==draft.merchant)
                        MiniAction("商品里的门店 · "+shop,BrandDeep,true) {name=shop}
                    suggestion?.takeIf {it!=name}?.let {s->
                        MiniAction("采用近期纠正 · "+s,BrandDeep,true) {name=s}
                    }
                    FormField(value=name,onValueChange={name=it}, label={Text("实际商户名称")},
                        singleLine=true,modifier=Modifier.fillMaxWidth(), isError=name.isNotEmpty() && issue!=null,
                        supportingText={if(name.isNotEmpty() && issue!=null)Text(issue)})
                }
            },
            confirmButton = {
                DialogConfirmButton(onClick={
                    vm.resolveMerchant(draft,name)
                    merchantDraftId=null
                }, enabled=issue==null && !busy) {Text("保存商户")}
            },
            dismissButton = { DialogDismissButton(onClick={merchantDraftId=null}){Text("取消")} },
        )
    }
    currencyDraft?.let {d->
        val input=kapi.core.auto.ForeignReceipt.review(d.rawText.orEmpty())
        CurrencyConversionSheet(null,d.occurredAt,input?.currency,input?.amount.orEmpty(),{currencyDraft=null}) {fx->
            if(fx!=null)vm.resolveCurrency(d,fx);currencyDraft=null
        }
    }
}

private fun AccountEntity.reviewableFor(ledger:String) =
    !deleted && !hidden && currency=="CNY" && availableIn(ledger)

@Composable
internal fun ReviewDraftDialog(draft:AutoDraftEntity,onDismiss:()->Unit,accounts:List<AccountEntity> = emptyList(),
    onSave:(String?,Long,String?)->Unit) {
    val review=remember(draft){ReceiptFieldReview.assessment(draft)} ?: return
    val needsAccount=ReceiptEvidence.Field.ACCOUNT in review.reviewFields
    var picked by remember(draft) { mutableStateOf<String?>(null) }
    val needsName=ReceiptEvidence.Field.MERCHANT in review.reviewFields
    val needsTime=ReceiptEvidence.Field.PAYMENT_TIME in review.reviewFields
    var name by remember(draft){mutableStateOf(draft.merchant.orEmpty())}
    val format=remember { DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss",java.util.Locale.ROOT)
        .withResolverStyle(java.time.format.ResolverStyle.STRICT) }
    var time by remember(draft){mutableStateOf(Instant.ofEpochMilli(draft.occurredAt).atZone(ZoneId.systemDefault()).format(format))}
    val stamp=if(!needsTime)draft.occurredAt else runCatching {
        java.time.LocalDateTime.parse(time.trim(),format).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }.getOrNull()?.takeIf {it in 946684800000L..4133980799000L}
    val validName=!needsName || (name.isNotBlank() && !kapi.core.auto.MerchantName.isInterfaceLabel(name.trim()))
    AlertDialog(onDismissRequest=onDismiss,title={Text("核对后入账")},text={
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text((if(draft.direction=="INCOME")"收入 ¥" else "支出 ¥")+Money.toYuanDisplay(draft.amountMinor),style=MoneyLarge)
            Text(review.reviewMessage.orEmpty())
            if(needsName) OutlinedTextField(name,{name=it.take(100)},singleLine=true,label={Text("商户或交易对方")})
            else Text(name)
            if(needsAccount) {
                Text(if (draft.direction=="INCOME") "请选择实际收款账户，未选中前不会入账" else "请选择实际付款账户，未选中前不会入账")
                accounts.forEach { row ->
                    androidx.compose.material3.FilterChip(selected=picked==row.id,
                        onClick={picked=row.id},label={Text(row.name)})
                }
            }
            if(needsTime) {
                Text(when(review.time?.source) {
                    "CREATION" -> "仅识别到创建时间，请核对实际交易时间。"
                    "READ_TIME" -> "下方为识别时间，请核对实际交易时间。"
                    else -> "交易时间不完整，请核对日期和时间。"
                })
                OutlinedTextField(time,{time=it},singleLine=true,label={Text("交易时间")},isError=stamp==null,
                    supportingText={Text("格式为 2026-12-14 09:30:00")})
            }
            if(draft.likelyDuplicateOf!=null || kapi.core.auto.PaymentLink.needsReview(draft.rawText))
                Notice("可能与已有账单重复，请核对后再记。",warn=true)
        }
    },confirmButton={
        TextButton(enabled=validName && stamp!=null && (!needsAccount || accounts.any { it.id==picked }),
            onClick={stamp?.let {onSave(name,it,picked)}}){Text("已核对，确认入账")}
    },dismissButton={TextButton(onClick=onDismiss){Text("取消")}})
}

/**
 * 此刻**会不会捕捉到东西**。
 *
 * ## 为什么不能只判 `drafts.isEmpty()`
 *
 * 原来写法是"草稿为空就显示『去开自动记账』"。可"空"有两种完全不同的成因：
 * **还没配好**，和**已经配好、只是还没发生支付**。后者恰恰是重装系统、换手机、
 * 刚装完 App 第一次打开时的状态——无障碍开着、服务连着，用户看到的却是"去开自动记账"。
 * 于是他会回设置里反复确认、甚至得出"权限没生效"的结论。
 *
 * 提示语把用户的注意力引向一件**他已经做对了的事**，这比不提示更糟。
 *
 * ## 判据必须是合取
 *
 * `AutoBookStore.accessibilityEnabled` 默认 `true`，但用户在设置页把它关掉之后
 * `KapiAccessibilityService` 会直接 return，而系统层那一项仍然显示"已连上"——
 * 只看系统状态，这一屏会得出"没问题"的结论，而实际上什么都没在跑。
 *
 * 2026-10-01 起只剩读屏一条通路，所以这里不再需要 `CaptureReadiness` 那种
 * "逐条通路列出来再取或"的结构：一个布尔值就够了。
 */
private fun captureOn(perm: AutoPermissionState, store: AutoBookStore?): Boolean =
    perm.accessibilityLive && (store?.accessibilityEnabled ?: true)

@Composable
private fun DraftsEmptyState(
    on: Boolean,
    permission: AutoPermissionState,
    enabled: Boolean,
    onOpenAutoSettings: () -> Unit,
) {
    SurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(22.dp)) {
            // ---- 就绪：不再喊"去开"，改说在等什么、怎么让它来 ----
            if (on) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.CheckCircle, null,
                        tint = Brand, modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "已经就绪，在等支付",
                        style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                        color = Ink,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "打开微信或支付宝的历史账单详情即可试用，无需付款。已启用的银行 App 请打开单笔交易详情，页面允许读取时会生成待确认记录。",
                    style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                    color = InkSoft,
                )
                Spacer(Modifier.height(14.dp))
                // 这一条是"看一眼"，不是"去开"——标签跟着实际状态走。
                MiniAction("看自动记账设置", Brand, enabled = true, onOpenAutoSettings)
                return@Column
            }

            // 与设置页共用授权/连接判断，断连或查询失败不再被说成未授权。
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.Visibility, null,
                    tint = Brand, modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (!enabled) "自动记账已暂停" else permission.label,
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                    color = Ink,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                if (!enabled) "你已在归账内暂停读屏。可在自动记账设置中恢复，系统授权会保留。"
                else permission.explain(),
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                color = InkSoft,
            )
            Spacer(Modifier.height(14.dp))
            MiniAction("查看自动记账设置", Brand, enabled = true, onOpenAutoSettings)
        }
    }
}

@Composable
private fun DraftCard(
    draft: AutoDraftEntity,
    ledgerName: String,
    enabled: Boolean,
    onConfirm: () -> Unit,
    onDiscard: () -> Unit,
    onChooseDirection: (String) -> Unit,
    onEditRmbAmount: () -> Unit,
    onEditMerchant: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val income = draft.direction == "INCOME"
    val transfer = draft.direction == TransferDraftReview.DIRECTION
    val unknown = draft.direction == "UNKNOWN"
    val rmbReview = draft.isRmbAmountReview()
    val amountColor = if (transfer || unknown) BrandDeep else if (income) IncomeGreen else ExpenseRed
    val sources = draft.sources.split(',').map { it.trim() }.filter { it.isNotEmpty() && it != CaptureEntryPolicy.DISPUTED_MERCHANT && it != CaptureEntryPolicy.WEAK_MERCHANT && it != CaptureEntryPolicy.HISTORY && it != CaptureEntryPolicy.CHOSEN_BY_USER && it != MANUAL_AMOUNT_SOURCE && it != CaptureEntryPolicy.WEAK_REVIEW_SOURCE && it != CaptureEntryPolicy.MERCHANT_CHOSEN_BY_USER }
    val multi = sources.size > 1 || draft.evidenceCount > 1
    val settlementProblem=kapi.core.auto.ReceiptSettlement.problem(draft.rawText.orEmpty())
    val receiptReview=remember(draft) {if(transfer) null else ReceiptFieldReview.assessment(draft)}
    val fieldReview=receiptReview?.reviewMessage
    val merchantMissing=ReceiptEvidence.Field.MERCHANT in receiptReview?.reviewFields.orEmpty()
    val merchantChosen=CaptureEntryPolicy.merchantChosen(draft)
    val merchantAction = when {
        !merchantMissing -> "修改商户"
        draft.merchant.isNullOrBlank() -> "填写商户"
        else -> "核对商户"
    }
    val showMerchantEdit=settlementProblem==null && !transfer && (BankCrossSource.bank(draft) || merchantMissing || merchantChosen || receiptReview?.merchantProof!=null)

    SurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if(settlementProblem!=null)"未通过交易核对"
                        else if (rmbReview && draft.amountMinor <= 0) "人民币金额待核对"
                        else if(draft.amountMinor<=0)kapi.core.auto.ForeignReceipt.review(draft.rawText.orEmpty())?.let {(it.currency ?: "币种待确认")+" "+it.amount} ?: "金额待核对"
                        else (if (transfer) "划转 ¥" else if (unknown) "¥" else if (income) "+" else "-") + Money.toYuanDisplay(draft.amountMinor),
                        style = MoneyLarge,
                        color = amountColor,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        draft.merchant ?: if (transfer) "划转账户待核对" else "（没读到商户）",
                        style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                        color = if (draft.merchant != null) Ink else InkFaint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        // 括号是必需的：`?:` 优先级**低于** `+`，不括起来会解析成
                        // `(时间 + " · " + 名字) ?: "自动识别"`，左边恒非空 → 兜底成死代码，
                        // 而白名单外的来源包名会把字面的 "null" 显示给用户。
                        formatTime(draft.occurredAt) + " · " +
                            (AutoBookStore.PACKAGE_LABELS[draft.originPackage] ?: "自动识别"),
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        color = InkFaint,
                    )
                }
            }

            // 两条来源都提到了这一笔。必须写出来：用户知道"这是同一笔被读了两次"
            // 才不会奇怪地数成两杯咖啡。
            if(settlementProblem!=null) {Spacer(Modifier.height(8.dp));Notice(settlementProblem+"。可移除这条草稿，不会删除已入账账单。",warn=true)}
            if (transfer) {
                val hint = remember(draft) { ReceiptReviewHint.queue(draft) }
                Spacer(Modifier.height(8.dp))
                Notice(hint.message, warn = true)
            }
            if(fieldReview!=null) {Spacer(Modifier.height(8.dp));Notice(fieldReview,warn=true)}
            if(!merchantChosen)receiptReview?.merchantProof?.let {proof->
                val grade=when(proof.grade) {
                    kapi.core.auto.MerchantConsensus.Grade.CORROBORATED->"多项吻合"
                    kapi.core.auto.MerchantConsensus.Grade.SINGLE->"单项依据"
                    else->"请核对"
                }
                Text("商户 · "+grade+" · "+proof.basis,style=androidx.compose.material3.MaterialTheme.typography.bodySmall,color=InkSoft)
            }
            if (BankCrossSource.bank(draft) && draft.accountId != null) {
                draft.rawText?.lineSequence()?.firstOrNull { it.startsWith("交易账户 ") }?.let {
                    Text(it, style=androidx.compose.material3.MaterialTheme.typography.bodySmall, color=InkSoft)
                }
            }
            if (draft.restoreTxnId!=null) Notice("请单笔确认。入账后沿用原记录编号。")
            if (showMerchantEdit) {
                Spacer(Modifier.height(8.dp))
                Text("账本：$ledgerName",style=androidx.compose.material3.MaterialTheme.typography.bodySmall,color=InkSoft)
                if(!merchantChosen && CaptureEntryPolicy.HISTORY in draft.sources.split(',')) Notice("近期有相似更正，请点「$merchantAction」查看。")
                if (merchantChosen && !merchantMissing) Notice("商户已核对，这笔仍需单独确认。")
                MiniAction(merchantAction, BrandDeep, enabled, onEditMerchant)
            }
            if (multi) {
                Spacer(Modifier.height(10.dp))
                Notice(
                    "已合并重复识别结果"
                )
            }

            // 账本里已经有一笔很像的。**标出来但不自动丢**——大模型先入账、
            // 另一条通路随后收成草稿的情况是真实存在的，照点"记下"就会重复。
            if (unknown) Notice("无法判断是收入还是支出，请先选方向。选择后还需确认才会入账。", warn = true)
            if (!transfer && CaptureEntryPolicy.weakMatch(draft) && draft.likelyDuplicateOf == null) {
                Spacer(Modifier.height(8.dp))
                Notice("有金额和商户相近的待确认记录。不能确定是否同一笔，请逐笔核对。", warn = true)
            }
            if (!transfer && draft.likelyDuplicateOf != null) {
                Spacer(Modifier.height(8.dp))
                Notice(if (CaptureEntryPolicy.weakMatch(draft)) "发现相似流水，请先对照商户、时间和账户。" else if (kapi.core.auto.PaymentLink.needsReview(draft.rawText))
                    "微信已识别同金额付款；若是同一次消费，请保留微信记录并丢弃这条。"
                    else "账本里已经有一笔金额、时间都接近的。确认前先翻一下账本。", warn = true)
            }

            if (!draft.rawText.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        // 展开/收起是整块文字可点，所以不收缩padding——
                        // 涟漪要铺满这一行的可点区域，用户才知道能点哪儿
                        .glassClickable { expanded = !expanded }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Outlined.Visibility, null,
                        tint = InkFaint, modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (expanded) "收起原文" else "看看读到了什么",
                        style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                        color = InkSoft,
                    )
                    Icon(
                        Icons.Filled.ExpandMore, null,
                        tint = InkFaint,
                        modifier = Modifier.size(15.dp),
                    )
                }
                AnimatedVisibility(visible = expanded) {
                    Text(
                        draft.rawText.orEmpty().removePrefix(RMB_AMOUNT_REVIEW_TAG),
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        color = InkSoft,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(androidx.compose.material3.MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .36f))
                            .padding(12.dp),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            if (rmbReview && draft.amountMinor > 0 && settlementProblem == null)
                MiniAction("修改金额", InkSoft, enabled, onEditRmbAmount)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (rmbReview && draft.amountMinor <= 0 && settlementProblem == null) {
                    MiniAction("填写金额", BrandDeep, enabled, onEditRmbAmount)
                } else if (unknown && settlementProblem == null) {
                    MiniAction("选支出", BrandDeep, enabled) { onChooseDirection("EXPENSE") }
                    MiniAction("选收入", BrandDeep, enabled) { onChooseDirection("INCOME") }
                } else MiniAction(if(settlementProblem!=null)"不可入账" else if(transfer)"确认划转" else if(draft.amountMinor<=0)"核对币种" else if(draft.needsComparison())"对照记录" else if(fieldReview!=null)"核对后入账" else "记下", BrandDeep, enabled = enabled && settlementProblem==null && (!merchantMissing || draft.amountMinor<=0), onClick = onConfirm)
                Spacer(Modifier.weight(1f))
                MiniAction("忽略", InkSoft, enabled = enabled, onClick = onDiscard)
            }
        }
    }
}

@Composable
private fun Notice(text: String, warn: Boolean = false) {
    Text(
        text = text,
        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
        color = if (warn) ExpenseRed else InkSoft,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background((if (warn) ExpenseRed else Brand).copy(alpha = 0.08f))
            .padding(horizontal = 10.dp, vertical = 7.dp),
    )
}

@Composable
private fun MiniAction(
    label: String,
    color: Color,
    enabled: Boolean,
    onClick: () -> Unit = {},
) {
    Text(
        text = label,
        style = androidx.compose.material3.MaterialTheme.typography.labelLarge,
        color = if (enabled) color else InkFaint,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(color.copy(alpha = if (enabled) 0.10f else 0.04f))
            // 上一版这里是 indication = null，理由是"自定义按钮要干净"，
            // 实际效果是整个 App 点下去毫无反馈。glassClickable 补回涟漪，
            // 并且额外加一层 0.955 的按压缩放——涟漪只说明"这里能点"，
            // 缩放才说明"它被按下去了"。
            .glassClickable(enabled = enabled) { onClick() }
            .padding(horizontal = 12.dp, vertical = 14.dp),
    )
}

