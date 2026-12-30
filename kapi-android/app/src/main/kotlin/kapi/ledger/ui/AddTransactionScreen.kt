@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class)
package kapi.ledger.ui

import android.net.Uri
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ExpandLess
import kapi.ledger.container
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.material3.HorizontalDivider
import kotlinx.coroutines.delay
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kapi.core.auto.CategoryIntelligence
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

/** A model fallback belongs to the original screenshot, not to an edited transaction. */
internal fun screenshotCategoryDecision(
    current: CategoryIntelligence.Decision, original: CategoryIntelligence.Decision?,
    unchanged: Boolean,
): CategoryIntelligence.Decision =
    if (unchanged && original?.source == "CLOUD" && current.categoryId == null && !current.needsReview)
        original else current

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
    val ledgers by remember(context) {context.container.db.ledgerDao().observeAll()}
        .collectAsStateWithLifecycle(initialValue=emptyList())
    val resolvedLedger = ledgers.firstOrNull {it.id==ledgerId}
    val ledgerName = resolvedLedger?.name ?: "待确认账本"
    val tones = kapiVisual()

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
    var categoryDecision by remember { mutableStateOf<CategoryIntelligence.Decision?>(null) }
    var categoryManuallyPicked by rememberSaveable { mutableStateOf(false) }
    var tags by rememberSaveable { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var duplicateSave by remember { mutableStateOf<(suspend () -> Unit)?>(null) }
    androidx.activity.compose.BackHandler(enabled = saving) {}
    // Do not let a save race an outstanding reclassification for an edited screenshot.
    val categoryRequest = remember(accountId, isExpense, merchant, note, ledgerId, recognize, categoryManuallyPicked) {
        if (recognize is RecognizeState.Done && !categoryManuallyPicked) Any() else null
    }
    var completedRequest by remember { mutableStateOf<Any?>(null) }
    val categoryPending = categoryRequest != null && categoryRequest !== completedRequest
    LaunchedEffect(categoryRequest) {
        if (categoryRequest == null) return@LaunchedEffect
        val done=recognize as? RecognizeState.Done ?: return@LaunchedEffect
        val sameText = merchant == done.draft.merchant.orEmpty() && note == done.draft.note.orEmpty()
        val raw = done.suggestion.evidenceText.takeIf { sameText } ?: kapi.core.auto.CategoryRules.importText(note)
        val next=vm.categoryDecision(ledgerId,merchant,raw,if(isExpense) "EXPENSE" else "INCOME",accountId)
        if (categoryManuallyPicked) return@LaunchedEffect
        val unchanged = sameText && done.draft.direction == (if (isExpense) Direction.EXPENSE else Direction.INCOME)
        val resolved = screenshotCategoryDecision(next, done.suggestion.classification, unchanged)
        categoryDecision = resolved
        categoryId = resolved.categoryId
        completedRequest = categoryRequest
    }
    LaunchedEffect(manualAccounts, accounts) {
        if (accounts.isNotEmpty() && manualAccounts.none { it.id == accountId }) accountId = ""
    }
    LaunchedEffect(Unit) { /* 建议标签在输入时由 repo 提供（见下） */ }
    // 分类选择器（咔皮式下钻宫格）与系统键盘可见性
    var showCategoryPicker by remember { mutableStateOf(false) }
    var showAccountPicker by rememberSaveable { mutableStateOf(false) }
    var showOptional by rememberSaveable { mutableStateOf(false) }
    val density=LocalDensity.current
    val imeBottom=WindowInsets.ime.getBottom(density)
    val imeTarget=WindowInsets.imeAnimationTarget.getBottom(density)
    val imeAnimating=imeBottom!=imeTarget
    val imeVisible=maxOf(imeBottom,imeTarget)>0
    val availableHeight=LocalConfiguration.current.screenHeightDp -
        with(density) {maxOf(imeBottom,imeTarget).toDp().value}
    val compactLargeIme=imeVisible && density.fontScale>=1.75f && availableHeight<535f
    val focusManager=LocalFocusManager.current
    val keyboard=LocalSoftwareKeyboardController.current
    var showNumbers by rememberSaveable { mutableStateOf(true) }
    var keyDeckHeightPx by remember {mutableIntStateOf(0)}
    val navHeight=WindowInsets.navigationBars.getBottom(density)
    val navRestPx=navHeight+with(density){8.dp.roundToPx()}
    // This is the only IME reserve in this screen: reuse the measured numeric deck
    // as the floor, or the current OS inset when it is larger. The invisible spacer
    // hands off the same slot, never stacking an independent imePadding on top.
    val dockReservePx=maxOf(imeBottom,if(imeVisible && showNumbers)keyDeckHeightPx else 0,navRestPx)
    var directionNeedsReview by rememberSaveable { mutableStateOf(false) }

    // ---- 截图识别 ----
    /** 把识别出的草稿回填表单。两条识别路径共用：金额用「元」字符串回填，
     * 精度到分——不能拿 Long 除 100 再拼，那样 23.50 会变成 23.5 看着像小数点错了。 */
    fun applySuggestion(suggestion: kapi.ledger.data.BillScreenshotSuggestion, onDevice: Boolean) {
        val best = suggestion.draft
        showOptional = true
        amount = Money.toYuanDisplay(best.amountMinor)
        directionNeedsReview = best.direction == Direction.UNKNOWN
        if (!directionNeedsReview) isExpense = best.direction == Direction.EXPENSE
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
    val activeAccount = manualAccounts.firstOrNull { it.id == accountId }
    // Accounts may be ready before the independent current-ledger record flow.
    val canSave = (amountMinor ?: 0L) > 0 && activeAccount != null && resolvedLedger != null &&
        !directionNeedsReview && !categoryPending && !saving && recognize !is RecognizeState.Busy

    // Keep the one measured keyboard slot; shared chrome does not consume IME insets.
    KapiPageSurface(modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        KapiScreenTitle("记一笔", onBack={ if (!saving) onDone() }, close=true, backLabel="关闭",
            modifier=Modifier.statusBarsPadding(),trailing={
                KapiIconAction(enabled=!saving && recognize !is RecognizeState.Busy,onClick={
                    recognize = RecognizeState.Idle
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Icon(Icons.Filled.ImageSearch, "从截图识别", tint = tones.accent) }
            })

        // ---- 表单中段：可滚动 ----
        // 数字键盘必须**完整**可见（它是最常按的东西），所以它和保存键钉在
        // 底部，中段字段放进修不过的滚动区——内容总高超过一屏时滚上去看，
        // 键盘永远在。上一版没有这个分区，内容一多键盘就被顶出屏幕外。
        val formScroll=rememberScrollState()
        Column(
            Modifier
                .weight(1f)
                .clipToBounds()
                .drawWithContent {
                    drawContent()
                    val range=formScroll.maxValue
                    if(!imeVisible && range>0 && range<Int.MAX_VALUE) {
                        val inset=8.dp.toPx()
                        val track=(size.height-2*inset).coerceAtLeast(0f)
                        val length=if(track==0f)0f else
                            (track*size.height/(size.height+range))
                                .coerceIn(minOf(20.dp.toPx(),track),minOf(42.dp.toPx(),track))
                        if(length>0f) drawRoundRect(
                            color=tones.secondary.copy(alpha=.34f),
                            topLeft=Offset(size.width-7.dp.toPx(),inset+(track-length)*formScroll.value/range),
                            size=Size(1.5.dp.toPx(),length),cornerRadius=CornerRadius(.75.dp.toPx()),
                        )
                    }
                }
                .verticalScroll(formScroll)
                .padding(start=KapiPageMargin,end=KapiPageMargin,bottom=9.dp),
        ) {

            // The photo action stays available in the header; recognition feedback appears only after picking.
            if (recognize != RecognizeState.Idle) {
                RecognizeBar(state = recognize, cloudOnly = llmStore?.load()?.cloudOnlyScreenshots == true, onPick = {
                    recognize = RecognizeState.Idle
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }, onConfigure = onOpenLlmSettings, onManual = { recognize = RecognizeState.Idle; showNumbers = true })
                Spacer(Modifier.height(12.dp))
            }

            KapiPanel(Modifier.fillMaxWidth(), prominent = true) {
            Column(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=9.dp),
                horizontalAlignment=Alignment.CenterHorizontally) {
                KapiSegments(
                    labels=listOf("支出","收入"),
                    selectedIndex=if(directionNeedsReview)-1 else if(isExpense)0 else 1,
                    onSelect={index->
                        if(isExpense != (index==0)) {
                            categoryId = null
                            categoryManuallyPicked = false
                        }
                        isExpense=index==0
                        directionNeedsReview=false
                    },
                    modifier=Modifier.widthIn(max=234.dp).fillMaxWidth(),
                )
                Text("金额（元）",style=MaterialTheme.typography.bodySmall,color=tones.secondary,
                    modifier=Modifier.padding(top=6.dp))
                KapiTapSurface(onClick={calculator=true},fill=Color.Transparent,
                    modifier=Modifier.fillMaxWidth().heightIn(min=58.dp)
                        .semantics {contentDescription="计算金额"}.testTag("add.calculator")) {
                BoxWithConstraints(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
                    val shownAmount=amount.ifEmpty {"0.00"}
                    val widthFit=(maxWidth.value-12f)/((shownAmount.length.coerceAtLeast(1)*.67f+.56f)*density.fontScale)
                    val size=widthFit.coerceIn(14f,57f).sp
                    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                        Text("¥",style=AmountBig.copy(fontSize=size*.44f,lineHeight=size*.44f,
                            fontWeight=FontWeight.Medium,letterSpacing=0.sp),color=tones.secondary,
                            modifier=Modifier.alignByBaseline().clearAndSetSemantics {})
                        Text(shownAmount,style=AmountBig.copy(fontSize=size,lineHeight=size,
                            fontWeight=FontWeight.Medium,letterSpacing=(-.65).sp),maxLines=1,
                            color=if(amount.isEmpty())tones.secondary else tones.ink,modifier=Modifier.alignByBaseline())
                    }
                }
                }
                FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(KapiControlGap,Alignment.CenterHorizontally)) {
                    FlowShortcut("计算金额") {calculator=true}
                    FlowShortcut(if(currencyJson==null)"外币换算" else "查看外币",
                        Modifier.testTag("add.currency")) {currencyChooser=true}
                    if(!imeVisible) FlowShortcut(if(showNumbers)"收起数字键盘" else "输入金额",quiet=true) {showNumbers=!showNumbers}
                }
                kapi.core.llm.CurrencyConversion.decode(currencyJson)?.let {fx->
                    Text(fx.currency+" "+fx.originalAmount+" · "+when(fx.kind) {
                        "IDENTIFIED"->"币种已确认";"SETTLED"->"人民币实付";else->"参考换算"
                    },style=MaterialTheme.typography.bodySmall,color=tones.secondary)
                }
            }
            }
            if(directionNeedsReview) {
                Spacer(Modifier.height(9.dp))
                Banner(Brand,"没能判断是支出还是收入，请先选方向。")
            }
            Spacer(Modifier.height(12.dp))

            categoryDecision?.takeUnless { categoryPending }?.let {decision->
                Text(if(categoryManuallyPicked) "分类依据：你的本次选择" else "分类依据：${decision.reason}",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    decision.candidates.mapNotNull {option->visibleCategories.firstOrNull{it.id==option.categoryId}}.forEach {candidate->
                        ChoiceChip(selected=categoryId==candidate.id,onClick={categoryId=candidate.id;categoryManuallyPicked=true},label={Text(candidate.name)},modifier=Modifier.semantics {contentDescription="分类候选：${candidate.name}"})
                    }
                }
            }
            KapiPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                FlowFormRow(
                    title=if(resolvedLedger!=null)"记入：$ledgerName" else "正在确认入账账本",
                    detail=activeAccount?.name?.let {"账户 · $it"} ?:
                        if(manualAccounts.isEmpty())"没有可用的人民币账户" else "选择账户",
                    action=if(manualAccounts.isEmpty())null else "全部账户",
                    titleModifier=Modifier.testTag("add.ledger"),
                    onClick=if(manualAccounts.isEmpty())null else { {showAccountPicker=true} },
                )
                if(visibleCategories.isNotEmpty()) {
                    HorizontalDivider(color=tones.line,modifier=Modifier.padding(horizontal=15.dp))
                    val selectedCat=visibleCategories.firstOrNull {it.id==categoryId}
                    val selectedPath=selectedCat?.let {c->
                        val parent=visibleCategories.firstOrNull {it.id==c.parentId}
                        if(parent!=null) parent.name+" / "+c.name else c.name
                    }
                    FlowFormRow("分类",selectedPath ?: "未选择",null, category=selectedCat) {showCategoryPicker=true}
                }
            }
            }
            Spacer(Modifier.height(7.dp))
            KapiTapSurface(onClick={showOptional=!showOptional},fill=Color.Transparent,
                modifier=Modifier.fillMaxWidth().semantics {selected=showOptional}) {
            Row(Modifier.fillMaxWidth().padding(horizontal=15.dp,vertical=7.dp),
                horizontalArrangement=Arrangement.spacedBy(9.dp),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                    Text("补充信息",style=MaterialTheme.typography.titleSmall,color=tones.ink)
                    val entered=listOf(merchant,note,tags).count {it.isNotBlank()}
                    Text(if(entered==0)"商户、备注、标签、时间" else "已填 $entered 项",
                        style=MaterialTheme.typography.bodySmall,color=tones.secondary)
                }
                Icon(if(showOptional)Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription=if(showOptional)"收起补充信息" else "展开补充信息",
                    tint=tones.secondary,modifier=Modifier.size(20.dp))
            }
            }
            if(showOptional) {
                CompactField(merchant, "商户（可留空）", imeSettled=!imeAnimating) { merchant=it }
                Spacer(Modifier.height(8.dp))
                CompactField(note, "备注（可留空）", imeSettled=!imeAnimating) { note=it }
                Spacer(Modifier.height(8.dp))
                CompactField(tags, "标签（可选，逗号分隔）", imeSettled=!imeAnimating) { tags=it }
                Spacer(Modifier.height(10.dp))
                val isToday=occurredAt.toLocalDate()==LocalDate.now()
                KapiPanel(Modifier.fillMaxWidth()) {
                    FlowFormRow("时间",TIME_FMT.format(occurredAt),
                        if(isToday)"改成昨天" else "改回今天") {
                        occurredAt=if(isToday)LocalDateTime.now().minusDays(1) else LocalDateTime.now()
                    }
                }
            }
        }

        // ---- 保存（钉底，永远可见）----
        fun snapshotSave(minor: Long): suspend () -> Unit {
            val expense = isExpense; val account = accountId; val category = categoryId
            val ledgerAtClick=ledgerId
            val memo = note; val counterparty = merchant; val at = localDateTimeToMillis(occurredAt)
            val labels = tags.split("，", ",").map { it.trim() }.filter { it.isNotEmpty() }
            val source = if (categoryManuallyPicked) "MANUAL" else recognizedSource
            val confidence = recognizedConfidence; val evidence = recognizedTimeEvidence
            val originalCurrencyText=currencyCaptureText
            val fx=currencyJson?.takeIf {kapi.core.llm.CurrencyConversion.decode(it)?.baseAmountMinor==minor}
            return {
                check(vm.selectedLedger.value==ledgerAtClick) {"账本已切换，请核对账户后再保存"}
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
        val saveHint=saveError ?: when {
            saving || categoryPending || recognize is RecognizeState.Busy -> null
            directionNeedsReview -> "选择支出或收入后可保存"
            amount.isEmpty() -> "输入金额后可保存"
            amountMinor==null || amountMinor<=0L ->
                "请输入大于 0 的金额，最多保留两位小数"
            resolvedLedger==null -> "正在确认入账账本，确认后可保存"
            activeAccount==null -> "选择本账本的账户后可保存"
            else -> null
        }
        // The form can scroll, but the commitment the button represents must not
        // scroll away. Keep the amount, direction and destination in the fixed area.
        KapiPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(top=3.dp)) {
        if(canSave && amountMinor!=null) {
            val amountStyle=MaterialTheme.typography.titleSmall.copy(fontFeatureSettings="tnum")
            val amountLabel=(if(isExpense)"支出 " else "收入 ")+"¥"+Money.toYuanDisplay(amountMinor)
            // Direction is explicit; the stored amount stays a positive magnitude.
            val opticalAmount=buildAnnotatedString {
                append(if(isExpense)"支出 " else "收入 ")
                withStyle(SpanStyle(fontSize=amountStyle.fontSize*.87f,fontWeight=FontWeight.Medium,color=tones.secondary)) {
                    append("¥")
                }
                append(Money.toYuanDisplay(amountMinor))
            }
            val accountName=activeAccount?.name.orEmpty()
            val footer=Modifier.fillMaxWidth().padding(horizontal=KapiPageMargin,vertical=5.dp).testTag("add.saveContext")
            if(density.fontScale>=1.55f || amountLabel.length>15) {
                Column(footer,verticalArrangement=Arrangement.spacedBy(2.dp)) {
                    Text(opticalAmount,style=amountStyle,fontWeight=FontWeight.SemiBold,
                        color=tones.ink)
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text("入账到：$ledgerName",style=MaterialTheme.typography.bodySmall,color=tones.ink)
                        Text("账户：$accountName",style=MaterialTheme.typography.bodySmall,color=tones.secondary)
                    }
                }
            } else {
                Row(footer,verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    Text(opticalAmount,style=amountStyle,fontWeight=FontWeight.SemiBold,
                        color=tones.ink,modifier=Modifier.weight(1f))
                    Column(Modifier.weight(1f),horizontalAlignment=Alignment.End) {
                        Text("入账到：$ledgerName",style=MaterialTheme.typography.bodySmall,color=tones.ink)
                        Text("账户：$accountName",style=MaterialTheme.typography.bodySmall,color=tones.secondary)
                    }
                }
            }
        }
        saveHint?.let {
            Text(it,color=if(saveError!=null) ExpenseRed else InkSoft,style=MaterialTheme.typography.bodySmall,
                modifier=Modifier.padding(horizontal=KapiPageMargin,vertical=4.dp)
                    .semantics {if(saveError!=null)liveRegion=LiveRegionMode.Polite},
                maxLines=2,overflow=TextOverflow.Ellipsis)
        }
        KapiVisualAction(
            onClick = {
                if (!canSave || saving) return@KapiVisualAction
                if(compactLargeIme) {
                    focusManager.clearFocus()
                    keyboard?.hide()
                    return@KapiVisualAction
                }
                // No ledger action on a tap while the platform is moving the keyboard slot.
                if(imeAnimating) return@KapiVisualAction
                val minor = amountMinor ?: return@KapiVisualAction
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
            enabled = canSave && (!imeAnimating || compactLargeIme),
            tone=KapiActionTone.Primary,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal=KapiPageMargin)
                .heightIn(min = 50.dp),
        ) {
            Text(when {
                saving -> "保存中…"
                compactLargeIme && canSave -> "收起键盘，核对后保存"
                else -> "保存"
            }, style=MaterialTheme.typography.titleMedium)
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
        if (!imeVisible && showNumbers) {
            Keypad(
                modifier=Modifier.onSizeChanged { keyDeckHeightPx=it.height },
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
            Spacer(Modifier.height(with(density){dockReservePx.toDp()}))
        }
        } // measured fixed dock
        } // shared dock surface
    }
    }

    if(showAccountPicker) {
        FormDialog(
            onDismissRequest={showAccountPicker=false},
            title={Text("选择账户")},
            text={
                Column(Modifier.fillMaxWidth().heightIn(max=320.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text("只显示「$ledgerName」可用的人民币账户",style=MaterialTheme.typography.bodySmall,color=InkSoft)
                    manualAccounts.forEach { account ->
                        ChoiceChip(selected=account.id==accountId,onClick={
                            accountId=account.id;showAccountPicker=false
                        },label={Text(account.name)},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp))
                    }
                }
            },
            confirmButton={},
            dismissButton={DialogDismissButton(onClick={showAccountPicker=false}){Text("返回")}},
        )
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
private fun FlowShortcut(title:String,modifier:Modifier=Modifier,quiet:Boolean=false,onClick:()->Unit) {
    KapiVisualAction(onClick=onClick,modifier=modifier.heightIn(min=48.dp),
        tone=if(quiet)KapiActionTone.Quiet else KapiActionTone.Secondary,
        contentPadding=PaddingValues(horizontal=8.dp,vertical=4.dp)) {
        Text(title,style=MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun FlowFormRow(
    title:String,detail:String,action:String?,titleModifier:Modifier=Modifier,
    category:kapi.ledger.data.CategoryEntity?=null,
    onClick:(()->Unit)?=null,
) {
    val tones=kapiVisual()
    val stackAction=action!=null && LocalDensity.current.fontScale>=1.6f
    val content: @Composable () -> Unit = {
    Row(Modifier.fillMaxWidth().heightIn(min=54.dp).padding(horizontal=15.dp,vertical=8.dp),
        horizontalArrangement=Arrangement.spacedBy(7.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
            Text(title,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold,
                color=tones.ink,modifier=titleModifier)
            Text(detail,style=MaterialTheme.typography.bodySmall,color=tones.secondary)
            if(stackAction) Text(requireNotNull(action),style=MaterialTheme.typography.labelMedium,color=tones.accent)
        }
        if(category!=null) CategoryArtwork(category.name, category.icon, size=26.dp)
        if(action!=null && !stackAction) Text(action,style=MaterialTheme.typography.labelMedium,color=tones.accent)
        if(onClick!=null)Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight,contentDescription=null,
            tint=tones.secondary,modifier=Modifier.size(17.dp))
    }
    }
    if(onClick==null) content()
    else KapiTapSurface(onClick=onClick,modifier=Modifier.fillMaxWidth(),fill=Color.Transparent) {content()}
}

@Composable
private fun RecognizeBar(
    state: RecognizeState,
    cloudOnly: Boolean,
    onPick: () -> Unit,
    onConfigure: () -> Unit,
    onManual: () -> Unit,
) {
    val visual=kapiVisual()
    when (state) {
        is RecognizeState.Busy -> Banner(visual.accent, state.message)
        is RecognizeState.Fail -> {
            Banner(ExpenseRed, state.detail.substringBefore("。配置云端大模型") +
                if (state.detail.contains("。配置云端大模型")) "。可以手动填金额，或换图重试。" else "")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KapiVisualAction(onClick=onManual,tone=KapiActionTone.Secondary) { Text("手动填写") }
                KapiVisualAction(onClick=onConfigure,tone=KapiActionTone.Quiet) { Text("云端设置（可选）") }
            }
        }
        is RecognizeState.Done -> {
            val low = state.draft.confidence < 0.5
            Banner(if (low) ExpenseRed else visual.accent, buildString {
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
        KapiPanel(Modifier.fillMaxWidth()) {
            KapiVisualRow(
                title=if(state==RecognizeState.Idle)"从截图识别" else "重新选图",
                subtitle=if(cloudOnly)"直接使用已配置的云端模型；核对后保存"
                    else "先在手机上识别，无需配置云端；核对后保存",
                onClick=onPick,leading={
                    Icon(Icons.Filled.ImageSearch,contentDescription=null,tint=visual.accent,
                        modifier=Modifier.size(20.dp))
                },
            )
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
private fun CompactField(value:String,label:String,imeSettled:Boolean,onChange:(String)->Unit) {
    val bringIntoView=remember {BringIntoViewRequester()}
    var focused by remember {mutableStateOf(false)}
    LaunchedEffect(focused,imeSettled) {
        if(focused && imeSettled) {delay(75);bringIntoView.bringIntoView()}
    }
    FormField(
        value = value,
        onValueChange = onChange,
        label = {Text(label,style=MaterialTheme.typography.bodyMedium)},
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        textStyle = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.fillMaxWidth().bringIntoViewRequester(bringIntoView)
            .onFocusChanged {focused=it.isFocused},
    )
}

@Composable
private fun Keypad(modifier:Modifier=Modifier,onDigit:(String)->Unit,onDelete:()->Unit) {
    val tones=kapiVisual()
    Column(modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal=KapiPageMargin,vertical=8.dp),
        verticalArrangement=Arrangement.spacedBy(5.dp)) {
        for(rowKeys in KEYPAD) {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                for(key in rowKeys) {
                    KapiTapSurface(
                        modifier=Modifier.weight(1f).heightIn(min=48.dp),
                        onClick={if(key=="del")onDelete() else onDigit(key)},
                        fill=if(key=="del")tones.activeFill else tones.raised,
                        strong=true,
                    ) {
                        if(key=="del") Icon(Icons.Outlined.Backspace,contentDescription="删除",
                            tint=tones.accent,modifier=Modifier.size(20.dp))
                        else Text(key,style=AmountBig.copy(fontSize=23.sp),color=tones.ink,
                            modifier=Modifier.padding(vertical=3.dp))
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
