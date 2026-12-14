@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package kapi.ledger.ui

import android.net.Uri
import kapi.ledger.diagnostics.DiagnosticLog as Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.outlined.Backspace
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kapi.core.auto.SubWallet
import kapi.core.llm.Direction
import kapi.ledger.data.CategoryEntity
import kapi.ledger.data.LedgerRepository
import kapi.ledger.data.availableIn
import kapi.core.llm.Money
import kapi.ledger.llm.LlmClient
import kapi.ledger.llm.LlmFailure
import kapi.ledger.llm.LlmStore
import kapi.ledger.llm.ScreenshotLoader
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val KEYPAD = listOf(
    listOf("1", "2", "3"),
    listOf("4", "5", "6"),
    listOf("7", "8", "9"),
    listOf(".", "0", "del"),
)

private val TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

/** 截图识别的界面状态。没开始 / 进行中 / 出结果或出错误。 */
private sealed interface RecognizeState {
    data object Idle : RecognizeState
    data class Busy(val message: String) : RecognizeState
    data class Done(
        val draft: kapi.core.llm.TransactionDraft,
        /** 端侧（离线 OCR）还是云端大模型，横幅要说清楚。 */
        val onDevice: Boolean,
        val suggestion: kapi.ledger.data.BillScreenshotSuggestion,
    ) : RecognizeState
    data class Fail(val detail: String) : RecognizeState
}

/**
 * 记一笔。
 *
 * 金额是唯一的必填项，其余全部可以留空后补。理由很实际：付款通知弹出来的那
 * 一秒用户只想记下"花了多少"，让他先选分类再选账户会把这条路径的完成率拉到
 * 一半以下。所以键盘在最下面、大号金额在最上面，中间全是可跳过的。
 */
