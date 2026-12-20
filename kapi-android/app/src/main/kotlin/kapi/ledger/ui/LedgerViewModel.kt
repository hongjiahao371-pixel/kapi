package kapi.ledger.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kapi.ledger.auto.AutoBookStore
import kapi.ledger.data.AccountEntity
import kapi.ledger.data.CategoryEntity
import kapi.ledger.data.LedgerRepository
import kapi.ledger.data.MonthSummary
import kapi.ledger.data.TxnEntity
import kapi.ledger.sync.SyncCoordinator
import kapi.ledger.sync.SyncEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** 顶部汇总条要显示的全部内容，一次算完。 */
data class LedgerUiState(
    val month: YearMonth = YearMonth.now(),
    val rows: List<TxnEntity> = emptyList(),
    val summary: MonthSummary = MonthSummary(),
    val pendingCount: Int = 0,
    val isPaired: Boolean = false,
    val lastSyncAt: Long = 0L,
    val lastError: String? = null,
    val loaded: Boolean = false,
    val ledgerId: String = LedgerRepository.DEFAULT_LEDGER_ID,
    val pendingFamilyJoin: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
class LedgerViewModel(
    private val repo: LedgerRepository,
    private val sync: SyncCoordinator,
    private val autoBookStore: AutoBookStore? = null,
) : ViewModel() {

    private val month = MutableStateFlow(YearMonth.now())

    /**
     * 配对/断开/同步之后要手动戳一下 UI。
     *
     * `isPaired` 存在 SharedPreferences 里，不是 Flow，所以它自己不会通知界面。
     * 少了这个计数器，用户配完 NAS 看到的还是"未连接"，会以为没成功而反复配。
     */
    private val refreshTick = MutableStateFlow(0L)

    val selectedLedger = repo.selectedLedger
    private val monthFlow = combine(month, selectedLedger) { m,id -> m to id }.flatMapLatest { (m,id) ->
        combine(repo.observeMonth(m, ledgerId=id), repo.observeSummary(m, ledgerId=id)) { rows, sum ->
            LedgerUiState(month = m, rows = rows, summary = sum, loaded = true, ledgerId=id)
        }.onStart { emit(LedgerUiState(month=m, ledgerId=id)) }
    }

    val state: StateFlow<LedgerUiState> = combine(
        monthFlow,
        repo.observePendingCount(),
        repo.observeSyncState(),
        refreshTick,
    ) { base, pending, syncState, _ ->
        base.copy(
            pendingCount = pending,
            isPaired = sync.isPaired,
            pendingFamilyJoin = sync.pendingFamilyJoin,
            lastSyncAt = syncState?.lastSyncAt ?: 0L,
            lastError = syncState?.lastError,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LedgerUiState())

    val categories: StateFlow<List<CategoryEntity>> = selectedLedger.flatMapLatest { id ->
        repo.observeCategories(id.takeIf {kapi.core.sync.SyncNamespace.isFamilyId(it)} ?: LedgerRepository.DEFAULT_LEDGER_ID)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val historicalNames = selectedLedger.flatMapLatest { repo.historicalAccounts(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    suspend fun reviewBill(target:TxnEntity, peer:TxnEntity?, restore:Boolean) {
        require(target.ledgerId==selectedLedger.value)
        repo.editor.reviewBill(target,peer,restore,sync.deviceId)
        if(!restore) autoBookStore?.forgetTxn(target.id)
    }

    val accounts: StateFlow<List<AccountEntity>> = selectedLedger.flatMapLatest { id ->
        repo.observeAccounts(id.takeIf {kapi.core.sync.SyncNamespace.isFamilyId(it)} ?: LedgerRepository.DEFAULT_LEDGER_ID)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // Retain the last presentation snapshot across tab disposal. No extra polling or writes.
    val familyAuthors = repo.observeFamilyAuthors().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
    val txnTags = repo.observeTxnTags().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val monthBudgets = combine(month, selectedLedger) { m,id -> m to id }.flatMapLatest { (m,id) ->
        repo.observeMonthBudgets(m,id).map { rows -> MonthBudgetSnapshot(m, rows, id) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val allRows = repo.observeAllTransactions().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    suspend fun registerRefund(id: String, amount: Long, account: String) = repo.editor.registerRefund(id, amount, System.currentTimeMillis(), account, sync.deviceId)
    suspend fun linkRefund(refundId: String, originalId: String) = repo.editor.linkRefund(refundId, originalId, sync.deviceId)
    suspend fun batchCategory(ids: Set<String>, category: String) { if(ids.size>1) kapi.core.pro.ProPolicy.require("bulk_organize",repo.hasPro());repo.editor.batchCategory(ids,category,sync.deviceId) }

    // ---- 操作 ----

    fun shiftMonth(delta: Long) {
        month.value = month.value.plusMonths(delta)
    }

    fun goToCurrentMonth() {
        month.value = YearMonth.now()
    }

    /**
     * 记一笔。
     *
     * 返回 true 表示已经落库。**落库先于同步**：用户按完保存就该看见这行，
     * 同步是后台的事，断网也不该让用户觉得自己没记上。
     */
    suspend fun categoryDecision(ledger:String,merchant:String?,text:String?,kind:String,account:String?) = repo.categoryDecision(ledger,merchant,text,kind,account)
    suspend fun suggestScreenshot(draft: kapi.core.llm.TransactionDraft, text: String?, onDevice: Boolean) =
        repo.suggestScreenshot(draft, text, onDevice)

    suspend fun saveTransaction(
        amountMinor: Long,
        isExpense: Boolean,
        accountId: String,
        categoryId: String?,
        note: String?,
        merchant: String?,
        occurredAt: Long,
        tags: List<String> = emptyList(),
        source: String = "MANUAL",
        confidence: Double = 1.0,
        timeEvidenceJson: String? = null,
        currencyConversionJson:String? = null,
        captureText:String? = null,
    ): String? {
        repo.ensureSeeded()
        val ledgerId = selectedLedger.value
        val txn = repo.editor.createTransaction(
            amountMinor = amountMinor,
            direction = if (isExpense) "EXPENSE" else "INCOME",
            accountId = accountId.ifBlank { DEFAULT_ACCOUNT_ID },
            occurredAt = occurredAt,
            ledgerId = ledgerId,
            deviceId = sync.deviceId,
            note = note,
            merchant = merchant,
            categoryId = categoryId,
            source = source, confidence = confidence, timeEvidenceJson = timeEvidenceJson, tags = tags,currencyConversionJson=currencyConversionJson,captureText=captureText,externalKey=captureText?.let(kapi.core.auto.PaymentId::importIdentity),
        )
        return txn.id
    }

    suspend fun familyPermissions(id:String):Pair<Boolean,String?> = repo.editor.canEdit(id) to repo.editor.recorderName(id)
    suspend fun requireEditable(ids:Collection<String>) {
        for(id in ids) require(repo.editor.canEdit(id)) {"包含其他成员的家庭账单，请只选择自己的记录"}
    }

    suspend fun correctTransaction(id:String,amount:Long,direction:String,account:String,category:String?,at:Long,merchant:String,note:String,currencyConversionJson:String?=null):Boolean {
        val old=if(autoBookStore!=null)repo.receiptRow(id) else null
        val saved=repo.editor.correctTransaction(id,amount,direction,account,category,at,merchant,note,sync.deviceId,currencyConversionJson)
        if(saved && old!=null && autoBookStore!=null && old.merchant!=merchant && old.direction==direction &&
            old.accountId==account && old.amountMinor==amount)repo.rememberMerchant(autoBookStore,id,old.merchant)
        return saved
    }

    /** 清空全部账单（软删+同步），并清自动记账草稿与去重戳。返回删掉的笔数。 */
    suspend fun clearAllBills(): Int {
        var n = 0
        // softDelete 逐笔走，保证 pending 标记与 NAS 同步一致
        val ids = repo.aliveTxnIds()
        for (id in ids) require(repo.editor.canEdit(id)) {"部分家庭账单属于其他成员，无法清空；请只选择自己的账单"}
        for (id in ids) {
            repo.editor.softDelete(id, sync.deviceId)
            autoBookStore?.forgetTxn(id)
            n++
        }
        repo.clearAutoDrafts()
        autoBookStore?.purgeAllStamps()
        return n
    }

    suspend fun deleteTransaction(id: String) {
        repo.editor.softDelete(id, sync.deviceId)
        // 这笔账如果是无障碍自动记的，去重戳还替它占着位——不清掉的话，
        // 同一详情页再进去会弹「已记录」，用户明明已经把账删了
        // （2026-10-04 OPPO 真机反馈）。
        autoBookStore?.forgetTxn(id)
    }

    /**
     * 改一笔账的分类。
     *
     * **这是自学习唯一的学习信号。** 自动分类判错时用户在这里改一次，
     * 同一个商户改够三次（[kapi.core.auto.MerchantLearning.MIN_OCCURRENCES]），
     * 之后这个商户的账就会自动按他选的那一档归。
     *
     * 走 [LocalEditWriter.editField] 而不是直接 UPDATE：分类是要同步到 NAS 的
     * 业务字段，直接改本地行的话，推送时服务端那一列还是旧的，
     * 换台手机拉下来就又变回去了。
     *
     * 只支持**设置**，不支持清空。`category_id` 为空时这个键在同步行里整个不存在，
     * 而合并层会用原值兜底——想清空得动同步层的编码约定，
     * 那个代价不值得为一个罕见操作付。
     */
    suspend fun setCategory(txnId: String, categoryId: String): Boolean =
        repo.editor.editField(txnId, "category_id", "\"$categoryId\"", sync.deviceId)

    /**
     * 新建一个用户自定义分类，返回它的 id；失败返回 null。
     *
     * 落在 [LedgerRepository] 上而不是这里直接 `repo.db`——db 是它的私有字段，
     * 而"建分类"本来就是账本初始化的一部分。
     */
    suspend fun createCategory(
        name: String,
        kind: String,
        parentId: String?,
        icon: String? = null,
    ): String? = repo.createCategory(name, kind, parentId, icon)

    /** 用户分类规则（设置 → 分类规则 编辑用）。 */
    fun observeCategoryRules() = selectedLedger.flatMapLatest { id ->
        repo.observeCategoryRules(id.takeIf {kapi.core.sync.SyncNamespace.isFamilyId(it)} ?: LedgerRepository.DEFAULT_LEDGER_ID)
    }

    suspend fun addCategoryRule(kind: String, pattern: String, categoryId: String): String? =
        repo.upsertCategoryRule(kind, pattern, categoryId)

    suspend fun deleteCategoryRule(id: String) = repo.deleteCategoryRule(id)

    suspend fun updateCategoryIcon(categoryId: String, icon: String?) =
        repo.updateCategoryIcon(categoryId, icon)

    suspend fun allTags(): List<String> = repo.allTags()

    suspend fun setTxnTags(txnId: String, tags: List<String>) = repo.setTxnTags(txnId, tags)

    fun observeTagMap() = repo.observeTxnTags()

    suspend fun pair(baseUrl: String, code: String): SyncCoordinator.PairOutcome {
        val outcome = sync.pair(baseUrl, code)
        // 配完立刻推一次。用户刚配好就点开 App 看到空列表，是最伤的体验。
        if (outcome is SyncCoordinator.PairOutcome.Paired) {
            runCatching { sync.syncNow() }
        }
        refreshTick.value++
        return outcome
    }

    suspend fun syncNow(): SyncEngine.SyncResult {
        val r = sync.syncNow()
        refreshTick.value++
        return r
    }

    fun disconnect() {
        sync.disconnect()
        refreshTick.value++
    }

    fun todayStartMillis(): Long =
        LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    companion object {
        const val DEFAULT_ACCOUNT_ID = "A1"
    }
}

/**
 * 手工 ViewModel 工厂。这个 App 的依赖图就三五个节点，Hilt 换不来什么。
 */
class LedgerViewModelFactory(
    private val repo: LedgerRepository,
    private val sync: SyncCoordinator,
    private val autoBookStore: AutoBookStore? = null,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(LedgerViewModel::class.java)) {
            "不认识这个 ViewModel: ${modelClass.name}"
        }
        return LedgerViewModel(repo, sync, autoBookStore) as T
    }
}

data class MonthBudgetSnapshot(val month: YearMonth, val rows: List<kapi.ledger.data.BudgetEntity>, val ledgerId: String = "L1")