@Composable
fun AddTransactionScreen(
    vm: LedgerViewModel,
    onDone: () -> Unit,
    llmStore: LlmStore? = null,
    llmClient: LlmClient? = null,
    onOpenLlmSettings: () -> Unit = {},
    /** 保存前的内容判重（同商户+同金额+同方向+同日）。命中不拦死，
     * 弹确认——识别同一笔两次是用户自由，但必须是他知情的选择。 */
    findDuplicateTxn: suspend (String, Long, String, Long) -> kapi.ledger.data.TxnEntity? = { _, _, _, _ -> null },
    modifier: Modifier = Modifier,
) {
    val categories by vm.categories.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val ledgerId by vm.selectedLedger.collectAsStateWithLifecycle()
    val manualAccounts = remember(accounts, ledgerId) {
        accounts.filter { !it.deleted && !it.hidden && it.currency == "CNY" && it.availableIn(ledgerId) }
    }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var amount by rememberSaveable { mutableStateOf("") }
    var isExpense by rememberSaveable { mutableStateOf(true) }
    var categoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var accountId by rememberSaveable { mutableStateOf(LedgerViewModel.DEFAULT_ACCOUNT_ID) }
    var note by rememberSaveable { mutableStateOf("") }
    var merchant by rememberSaveable { mutableStateOf("") }
    var occurredAt by rememberSaveable { mutableStateOf(LocalDateTime.now()) }
    var recognize by remember { mutableStateOf<RecognizeState>(RecognizeState.Idle) }
    var recognizedSource by rememberSaveable { mutableStateOf("MANUAL") }
    var recognizedConfidence by rememberSaveable { mutableStateOf(1.0) }
    var recognizedTimeEvidence by rememberSaveable { mutableStateOf<String?>(null) }
    var currencyJson by rememberSaveable {mutableStateOf<String?>(null)}
    var calculator by remember {mutableStateOf(false)}
    var currencyChooser by remember {mutableStateOf(false)}
    var currencyCaptureText by rememberSaveable {mutableStateOf<String?>(null)}
    var foreignCode by remember {mutableStateOf<String?>(null)}
    var foreignAmount by remember {mutableStateOf("")}
    var categoryDecision by remember { mutableStateOf<kapi.core.auto.CategoryIntelligence.Decision?>(null) }
    var categoryManuallyPicked by rememberSaveable { mutableStateOf(false) }
    var tags by rememberSaveable { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var duplicateSave by remember { mutableStateOf<(suspend () -> Unit)?>(null) }
    androidx.activity.compose.BackHandler(enabled = saving) {}
    LaunchedEffect(accountId,isExpense,merchant,note,ledgerId,recognize) {
        val done=recognize as? RecognizeState.Done ?: return@LaunchedEffect
        if(categoryManuallyPicked) return@LaunchedEffect
        val raw=done.suggestion.evidenceText.takeIf {merchant==done.draft.merchant && note==done.draft.note} ?: kapi.core.auto.CategoryRules.importText(note)
        val next=vm.categoryDecision(ledgerId,merchant,raw,if(isExpense) "EXPENSE" else "INCOME",accountId)
        categoryDecision=next
        if(next.categoryId!=null || next.needsReview) categoryId=next.categoryId
    }
    LaunchedEffect(manualAccounts, accounts) {
        if (accounts.isNotEmpty() && manualAccounts.none { it.id == accountId }) accountId = ""
    }
    LaunchedEffect(Unit) { /* 建议标签在输入时由 repo 提供（见下） */ }
    // 分类选择器（咔皮式下钻宫格）与系统键盘可见性
    var showCategoryPicker by remember { mutableStateOf(false) }
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    // ---- 截图识别 ----
    /** 把识别出的草稿回填表单。两条识别路径共用：金额用「元」字符串回填，
     * 精度到分——不能拿 Long 除 100 再拼，那样 23.50 会变成 23.5 看着像小数点错了。 */
    fun applySuggestion(suggestion: kapi.ledger.data.BillScreenshotSuggestion, onDevice: Boolean) {
        val best = suggestion.draft
        amount = Money.toYuanDisplay(best.amountMinor)
        isExpense = best.direction != Direction.INCOME
        merchant = best.merchant.orEmpty()
        note = best.note.orEmpty()
        categoryId = suggestion.categoryId
        categoryDecision = suggestion.classification
        categoryManuallyPicked = false
        recognizedSource = if (onDevice) "LOCAL_FALLBACK" else "LLM"
        recognizedConfidence = best.confidence
        recognizedTimeEvidence = kapi.core.auto.TransactionTime.encode(suggestion.time)
        suggestion.accountId?.let { accountId = it }
        occurredAt = Instant.ofEpochMilli(best.occurredAt).atZone(ZoneId.systemDefault()).toLocalDateTime()
    }

    suspend fun recognizeImage(uri: Uri): RecognizeState = try {
        val result = kapi.ledger.llm.ScreenshotRecognition.bill(
            context, uri, llmStore?.load() ?: kapi.core.llm.LlmConfig(), llmClient,
            categories.map { it.name }, onCloud = { cloudOnly ->
                recognize = RecognizeState.Busy(if (cloudOnly) "云端大模型看图中…" else "端侧没读出来，云端大模型看图中…")
            },
        )
        val suggestion = vm.suggestScreenshot(result.draft, result.text, onDevice = result.onDevice)
        applySuggestion(suggestion, onDevice = result.onDevice)
        currencyJson=result.text?.let {kapi.core.auto.ForeignReceipt.fromSettlement(it,result.draft.amountMinor,result.draft.occurredAt)?.encode()}
        currencyCaptureText=result.foreign?.raw
        result.foreign?.let {fx->amount="";currencyJson=null;foreignCode=fx.currency;foreignAmount=fx.amount;currencyChooser=true}
        RecognizeState.Done(suggestion.draft, onDevice = result.onDevice, suggestion = suggestion)
    } catch (e: ScreenshotLoader.LoadFailed) {
        RecognizeState.Fail(e.message ?: "这张图读不出来，换一张试试")
    } catch (e: LlmFailure) {
        Log.e("AddTxn", "截图识别失败: ${e.javaClass.name}", e)
        RecognizeState.Fail(e.detail)
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        recognize = RecognizeState.Busy(if (llmStore?.load()?.cloudOnlyScreenshots == true) "云端大模型看图中…" else "端侧识别中…")
        scope.launch {
            recognize = runCatching { recognizeImage(uri) }.getOrElse { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e("AddTxn", "截图识别失败: ${e.javaClass.name}", e)
                RecognizeState.Fail(e.message ?: "识别失败，可以直接手输")
            }
        }
    }

    val visibleCategories = remember(categories, isExpense) {
        categories.filter { it.kind == if (isExpense) "EXPENSE" else "INCOME" }
    }

    // 切换收支方向后，原来选中的分类可能已经不在候选里。
    // 留着它会存下一笔"支出 + 收入分类"的矛盾数据，而界面上完全看不出来。
    LaunchedEffect(visibleCategories) {
        if (categoryId != null && visibleCategories.none { it.id == categoryId }) {
            categoryId = null
        }
    }

    val amountMinor = remember(amount) { parseAmountToMinor(amount) }
    val canSave = (amountMinor ?: 0L) > 0 && manualAccounts.any { it.id == accountId } && !saving && recognize !is RecognizeState.Busy

    Column(
        // 同样不铺不透明底色，否则液态背景被盖死、玻璃退化成灰块。
        // 「记一笔」是全屏模态页，但它仍然走 KapiRoot 的同一套背景。
        //
        // imePadding：edge-to-edge 下 adjustResize 不会自动给键盘让位，
        // 商户/备注拉起系统键盘时它会整个盖在内容上——"键盘显示不全/内容
        // 被吃掉"的根源。加 imePadding 后窗口内容随键盘上收。
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        PageHeader("记一笔", { if (!saving) onDone() }, close = true, backDescription = "关闭",
            modifier = Modifier.statusBarsPadding(), trailing = {
                AppIconButton(enabled = !saving && recognize !is RecognizeState.Busy, onClick = {
                    recognize = RecognizeState.Idle
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Icon(Icons.Filled.ImageSearch, "从截图识别", tint = BrandDeep) }
            })

        // ---- 表单中段：可滚动 ----
        // 数字键盘必须**完整**可见（它是最常按的东西），所以它和保存键钉在
        // 底部，中段字段放进修不过的滚动区——内容总高超过一屏时滚上去看，
        // 键盘永远在。上一版没有这个分区，内容一多键盘就被顶出屏幕外。
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {

            // The photo action stays available in the header; recognition feedback appears only after picking.
            if (recognize != RecognizeState.Idle) {
                RecognizeBar(state = recognize, cloudOnly = llmStore?.load()?.cloudOnlyScreenshots == true, onPick = {
                    recognize = RecognizeState.Idle
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }, onConfigure = onOpenLlmSettings)
                Spacer(Modifier.height(12.dp))
            }

            // ---- 金额 ----
            Box(
                Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (amount.isEmpty()) "0.00" else amount,
                    style = AmountBig,
                    maxLines = 1,
                    modifier=Modifier.glassClickable {calculator=true}.testTag("add.calculator"),
                    color = when {
                        amount.isEmpty() -> InkSoft.copy(alpha = 0.75f)
                        isExpense -> ExpenseRed
                        else -> IncomeGreen
                    },
                )
            }
            AppTextButton(onClick={currencyChooser=true},modifier=Modifier.align(Alignment.CenterHorizontally).testTag("add.currency")) {
                Text(kapi.core.llm.CurrencyConversion.decode(currencyJson)?.let {it.currency+" "+it.originalAmount+" · "+(if(it.kind=="IDENTIFIED")"币种已确认" else if(it.kind=="SETTLED")"人民币实付" else "参考换算")} ?: "外币换算")
            }

            // ---- 支出 / 收入 ----
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SegmentedTab("支出", isExpense, Modifier.weight(1f)) { isExpense = true }
                SegmentedTab("收入", !isExpense, Modifier.weight(1f)) { isExpense = false }
            }

            categoryDecision?.let {decision->
                Text(if(categoryManuallyPicked) "分类依据：你的本次选择" else "分类依据：${decision.reason}",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    decision.candidates.mapNotNull {option->visibleCategories.firstOrNull{it.id==option.categoryId}}.forEach {candidate->
                        ChoiceChip(selected=categoryId==candidate.id,onClick={categoryId=candidate.id;categoryManuallyPicked=true},label={Text(candidate.name)},modifier=Modifier.semantics {contentDescription="分类候选：${candidate.name}"})
                    }
                }
            }
            // ---- 分类（咔皮式一行 + 下钻宫格）----
            // 原来是横滑小 chips 墙：50 多个分类一屏只露 4 颗，滑动找类目
            // 要划好几屏。咔皮的构造是一行式——「分类  支出：餐饮-快餐 ›」，
            // 点击下钻进宫格选择器。这里照搬：行显示已选路径，宫格两级
            // （大类图标 → 细类），选中即回填。
            if (visibleCategories.isNotEmpty()) {
                val selectedCat = visibleCategories.firstOrNull { it.id == categoryId }
                val selectedPath = selectedCat?.let { c ->
                    val parent = visibleCategories.firstOrNull { it.id == c.parentId }
                    if (parent != null) parent.name + "/" + c.name else c.name
                }
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp).clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .35f))
                        .glassClickable { showCategoryPicker = true }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("分类", style = MaterialTheme.typography.bodyMedium, color = InkSoft)
                    Spacer(Modifier.width(12.dp))
                    if (selectedCat != null) {
                        CategoryArtwork(selectedCat.name, selectedCat.icon, size = 25.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        selectedPath ?: "未选择",
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (selectedCat != null) MaterialTheme.colorScheme.onSurface else InkFaint,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = InkFaint,
                    )
                }
            }

            // ---- 账户 ----
            // 子钱包（余额宝/零钱/花呗…）是自动记账铺的平台行，手动记一笔
            // 默认**不显示**——十颗芯片的噪音（2026-10-03 用户反馈）。
            // 默认只列主账户（现金/银行卡/支付宝/微信）+ 用户自建；当前选中
            // 的恰好是子钱包时（识别回填）它单独保留；「子钱包」钮展开全部。
            if (manualAccounts.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                SectionLabel("账户")
                val subAccounts = manualAccounts.filter { it.id in SubWallet.ACCOUNT_IDS }
                val primary = manualAccounts.filter { it.id !in SubWallet.ACCOUNT_IDS }
                val selectedIsSub = subAccounts.any { it.id == accountId }
                var showSubWallets by remember { mutableStateOf(selectedIsSub) }
                val visibleAccounts = if (showSubWallets) manualAccounts else (subAccounts.filter { it.id == accountId } + primary).distinctBy { it.id }
                val accountRowState = rememberLazyListState()
                LaunchedEffect(accountId, visibleAccounts.map { it.id }) {
                    val selected = visibleAccounts.indexOfFirst { it.id == accountId }
                    if (selected >= 0) accountRowState.animateScrollToItem(selected)
                }
                LazyRow(
                    state = accountRowState,
                    contentPadding = PaddingValues(horizontal = 0.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(visibleAccounts, key = { it.id }) { a ->
                        Chip(
                            text = a.name,
                            selected = a.id == accountId,
                            tone = AccountTone,
                            onClick = { accountId = a.id },
                        )
                    }
                    if (subAccounts.isNotEmpty() && !showSubWallets) {
                        item(key = "sub-toggle") {
                            Chip(
                                text = "子钱包 +${subAccounts.size}",
                                selected = false,
                                tone = AccountTone,
                                onClick = { showSubWallets = true },
                            )
                        }
                    }
                }
            } else {
                Text("当前账本没有可用的人民币账户，请到设置的账户管理中调整。", color = InkSoft,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 14.dp))
            }

            Spacer(Modifier.height(16.dp))

            // ---- 商户 / 备注 ----
            CompactField(merchant, "商户（可留空）") { merchant = it }
            Spacer(Modifier.height(8.dp))
            CompactField(note, "备注（可留空）") { note = it }

            // ---- 标签（可选，逗号分隔；跨分类聚合用）----
            Spacer(Modifier.height(8.dp))
            CompactField(tags, "标签（可选，逗号分隔）") { tags = it }

            // ---- 时间 ----
            Spacer(Modifier.height(10.dp))
            val isToday = occurredAt.toLocalDate() == LocalDate.now()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .clickable {
                        // 补记只需要「今天/昨天」两档。完整的日期选择器会把一个
                        // 两秒钟的操作变成一屏表单，是这类 App 最常见的流失点。
                        occurredAt = if (isToday) {
                            LocalDateTime.now().minusDays(1)
                        } else {
                            LocalDateTime.now()
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("时间", style = MaterialTheme.typography.bodyMedium, color = InkSoft)
                Spacer(Modifier.width(12.dp))
                Text(
                    TIME_FMT.format(occurredAt),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (isToday) "改成昨天" else "改回今天",
                    style = MaterialTheme.typography.labelMedium,
                    color = Brand,
                )
            }
        }

        // ---- 保存（钉底，永远可见）----
        fun snapshotSave(minor: Long): suspend () -> Unit {
            val expense = isExpense; val account = accountId; val category = categoryId
            val memo = note; val counterparty = merchant; val at = localDateTimeToMillis(occurredAt)
            val labels = tags.split("，", ",").map { it.trim() }.filter { it.isNotEmpty() }
            val source = if (categoryManuallyPicked) "MANUAL" else recognizedSource
            val confidence = recognizedConfidence; val evidence = recognizedTimeEvidence
            val originalCurrencyText=currencyCaptureText
            val fx=currencyJson?.takeIf {kapi.core.llm.CurrencyConversion.decode(it)?.baseAmountMinor==minor}
            return {
                check(originalCurrencyText==null || fx!=null) {"请先核对币种与人民币金额"}
                check(categoryManuallyPicked || categoryDecision?.needsReview!=true) {"请先核对并选择分类"}
                vm.saveTransaction(
                    amountMinor = minor,
                    isExpense = expense, accountId = account, categoryId = category,
                    note = memo, merchant = counterparty, occurredAt = at, tags = labels,
                    source = source, confidence = confidence, timeEvidenceJson = evidence,currencyConversionJson=fx,captureText=originalCurrencyText,
                )
                onDone()
            }
        }
        fun showSaveError(error: Throwable) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            saveError = "保存失败：" + (error.message ?: "请重试，当前填写内容已保留")
        }
        fun doSave(operation: suspend () -> Unit) {
            if (saving) return
            saving = true; saveError = null
            scope.launch { try { operation() } catch (e: Throwable) { showSaveError(e) } finally { saving = false } }
        }

        var showDupConfirm by remember { mutableStateOf(false) }
        var dupTxn by remember { mutableStateOf<kapi.ledger.data.TxnEntity?>(null) }
        saveError?.let { Text(it, color = ExpenseRed, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) }
        AppPrimaryButton(
            onClick = {
                if (!canSave || saving) return@AppPrimaryButton
                val minor = amountMinor ?: return@AppPrimaryButton
                val operation = snapshotSave(minor)
                val counterparty = merchant.trim(); val direction = if (isExpense) "EXPENSE" else "INCOME"
                val at = localDateTimeToMillis(occurredAt)
                saving = true; saveError = null
                scope.launch {
                  try {
                    // 保存前查重。读屏路径早就拦自动重复了，这里补上手动/
                    // 截图识别路径：识别出的账单和已有记录同商户+同金额+
                    // 同发生日时，弹确认而不是默默记两笔（2026-10-03 用户报）。
                    val dup = findDuplicateTxn(
                        counterparty, minor, direction, at,
                    )
                    if (dup != null) {
                        dupTxn = dup
                        duplicateSave = operation
                        showDupConfirm = true
                    } else {
                        operation()
                    }
                  } catch (e: Throwable) { showSaveError(e) } finally { saving = false }
                }
            },
            enabled = canSave,
            shape = MaterialTheme.shapes.medium,
            colors = ButtonDefaults.buttonColors(
                containerColor = Brand,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                disabledContentColor = InkFaint,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .heightIn(min = 50.dp),
        ) {
            Text(if (saving) "保存中…" else "保存", style = MaterialTheme.typography.titleMedium)
        }

        if (showDupConfirm && dupTxn != null) {
            val dupTime = dupTxn!!.let {
                java.time.Instant.ofEpochMilli(it.occurredAt)
                    .atZone(java.time.ZoneId.systemDefault())
                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
            }
            FormDialog(
                onDismissRequest = { showDupConfirm = false },
                title = { Text("账本里已有这笔", color = Ink) },
                text = {
                    Text(
                        "已有一笔「${dupTxn!!.merchant ?: "未命名"}」在 $dupTime 记过 " +
                            Money.toYuanDisplay(dupTxn!!.amountMinor) + " 元，和这笔同商户、同金额、同一天。\n\n" +
                            "是同一笔就不用再记；确实又消费了一次，再保存。",
                        color = InkSoft,
                    )
                },
                confirmButton = {
                    DialogConfirmButton(onClick = {
                        showDupConfirm = false
                        duplicateSave?.let(::doSave)
                        duplicateSave = null
                    }) { Text("确实又一笔，保存") }
                },
                dismissButton = {
                    DialogDismissButton(onClick = { showDupConfirm = false }) { Text("不记了", color = InkSoft) }
                },
            )
        }

        // 自定义数字键盘与系统键盘互斥：商户/备注拉起系统键盘时把数字盘
        // 收起来——两块键盘叠在一屏，既挤又会让系统键盘显示不全。
        if (!imeVisible) {
            Spacer(Modifier.height(12.dp))
            Keypad(
                onDigit = { d ->
                    amount = when {
                        d == "." && amount.contains(".") -> amount
                        d == "." && amount.isEmpty() -> "0."
                        amount == "0" -> d
                        else -> amount + d
                    }
                },
                onDelete = { amount = amount.dropLast(1) },
            )
        } else {
            Spacer(Modifier.height(8.dp))
        }
    }

    if(calculator)AmountCalculatorSheet(amount,{calculator=false}){amount=it;currencyJson=null;calculator=false}
    if(currencyChooser)CurrencyConversionSheet(currencyJson,localDateTimeToMillis(occurredAt),foreignCode,foreignAmount,{currencyChooser=false}) {
        currencyJson=it?.encode();it?.let {fx->amount=Money.toYuanDisplay(fx.baseAmountMinor)};currencyChooser=false
    }
    if (showCategoryPicker) {
        CategoryPickerSheet(
            categories = visibleCategories,
            isExpense = isExpense,
            selectedId = categoryId,
            onPick = { categoryId = it?.id; categoryManuallyPicked = true },
            onDismiss = { showCategoryPicker = false },
            // 自建分类落库后拿不回完整行（Flow 还没重发），按已知字段
            // 拼一个展示行——onPick 只用 id/名字/父级，够。
            onCreate = { name, parentId, icon ->
                val kind = if (isExpense) "EXPENSE" else "INCOME"
                vm.createCategory(name, kind, parentId, icon)?.let { id ->
                    CategoryEntity(
                        id = id,
                        ledgerId = kapi.ledger.data.managementLedger(ledgerId),
                        parentId = parentId,
                        name = name,
                        icon = icon,
                        kind = kind,
                        sortOrder = 99,
                    )
                }
            },
        )
    }
}

@Composable
private fun SegmentedTab(
    text: String,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) MaterialTheme.colorScheme.surface else androidx.compose.ui.graphics.Color.Transparent)
            .glassClickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
            color = if (selected) MaterialTheme.colorScheme.onSurface else InkSoft,
        )
    }
}

/**
 * 截图识别入口 + 结果横幅。
 *
 * 状态全部在这个组件里表达，不去改表单本身：识别失败绝不能让用户已经手输的
 * 金额消失。所以 [RecognizeState.Fail] 只显示一句话，表单一个字段都不动。
 */
@Composable
private fun RecognizeBar(
    state: RecognizeState,
    cloudOnly: Boolean,
    onPick: () -> Unit,
    onConfigure: () -> Unit,
) {
    when (state) {
        is RecognizeState.Busy -> Banner(Brand, state.message)
        is RecognizeState.Fail -> {
            Banner(ExpenseRed, state.detail)
            AppTextButton(onClick = onConfigure) { Text("云端识别设置") }
        }
        is RecognizeState.Done -> {
            val low = state.draft.confidence < 0.5
            Banner(if (low) ExpenseRed else Brand, buildString {
                append(if (state.onDevice) "端侧识别出来了" else "云端识别出来了")
                state.draft.merchant?.let { append(" · $it") }
                append(if (low) "。把握不大，麻烦核一下金额和分类" else "，核一下再保存")
            })
            val suggestion = state.suggestion
            val time = suggestion.time
            val dt = Instant.ofEpochMilli(time.selectedAt).atZone(ZoneId.systemDefault()).toLocalDateTime()
            val timeText = when (time.precision) {
                "READ_TIME" -> "未识别，暂用当前时间，请核对"
                "DATE" -> "${dt.toLocalDate()}（只读到日期，请核对时分）"
                "CLOCK" -> "${dt.toLocalTime()}（请核对交易日期）"
                "MINUTE" -> dt.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                "MODEL" -> "${TIME_FMT.format(dt)}（云端建议，请核对）"
                else -> TIME_FMT.format(dt)
            }
            Spacer(Modifier.height(8.dp))
            Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surface).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                suggestion.classification?.let {Text("分类依据：${it.reason}",style=MaterialTheme.typography.bodySmall,color=InkSoft)}
                Text("分类：${suggestion.categoryPath ?: "未识别，请选择"}", style = MaterialTheme.typography.bodyMedium, color = Ink)
                Text("账户：${suggestion.accountName ?: "未匹配，保留当前账户，请核对"}", style = MaterialTheme.typography.bodyMedium, color = Ink)
                Text("时间：$timeText", style = MaterialTheme.typography.bodyMedium, color = InkSoft)
            }
        }
        RecognizeState.Idle -> Unit
    }
    if (state !is RecognizeState.Busy) {
        if (state != RecognizeState.Idle) Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface).glassClickable { onPick() }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.ImageSearch, contentDescription = null, tint = Brand, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(if (state == RecognizeState.Idle) "从截图识别" else "重新选图",
                    style = MaterialTheme.typography.bodyLarge, color = Ink)
                Text(if (cloudOnly) "直接使用已配置的云端模型；核对后保存" else "先在手机上识别，无需配置云端；核对后保存",
                    style = MaterialTheme.typography.bodySmall, color = InkFaint)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = InkFaint)
        }
    }
}

@Composable
private fun Banner(color: Color, text: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(color.copy(alpha = 0.10f))
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .padding(top = 2.dp)
                .size(7.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

@Composable
private fun SectionLabel(text: String) {    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = InkFaint,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

@Composable
private fun Chip(
    text: String,
    selected: Boolean,
    tone: CategoryTone,
    onClick: () -> Unit,
) {
    // 未选中时也保留一层很淡的分类色底 + 彩色字：分类色是这个 App 里唯一
    // 跨页面一致的东西，用户在统计页认的是颜色，这里不给色就等于断掉这条线索。
    // 选中靠「底色更实 + 描边 + 加粗」三重区分，不只靠颜色（色觉障碍也要能看出）。
    val border = if (selected) 1.5.dp else 1.dp
    val borderColor = if (selected) tone.base else tone.base.copy(alpha = 0.20f)
    val container = if (selected) tone.base.copy(alpha = 0.22f) else tone.base.copy(alpha = 0.09f)
    val content = if (selected) tone.base else tone.base.copy(alpha = 0.82f)
    Row(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .clip(MaterialTheme.shapes.small)
            .background(container)
            .border(border, borderColor, MaterialTheme.shapes.small)
            .glassClickable { onClick() }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        // 图标和文字同色。分类一多（内置 11 个支出 + 6 个收入）就横着滚，
        // 全靠文字的话第一屏和第二屏长得一样；图标让每一颗 chip 一眼可辨。
        // chip 高度只有 34dp，图标给 15dp 再高一点字就被挤到贴边了。
        //
        // 有 emoji（对标咔皮的彩色分类图标）优先 emoji——🍳🧋⛽ 的辨识度比
        // 一排同款单色线性图标高得多。emoji 表没收录的名字（账户四件套、
        // 自建分类）退回矢量图标，别硬塞问号。
        val emoji = CategoryEmoji.emojiOf(text)
        if (emoji != null) {
            Text(
                text = emoji,
                fontSize = 15.sp,
                maxLines = 1,
            )
        } else {
            Icon(
                imageVector = CategoryIcons.of(text),
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(15.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = content,
        )
    }
}

@Composable
private fun CompactField(value: String, label: String, onChange: (String) -> Unit) {
    FormField(
        value = value,
        onValueChange = onChange,
        placeholder = {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = InkFaint)
        },
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        textStyle = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Keypad(onDigit: (String) -> Unit, onDelete: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            // 必须避开系统导航条。edge-to-edge 之后键盘贴着屏幕底边画，
            // 最后一排的「0 / ⌫」会被手势条压住——而这两个恰恰是记账时最常按的键。
            .navigationBarsPadding()
    ) {
        for (rowKeys in KEYPAD) {
            Row(Modifier.fillMaxWidth()) {
                for (key in rowKeys) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(58.dp)
                            .clickable { if (key == "del") onDelete() else onDigit(key) },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (key == "del") {
                            Icon(
                                Icons.Outlined.Backspace,
                                contentDescription = "删除",
                                tint = InkSoft,
                                modifier = Modifier.size(22.dp),
                            )
                        } else {
                            Text(
                                text = key,
                                fontSize = 24.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 纯函数
// ---------------------------------------------------------------------------

/**
 * 键盘上的数字串 → 分。
 *
 * 允许中间态（"0."、"12."），解析不出就返回 null，保存按钮据此禁用。
 * 只允许一个小数点、最多两位小数——用户在这里输"12.345"几乎一定是手滑，
 * 直接存成 1235 分比让他看到自己输错更糟。
 *
 * 走 BigDecimal 不走 Double：这里算错一分钱，用户记的就是错的账。
 */
fun parseAmountToMinor(text: String): Long? {
    val s = text.trim()
    if (s.isEmpty()) return null
    // 一个可选小数点 + 最多两位小数。中间态 "12." 也放行，用户打完小数点
    // 那一刻按钮不该突然变灰。
    if (!s.matches(Regex("^\\d*\\.?\\d{0,2}$"))) return null
    // 光一个 "." 没有数字，不是一笔账。
    if (s.none { it.isDigit() }) return null
    // BigDecimal("12.") 直接抛 NumberFormatException，先把尾随小数点摘掉。
    val normalized = s.removeSuffix(".")
    if (normalized.isEmpty()) return null
    return runCatching { BigDecimal(normalized).movePointRight(2).longValueExact() }.getOrNull()
}

fun localDateTimeToMillis(dt: LocalDateTime, zone: ZoneId = ZoneId.systemDefault()): Long =
    dt.atZone(zone).toInstant().toEpochMilli()
