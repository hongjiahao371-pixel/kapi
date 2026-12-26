package kapi.ledger.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.FormatListBulleted
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.ripple
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.background
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kapi.core.llm.Money
import kapi.ledger.data.CategoryEntity
import kapi.ledger.data.TxnEntity
import kapi.ledger.data.netTotals
import kapi.ledger.data.netByCategory
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val DAY_FMT = DateTimeFormatter.ofPattern("M月d日")
private val WEEKDAY = arrayOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

// 首页按连续数字显示，保留两位小数及排版用的负号。
private fun homeYuan(minor: Long) = Money.toYuanDisplay(minor).replace('-', '−')
private fun homeCurrencyAmount(minor: Long) = "¥\u202F" + homeYuan(minor)

/**
 * 账单列表。
 *
 * 分组、排序、汇总全部在内存里现算，没有预聚合表——一个月几百行的量级下
 * 「查一次 + 分组」是几十微秒，而预聚合表要处理"跨月边界的一笔改动要同时
 * 改两张表"这类问题，收益和复杂度完全不成比例。
 */
@Composable
fun LedgerScreen(
    vm: LedgerViewModel,
    container: kapi.ledger.AppContainer,
    listState: LazyListState = rememberLazyListState(),
    onDelete: suspend (String) -> Unit,
    onOpenHistory: (String) -> Unit,
    onOpenBooks: () -> Unit = {},
    onOpenReader: () -> Unit = {},
    contentPadding: PaddingValues,
    searching: Boolean,
    scrollTail: androidx.compose.ui.unit.Dp,
    onSearch: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as kapi.ledger.KapiApp
    val recovery by app.readerRecovery.state.collectAsStateWithLifecycle()
    val reported by vm.state.collectAsStateWithLifecycle()
    val activeLedger by vm.selectedLedger.collectAsStateWithLifecycle()
    // On a book switch, never present the previous book's row snapshot under the new label.
    val home = reported.takeIf { it.ledgerId == activeLedger }
        ?: LedgerUiState(month = reported.month, ledgerId = activeLedger)
    // Browsing adjacent months in search must not move the home or statistics month.
    var searchPeriod by rememberSaveable(activeLedger) { mutableStateOf<String?>(null) }
    val state = if (searching && searchPeriod != null) {
        val period = YearMonth.parse(searchPeriod)
        androidx.compose.runtime.key(activeLedger, period) {
            val result by remember(activeLedger, period) {
                container.repository.observeMonth(period, ledgerId = activeLedger)
            }.collectAsStateWithLifecycle(initialValue = null)
            home.copy(month = period, rows = result.orEmpty(), loaded = result != null)
        }
    } else home
    val books by remember(container) { container.db.ledgerDao().observeAll() }.collectAsStateWithLifecycle(initialValue=emptyList())
    val allTransactions by vm.allRows.collectAsStateWithLifecycle()
    // 标签：txnId → [tag]。设备本地（txn_tag 表），用于行展示 + 按标签筛选。
    val familyAuthors by vm.familyAuthors.collectAsStateWithLifecycle()
    val tagRows by vm.txnTags.collectAsStateWithLifecycle()
    val tagsByTxn = remember(tagRows) { tagRows.groupBy({ it.txnId }, { it.tag }) }
    val allTags = remember(state.rows, tagsByTxn) {
        state.rows.flatMap { tagsByTxn[it.id].orEmpty() }.distinct().sorted()
    }
    var tagFilter by rememberSaveable(state.ledgerId, state.month) { mutableStateOf<String?>(null) }
    var query by rememberSaveable(state.ledgerId) { mutableStateOf("") }
    var kindName by rememberSaveable(state.ledgerId, state.month) { mutableStateOf(LedgerSearch.Kind.ALL.name) }
    var showFilters by rememberSaveable(state.ledgerId, state.month) { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    val kind = LedgerSearch.Kind.valueOf(kindName)
    val focus = LocalFocusManager.current
    val visual = kapiVisual()
    var showAllEntries by rememberSaveable(state.ledgerId) { mutableStateOf(false) }
    val largeLedgerText = LocalDensity.current.fontScale >= 1.55f
    val narrowList = query.isNotBlank() || kind != LedgerSearch.Kind.ALL || tagFilter != null
    val bookName = books.firstOrNull { it.id == state.ledgerId && !it.deleted }?.name ?: "我的账本"
    fun clearFilters() {
        query = ""; kindName = LedgerSearch.Kind.ALL.name; tagFilter = null
    }

    // 预算和金额使用同一个选中月份，历史月不能套用当前月预算。
    val budgetSnapshot by vm.monthBudgets.collectAsStateWithLifecycle()
    val monthBudget = budgetSnapshot?.takeIf { it.month == state.month && it.ledgerId == state.ledgerId }
        ?.rows?.firstOrNull { it.categoryId == null }?.amountMinor
    val categories by vm.categories.collectAsStateWithLifecycle()
    val accountNames by vm.historicalNames.collectAsStateWithLifecycle()
    val categoryNames = remember(categories) { categories.associate { it.id to it.name } }
    val categoryIcons = remember(categories) { categories.associate { it.id to it.icon } }

    val scope = rememberCoroutineScope()
    // 点开的是**编辑**面板，删除是面板里的一个按钮。
    // 原来点一下直接弹"确定删除吗"——那是个**不可逆**操作放在最顺手的位置上，
    // 而用户点一行时想做的事九成是"改一下分类"。自动分类判错时尤其如此：
    // 没有这里就没有改的入口，也就没有自学习的数据。
    var editing by remember { mutableStateOf<TxnEntity?>(null) }
    var askDelete by remember { mutableStateOf<TxnEntity?>(null) }
    // 长按进入多选模式：选中的 txnId 集合，支持批量删除。
    var selectionMode by remember(state.month, state.ledgerId, tagFilter, kindName, query) { mutableStateOf(false) }
    val selected = remember(state.month, state.ledgerId, tagFilter, kindName, query) { mutableStateListOf<String>() }
    var askBatchDelete by remember(state.month, state.ledgerId, tagFilter, kindName, query) { mutableStateOf<List<String>?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }

    fun exitSelection() {
        selectionMode = false
        selected.clear()
    }

    fun toggleSelect(id: String) {
        if (selected.contains(id)) selected.remove(id) else selected.add(id)
        if (selected.isEmpty()) selectionMode = false
    }
    // Tag totals retain the existing ledger behavior. Text/type are find tools,
    // not accounting periods; do not silently turn a search subset into monthly totals.
    val tagRowsInMonth = remember(state.rows, tagFilter, tagsByTxn) {
        state.rows.filter { tagFilter == null || tagsByTxn[it.id]?.contains(tagFilter) == true }
    }
    val visibleRows = remember(tagRowsInMonth, kind, query, categoryNames, accountNames) {
        tagRowsInMonth.filter { row ->
            val category = categoryNames[row.categoryId]
            kind.matches(row, category) && LedgerSearch.matchesText(row, query, category, accountNames[row.accountId])
        }
    }
    val visibleIds = remember(visibleRows) { visibleRows.map { it.id }.toSet() }
    LaunchedEffect(visibleIds) {
        selected.retainAll(visibleIds)
    }
    LaunchedEffect(query, tagFilter, kind, state.month) {
        if (searching) listState.scrollToItem(0)
    }
    BackHandler(enabled = selectionMode && askBatchDelete == null && !deleting) { exitSelection() }

    val grouped = remember(visibleRows,allTransactions) { groupByDay(visibleRows, originals=allTransactions) }

    // Month/day/statistics all classify a linked refund as a negative expense,
    // not a new income. Text/type still find rows without changing the total.
    val monthSummary = if (tagFilter == null) state.summary else remember(
        tagRowsInMonth, allTransactions, state.ledgerId
    ) {
        val totals = tagRowsInMonth.netTotals(allTransactions.filter { it.ledgerId == state.ledgerId })
        kapi.ledger.data.MonthSummary(totals.expense, totals.income)
    }

    Scaffold(
        modifier = modifier,
        containerColor = visual.canvas,
        // 底部导航条由外层 KapiRoot 画，所以这里的 inset 必须归零，
        // 否则 Scaffold 会自己再垫一份，列表底部凭空多出一大块空白。
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { inner ->
        // Reserve actual viewport space before drawing the list. The floating
        // tab bar must never sit over a tappable transaction or a result message.
        Column(
            modifier = Modifier.fillMaxSize().then(if (searching) Modifier.navigationBarsPadding().imePadding() else Modifier).padding(
                top = contentPadding.calculateTopPadding() + inner.calculateTopPadding() + 2.dp,
                bottom = contentPadding.calculateBottomPadding(),
            ),
        ) {
            var focusedOnce by rememberSaveable { mutableStateOf(false) }
            if (searching && !selectionMode) {
                LedgerSearchField(query, { query = it }, searchFocus,
                    active = kind != LedgerSearch.Kind.ALL || tagFilter != null,
                    onBack = { focus.clearFocus(); onBack() },
                    onFilter = { focus.clearFocus(); showFilters = true },
                    onSearch = { focus.clearFocus() })
                LaunchedEffect(Unit) {
                    if (!focusedOnce) {
                        searchFocus.requestFocus()
                        focusedOnce = true
                    }
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().testTag("ledger-viewport"),
                // Root owns the dock and IME insets. This is only breathing room after the last row.
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = scrollTail + if (largeLedgerText) 22.dp else 19.dp),
            ) {
                if (selectionMode) {
                    stickyHeader(key = "ledger-heading") {
                        Box(Modifier.fillMaxWidth().background(visual.canvas)
                            .padding(top = 5.dp, bottom = 8.dp).heightIn(min = 52.dp),
                            contentAlignment = Alignment.CenterStart) {
                            LedgerSelectionBar(
                                selectedCount = selected.size,
                                allSelected = visibleIds.isNotEmpty() && selected.containsAll(visibleIds),
                                hasVisible = visibleIds.isNotEmpty(),
                                canDelete = !deleting && selected.isNotEmpty(),
                                deleting = deleting,
                                scoped = narrowList,
                                onToggleAll = {
                                    val wasAll = visibleIds.isNotEmpty() && selected.containsAll(visibleIds)
                                    selected.clear()
                                    if (!wasAll) selected.addAll(visibleIds)
                                },
                                onDelete = { askBatchDelete = selected.toList() },
                                onCancel = { exitSelection() },
                            )
                        }
                    }
                } else if (!searching) {
                    item(key = "ledger-heading") {
                        LedgerHeader(bookName, onOpenBooks, onSearch, { showFilters = true }, narrowList,
                            compact = showAllEntries, onToggle = { showAllEntries = !showAllEntries })
                    }
                }
                if (!searching && recovery == kapi.ledger.auto.ReaderRecovery.State.NEEDS_ATTENTION) {
                    item(key = "reader-offline") {
                        Text("自动记账暂未连接，点此检查", color = Brand,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.clickable(onClick = onOpenReader)
                                .padding(horizontal = 20.dp, vertical = 12.dp))
                    }
                }
                item(key = "ledger-period") {
                    fun shift(delta: Int) {
                        focus.clearFocus()
                        if (searching) searchPeriod = state.month.plusMonths(delta.toLong()).toString()
                        else vm.shiftMonth(delta.toLong())
                    }
                    val current = {
                        focus.clearFocus()
                        if (searching) searchPeriod = YearMonth.now().toString() else vm.goToCurrentMonth()
                    }
                    val reduced = LocalKapiReducedMotion.current
                    Box(Modifier.fillMaxWidth().then(if (reduced || searching || !state.loaded) Modifier
                        else Modifier.animateContentSize(tween(230)))) {
                        if (!searching && !showAllEntries && state.loaded && kind == LedgerSearch.Kind.ALL) {
                            SummaryCard(state.copy(summary = monthSummary), monthBudget, tag = tagFilter,
                                onPrev = { shift(-1) }, onNext = { shift(1) }, onToday = current)
                        } else {
                            KapiPanel(Modifier.fillMaxWidth()) {
                                Box(Modifier.padding(horizontal = 14.dp, vertical = 5.dp)) {
                                    MonthBar(state, { shift(-1) }, { shift(1) }, current)
                                }
                            }
                        }
                    }
                }
                if (searching && !selectionMode) {
                    item(key = "ledger-search-history") {
                        KapiVisualAction(onClick = {
                            focus.clearFocus()
                            onOpenHistory(query.trim())
                        }, tone = KapiActionTone.Quiet, iconAndText = true,
                            modifier = Modifier.testTag("ledger-history-button"),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)) {
                            Icon(Icons.Filled.History, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("搜索历史流水")
                        }
                    }
                }
                if (narrowList && state.loaded && (kind != LedgerSearch.Kind.ALL || tagFilter != null)) {
                    item(key = "ledger-active-filters") {
                        val summaryLabel = listOfNotNull(
                            kind.takeUnless { it == LedgerSearch.Kind.ALL }?.title,
                            tagFilter?.let { "#$it" },
                        ).joinToString(" · ")
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(summaryLabel, style = MaterialTheme.typography.labelMedium, color = InkSoft,
                                modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            KapiVisualAction(onClick = { kindName = LedgerSearch.Kind.ALL.name; tagFilter = null },
                                tone = KapiActionTone.Utility, modifier = Modifier.testTag("ledger-clear-filters")) {
                                Text("清除筛选")
                            }
                        }
                    }
                }

                val showResults = searching || narrowList
                val startSelection = { focus.clearFocus(); selectionMode = true }
                if (showResults && state.loaded && visibleRows.isNotEmpty()) {
                    item(key = "ledger-list-heading") {
                        LedgerEntriesHeading(visibleRows.size, narrowList, startSelection, !selectionMode)
                    }
                }

                if (!state.loaded) {
                    item(key = "ledger-loading") { EmptyState("正在载入账本…", hint = null) }
                } else if (visibleRows.isEmpty()) {
                    item(key = "ledger-empty") {
                        val finding = query.isNotBlank() || kind != LedgerSearch.Kind.ALL || tagFilter != null
                        EmptyState(
                            text = if (finding) "没有匹配的账单" else if (isCurrentMonth(state)) "本月没有流水" else "该月没有流水",
                            hint = if (finding) "清除条件，或搜索其他月份的账单。"
                                else if (searching) "换个月份，或搜索历史流水。"
                                else "点底栏「记一笔」，记录第一笔支出或收入。",
                            action = if (finding) "重置搜索和筛选" else null,
                            onAction = if (finding) ::clearFilters else null,
                        )
                    }
                } else {
                    for ((index, group) in grouped.withIndex()) {
                        item(key = "h-${group.day}") {
                            DayHeader(group, first = index == 0,
                                onSelect = if (index == 0 && !showResults && !selectionMode) startSelection else null)
                        }
                        itemsIndexed(group.rows, key = { _, value -> value.id }) { rowIndex, row ->
                            val isSelected = row.id in selected
                            TxnRow(
                                row = row,
                                firstInDay = rowIndex == 0, lastInDay = rowIndex == group.rows.lastIndex,
                                category = row.categoryId?.let { categoryNames[it] },
                                categoryIcon = row.categoryId?.let { categoryIcons[it] },
                                account = row.accountPath(accountNames),
                                tags = tagsByTxn[row.id].orEmpty(),
                                recorder = familyAuthors[row.id],
                                compactInfo = !searching && !showAllEntries && !narrowList,
                                selectionMode = selectionMode,
                                selected = isSelected,
                                onClick = {
                                    if (!deleting) {
                                        if (selectionMode) toggleSelect(row.id) else { focus.clearFocus(); editing = row }
                                    }
                                },
                                onLongClick = {
                                    if (!deleting) {
                                        focus.clearFocus()
                                        selectionMode = true
                                        toggleSelect(row.id)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showFilters) {
        LedgerFilters(
            kind = kind, currentTag = tagFilter, tags = allTags, onDismiss = { showFilters = false },
            onApply = { selectedKind, selectedTag ->
                kindName = selectedKind.name; tagFilter = selectedTag; showFilters = false
            },
        )
    }

    askBatchDelete?.let { ids ->
        FormDialog(
            onDismissRequest = { askBatchDelete = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
            title = { Text("删除选中的 ${ids.size} 笔？") },
            text = {
                val book = books.firstOrNull { it.id == state.ledgerId }?.name ?: "我的账本"
                Text("$book · ${state.month.year}年${state.month.monthValue}月" +
                    (if (narrowList) " · 当前筛选结果" else "") +
                    "\n删除后这些账单会从账本和统计中移除，并同步到 NAS。不会删除其他月份或账本的记录。")
            },
            confirmButton = {
                DialogConfirmButton(destructive = true, onClick = {
                    askBatchDelete = null
                    deleting = true
                    scope.launch {
                        try {
                            vm.requireEditable(ids)
                            for (id in ids) {
                                onDelete(id)
                                selected.remove(id)
                            }
                            exitSelection()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (error: Exception) {
                            deleteError = error.message ?: "部分账单未能删除，请稍后重试。已删除的账单不会重复处理。"
                        } finally {
                            deleting = false
                        }
                    }
                }) { Text("删除", color = ExpenseRed) }
            },
            dismissButton = {
                DialogDismissButton(onClick = { askBatchDelete = null }) { Text("取消") }
            },
        )
    }

    deleteError?.let { message ->
        FormDialog(
            onDismissRequest = { deleteError = null },
            title = { Text("删除未完成") },
            text = { Text(message) },
            confirmButton = { DialogConfirmButton(onClick = { deleteError = null }) { Text("知道了") } },
        )
    }

    // ---- 编辑面板：改分类 / 新建分类 / 删除 ----
    editing?.let { target ->
        TransactionEditDialog(target,vm,onDismiss={editing=null},onAskDelete={askDelete=target;editing=null})
    }

    askDelete?.let { target ->
        FormDialog(
            onDismissRequest = { askDelete = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
            title = { Text("删除这笔？") },
            text = {
                Text(
                    "${ledgerTransactionTitle(target, categoryNames[target.categoryId])}  " +
                        "¥${Money.toYuanDisplay(target.amountMinor)}"
                )
            },
            confirmButton = {
                DialogConfirmButton(destructive = true, onClick = {
                    askDelete = null
                    // onDelete 是 suspend：Room 写盘不能挂主线程。
                    scope.launch { try {onDelete(target.id)} catch(e:CancellationException){throw e} catch(e:Exception){deleteError=e.message ?: "删除未完成"} }
                }) { Text("删除", color = ExpenseRed) }
            },
            dismissButton = {
                DialogDismissButton(onClick = { askDelete = null }) { Text("取消") }
            },
        )
    }
}

// ---------------------------------------------------------------------------

@Composable
private fun LedgerHeader(bookName: String, onBook: () -> Unit, onSearch: () -> Unit,
    onFilter: () -> Unit, filtered: Boolean, compact: Boolean, onToggle: () -> Unit) {
    KapiScreenTitle(title = bookName, onTitleClick = onBook, titleClickLabel = "切换账本",
        horizontalPadding = 0.dp) {
        KapiTapSurface(onClick = onToggle, modifier = Modifier.size(48.dp).testTag("ledger-section-switch")
            .semantics { stateDescription = if (compact) "流水" else "概览" },
            shape = CircleShape, fill = Color.Transparent) {
            Icon(if (compact) Icons.Outlined.ViewAgenda else Icons.Outlined.FormatListBulleted,
                contentDescription = if (compact) "显示概览" else "只看流水", tint = Ink,
                modifier = Modifier.size(22.dp))
        }
        KapiTapSurface(onClick = onSearch, modifier = Modifier.size(48.dp).testTag("ledger-open-search"),
            shape = CircleShape, fill = Color.Transparent) {
            Icon(Icons.Filled.Search, contentDescription = "展开搜索", tint = Ink)
        }
        LedgerFilterButton(filtered, onFilter)
    }
}

@Composable
private fun LedgerFilterButton(active: Boolean, onFilter: () -> Unit) {
    val v = kapiVisual()
    KapiTapSurface(onClick = onFilter, modifier = Modifier.size(48.dp).testTag("ledger-filters")
        .semantics { selected = active }, shape = CircleShape, fill = if (active) v.activeFill else Color.Transparent) {
        Icon(Icons.Filled.Tune, contentDescription = "筛选流水", tint = if (active) v.accent else Ink)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LedgerSelectionBar(
    selectedCount: Int, allSelected: Boolean, hasVisible: Boolean, canDelete: Boolean,
    deleting: Boolean, scoped: Boolean, onToggleAll: () -> Unit, onDelete: () -> Unit, onCancel: () -> Unit,
) {
    if (LocalDensity.current.fontScale >= 1.25f) {
        // Give the count flexible space. Icons keep a full 48dp hit area and spoken labels.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            KapiIconAction(onCancel, enabled = !deleting, modifier = Modifier.testTag("ledger-cancel-selection")) {
                Icon(Icons.Filled.Close, contentDescription = "取消", tint = Ink)
            }
            Text("已选 $selectedCount 笔", style = MaterialTheme.typography.labelLarge,
                color = Ink, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            KapiVisualAction(enabled = !deleting && hasVisible, onClick = onToggleAll,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp), tone = KapiActionTone.Utility) {
                Text(if (allSelected) "全不选" else if (scoped) "全选结果" else "全选本月",
                    style = MaterialTheme.typography.labelLarge)
            }
            KapiIconAction(onDelete, enabled = canDelete) {
                Icon(Icons.Outlined.Delete, contentDescription = if (deleting) "删除中" else "删除",
                    tint = if (canDelete) ExpenseRed else kapiVisual().secondary)
            }
        }
        return
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("已选 ${selectedCount} 笔", style = MaterialTheme.typography.titleSmall, color = Ink,
            modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
        KapiVisualAction(enabled = !deleting && hasVisible, onClick = onToggleAll, tone = KapiActionTone.Utility) {
            Text(if (allSelected) "全不选" else if (scoped) "全选结果" else "全选本月")
        }
        KapiVisualAction(enabled = canDelete, onClick = onDelete, tone = KapiActionTone.Quiet) {
            Text(if (deleting) "删除中" else "删除", color = if (canDelete) ExpenseRed else kapiVisual().secondary)
        }
        KapiVisualAction(enabled = !deleting, onClick = onCancel, tone = KapiActionTone.Utility,
            modifier = Modifier.testTag("ledger-cancel-selection")) { Text("取消") }
    }
}

@Composable
private fun MonthBar(
    state: LedgerUiState, onPrev: () -> Unit, onNext: () -> Unit, onToday: () -> Unit,
    inOverview: Boolean = false,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${state.month.year}年${state.month.monthValue}月",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = Ink, modifier = Modifier.testTag("ledger-period"))
            if (isCurrentMonth(state) && inOverview) {
                // Keep account context here. NAS status and retries belong to Settings.
                val familyLabel = when {
                    state.pendingFamilyJoin -> "家庭账本加入待完成"
                    kapi.core.sync.SyncNamespace.isFamilyId(state.ledgerId) -> "家庭账本"
                    else -> null
                }
                if (familyLabel != null) {
                    Text(familyLabel, style = MaterialTheme.typography.bodySmall, color = InkSoft)
                }
            } else if (!isCurrentMonth(state)) {
                KapiVisualAction(onClick = onToday, tone = KapiActionTone.Quiet,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 7.dp)) {
                    Text("回到本月", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Row {
            LedgerMonthStep(previous = true, onClick = onPrev)
            LedgerMonthStep(previous = false, onClick = onNext)
        }
    }
}

@Composable
private fun LedgerMonthStep(previous: Boolean, onClick: () -> Unit) {
    KapiTapSurface(onClick, Modifier.size(48.dp), shape = CircleShape, fill = Color.Transparent) {
        Icon(if (previous) Icons.Filled.ChevronLeft else Icons.Filled.ChevronRight,
            if (previous) "上一月" else "下一月", tint = kapiVisual().ink)
    }
}

@Composable
private fun LedgerSearchField(
    query: String, onQuery: (String) -> Unit, requester: FocusRequester, active: Boolean,
    onBack: () -> Unit, onFilter: () -> Unit, onSearch: () -> Unit,
) {
    val v = kapiVisual()
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        KapiIconAction(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "退出搜索", tint = v.ink)
        }
        FormField(
            value = query, onValueChange = onQuery,
            modifier = Modifier.weight(1f).focusRequester(requester).testTag("ledger-search-field"),
            singleLine = true, textStyle = MaterialTheme.typography.bodyMedium,
            shape = KapiPrimaryActionShape,
            colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = v.surface, unfocusedContainerColor = v.surface,
                focusedBorderColor = v.accent, unfocusedBorderColor = v.line, cursorColor = v.accent,
                focusedTextColor = v.ink, unfocusedTextColor = v.ink),
            placeholder = { Text("搜索账单", style = MaterialTheme.typography.bodyMedium, color = InkSoft,
                maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(Icons.Filled.Search, null, tint = InkSoft, modifier = Modifier.size(19.dp)) },
            trailingIcon = if (query.isNotEmpty()) ({
                IconButton(onClick = { onQuery(""); requester.requestFocus() }) {
                    Icon(Icons.Filled.Close, "清除搜索", tint = InkSoft)
                }
            }) else null,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        )
        LedgerFilterButton(active, onFilter)
    }
}

@Composable
private fun LedgerEntriesHeading(count: Int, narrowed: Boolean, onSelect: () -> Unit, canSelect: Boolean) {
    val v = kapiVisual()
    Row(Modifier.fillMaxWidth().padding(top = 3.dp, start = 2.dp).heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (narrowed) "匹配流水 · $count 笔" else "共 $count 笔",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), color = v.ink,
            modifier = Modifier.weight(1f).padding(vertical = 6.dp).semantics { heading() }.testTag("ledger-entry-count"))
        if (canSelect) SelectEntriesAction(onSelect)
    }
}

@Composable
private fun SelectEntriesAction(onSelect: () -> Unit) {
    KapiVisualAction(onClick = onSelect, tone = KapiActionTone.Quiet,
        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 4.dp),
        modifier = Modifier.testTag("ledger-select-visible")) {
        Text("多选", color = kapiVisual().accent, style = MaterialTheme.typography.labelLarge)
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun LedgerFilters(kind: LedgerSearch.Kind, currentTag: String?, tags: List<String>,
    onDismiss: () -> Unit, onApply: (LedgerSearch.Kind, String?) -> Unit) {
    var proposedKind by rememberSaveable { mutableStateOf(kind.name) }
    var proposedTag by rememberSaveable { mutableStateOf(currentTag) }
    val v = kapiVisual()
    ModalBottomSheet(onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = KapiMajorShape, containerColor = v.surface, contentColor = v.ink) {
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 22.dp)) {
            item {
                KapiSectionHeading("筛选本月账单", subtitle = "账单类型")
                Spacer(Modifier.height(10.dp))
                val kinds = LedgerSearch.Kind.entries
                KapiSegments(labels = kinds.map { it.title }, selectedIndex = kinds.indexOfFirst { it.name == proposedKind },
                    onSelect = { proposedKind = kinds[it].name })
            }
            if (tags.isNotEmpty()) item {
                Spacer(Modifier.height(8.dp))
                Text("本月标签", style = MaterialTheme.typography.titleSmall, color = InkSoft)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceChip(selected = proposedTag == null, onClick = { proposedTag = null }, label = { Text("不限标签") })
                    tags.forEach {
                        ChoiceChip(selected = proposedTag == it, onClick = { proposedTag = it }, label = { Text("#$it", maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KapiVisualAction(onClick = { proposedKind = LedgerSearch.Kind.ALL.name; proposedTag = null },
                        modifier = Modifier.weight(1f)) { Text("重置") }
                    KapiVisualAction(onClick = { onApply(LedgerSearch.Kind.valueOf(proposedKind), proposedTag) },
                        tone = KapiActionTone.Primary, modifier = Modifier.weight(1f).testTag("ledger-apply-filters")) {
                        Text("应用筛选")
                    }
                }
            }
        }
    }
}

@Composable
private fun ledgerSurfaceColor() = kapiVisual().surface

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SummaryCard(
    state: LedgerUiState,
    monthBudget: Long?,
    modifier: Modifier = Modifier,
    tag: String? = null,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onToday: () -> Unit,
) {
    val periodLabel = if (isCurrentMonth(state)) "本月" else "${state.month.monthValue}月"
    val v = kapiVisual()
    val amount = homeYuan(state.summary.balanceMinor)
    val headline = LocalDensity.current.fontScale
    val amountSize = when {
        amount.length > 20 -> 23
        amount.length > 14 -> 29
        headline >= 1.55f -> 31
        else -> 37
    }
    // Keep the currency mark and number in a single baseline/accessible Text node.
    val opticalAmount = buildAnnotatedString {
        withStyle(SpanStyle(fontSize = (amountSize * .72f).sp, fontWeight = FontWeight.Medium)) {
            append("¥")
            append('\u202f')
        }
        append(amount.substringBefore('.'))
        withStyle(SpanStyle(fontSize = (amountSize * .81f).sp)) {
            append("." + amount.substringAfter('.'))
        }
    }
    Column(modifier.fillMaxWidth().testTag("ledger-month-report")
        .kapiPanelSurface(prominent = true)
        .drawWithCache {
            val diffuse = Brush.radialGradient(
                listOf(v.activeFill.copy(alpha = .62f), Color.Transparent),
                center = Offset(size.width * .91f, -size.height * .04f), radius = size.width * .58f)
            onDrawBehind { drawRect(diffuse) }
        }
        .padding(start = 15.dp, end = 15.dp, top = 7.dp, bottom = 17.dp)) {
        MonthBar(state, onPrev, onNext, onToday, inOverview = true)
        val label = if (tag == null) "${periodLabel}结余" else "#$tag · ${periodLabel}结余"
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (amount.length * headline > 12f) {
                // Long totals get a full line. Never abbreviate cents or hide the sign.
                BasicText(homeCurrencyAmount(state.summary.balanceMinor),
                    modifier = Modifier.fillMaxWidth(),
                    style = MoneyLarge.copy(color = Ink, fontWeight = FontWeight.SemiBold),
                    maxLines = 1, autoSize = TextAutoSize.StepBased(9.sp, amountSize.sp, 1.sp))
            } else Text(opticalAmount, style = MoneyLarge.copy(
                fontSize = amountSize.sp, lineHeight = (amountSize + 5).sp,
                letterSpacing = (-.65).sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum",
            ), color = Ink, modifier = Modifier.alignByBaseline())
            Text(label, style = MaterialTheme.typography.labelLarge, color = InkSoft,
                modifier = Modifier.alignByBaseline())
        }
        Spacer(Modifier.height(12.dp))
        val longest = maxOf(homeCurrencyAmount(state.summary.expenseMinor).length,
            homeCurrencyAmount(state.summary.incomeMinor).length)
        val metricWidth = (longest * 9 * headline).coerceAtLeast(116f).dp
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val cell = Modifier.weight(1f).widthIn(min = metricWidth)
            SummaryColumn("月净支出", state.summary.expenseMinor, ExpenseRed, cell)
            SummaryColumn("月收入", state.summary.incomeMinor, IncomeGreen, cell)
        }

        // ---- 本月预算行（设了预算才出现）：细进度条 + 剩余额 ----
        // 预算页负责设置；这里只负责"看一眼还剩多少"。超支整行转红。
        if (monthBudget != null && monthBudget > 0) {
            val spent = state.summary.expenseMinor
            val over = spent > monthBudget
            val remain = monthBudget - spent
            Spacer(Modifier.height(14.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .padding(vertical = 4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (over) "${periodLabel}已超支" else "${periodLabel}预算剩余",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (over) ExpenseRed else InkSoft,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        homeCurrencyAmount(if (over) -remain else remain),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (over) ExpenseRed else Ink,
                    )
                }
                Spacer(Modifier.height(5.dp))
                val frac = if (monthBudget > 0) (spent.toFloat() / monthBudget).coerceIn(0f, 1f) else 0f
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(InkFaint.copy(alpha = 0.18f)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(frac)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (over) ExpenseRed else Brand),
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryColumn(label: String, minor: Long, accent: Color, modifier: Modifier) {
    val amount = homeCurrencyAmount(minor)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.size(6.dp).background(accent, CircleShape))
            Text(label, style = MaterialTheme.typography.labelMedium, color = InkSoft)
        }
        BasicText(amount, style = MoneyMedium.copy(fontFeatureSettings = "tnum", color = Ink),
            maxLines = 1, autoSize = TextAutoSize.StepBased(9.sp, 16.sp, 1.sp))
    }
}

@Composable
private fun DayHeader(group: DayGroup, first: Boolean, onSelect: (() -> Unit)?) {
    val today = LocalDate.now()
    val amount = homeCurrencyAmount(group.expenseMinor)
    val fontScale = LocalDensity.current.fontScale
    val largeLabels = fontScale >= 1.55f || amount.length * fontScale >= 14f
    val dateLabel = when (group.day) {
        today -> "今天"
        today.minusDays(1) -> "昨天"
        else -> DAY_FMT.format(group.day)
    }
    val header = Modifier.fillMaxWidth().testTag("ledger-day-${group.day}")
        .padding(start = 5.dp, end = if (onSelect == null) 5.dp else 0.dp,
            top = if (first) 3.dp else 13.dp, bottom = if (onSelect == null) 7.dp else 0.dp)
        .then(if (first) Modifier.heightIn(min = 48.dp) else Modifier)
    val dateStyle = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium)
    val netStyle = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
    val caption = when {
        group.expenseMinor == 0L -> null
        group.expenseMinor < 0L -> "净退款 " + amount.replace("−", "")
        else -> "净支出 $amount"
    }
    Row(header, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (largeLabels) {
            Column(Modifier.weight(1f).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(dateLabel, style = dateStyle, color = MaterialTheme.colorScheme.onBackground)
                caption?.let {
                    BasicText(it, style = netStyle.copy(color = InkSoft), maxLines = 1,
                        autoSize = TextAutoSize.StepBased(9.sp, 12.sp, 1.sp))
                }
            }
        } else {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(dateLabel, style = dateStyle, color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(6.dp))
                Text(WEEKDAY[group.day.dayOfWeek.value - 1], style = MaterialTheme.typography.bodySmall, color = InkSoft)
            }
            caption?.let { Text(it, style = netStyle, color = InkSoft) }
        }
        if (onSelect != null) SelectEntriesAction(onSelect)
    }
}

/** 行内时刻。日期已经由日分组头表达，行内只补 HH:mm——自动记账存的
 * 是账单页解析出的「支付时间」，不是识别那一刻，用户对账时两边的
 * 时间能对上。 */
private val ROW_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")

/** 编辑弹窗标题里的完整时刻。弹窗脱离了列表的日分组上下文，
 * 光 HH:mm 对不上账（用户拿它跟微信账单页核对的），日期必须带上。 */
private val TXN_FULL_TIME_FMT = DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm")

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun TxnRow(
    compactInfo: Boolean,
    row: TxnEntity,
    firstInDay: Boolean,
    lastInDay: Boolean,
    category: String?,
    account: String?,
    categoryIcon: String? = null,
    tags: List<String> = emptyList(),
    recorder: String? = null,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
) {
    val isExpense = row.direction == "EXPENSE"
    val title = ledgerTransactionTitle(row, category)
    val isTransfer = row.toAccountId != null
    val status = if (isTransfer) "划转" else if (row.refundOfId != null) "退款" else null
    val sign = if (isTransfer) "" else if (isExpense) "−" else "+"
    val displayAmount = sign + homeYuan(row.amountMinor)
    val fontScale = LocalDensity.current.fontScale
    val enlarged = fontScale >= 1.45f
    val stacked = displayAmount.length * fontScale > 12f
    val color = if (isTransfer) Ink else if (isExpense) ExpenseRed else IncomeGreen

    val top = if (firstInDay) 24.dp else 0.dp
    val bottom = if (lastInDay) 24.dp else 0.dp
    val rowShape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
    val v = kapiVisual()
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ledger-row-${row.id}")
            .semantics { if (selectionMode) this.selected = selected }
            .clip(rowShape)
            .background(if (selected) v.activeFill else v.surface)
            .kapiControlFeedback(interaction, rowShape)
            .drawWithCache {
                onDrawBehind {
                    if (!lastInDay) drawLine(
                        color = v.line.copy(alpha = .52f),
                        start = Offset(58.dp.toPx(), size.height - .6.dp.toPx()),
                        end = Offset(size.width - 12.dp.toPx(), size.height - .6.dp.toPx()),
                        strokeWidth = .7.dp.toPx())
                }
            }
            .combinedClickable(interactionSource = interaction, indication = ripple(),
                onLongClickLabel = if (selectionMode) "切换此账单的选择" else "多选这笔账单",
                onLongClick = onLongClick, onClick = onClick)
            .heightIn(min = if (compactInfo) 64.dp else 54.dp)
            .padding(vertical = if (compactInfo) 11.dp else 9.dp, horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val generic = category.isNullOrBlank() && categoryIcon.isNullOrBlank()
        val tint = if (isTransfer) v.accent else color
        Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
            if (selectionMode) {
                Box(Modifier.size(23.dp).background(if (selected) v.accent else Color.Transparent, CircleShape)
                    .border(1.5.dp, if (selected) v.accent else v.secondary.copy(alpha = .6f), CircleShape),
                    contentAlignment = Alignment.Center) {
                    if (selected) Icon(Icons.Filled.Check, null, tint = v.onAccent, modifier = Modifier.size(16.dp))
                }
            } else if (generic) {
                Icon(when {
                    isTransfer -> androidx.compose.material.icons.Icons.Filled.SwapHoriz
                    isExpense -> Icons.Filled.ArrowUpward
                    else -> Icons.Filled.ArrowDownward
                }, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
            } else {
                CategoryArtwork(category, categoryIcon, size = 32.dp)
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = if (enlarged) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Keep the account visible and don't repeat a note already used as the title.
            val subtitle = buildList {
                status?.let { add(it) }
                if (kapi.core.sync.SyncNamespace.isFamilyId(row.ledgerId))
                    recorder?.takeIf { it.isNotBlank() }?.let { add(it) }
                category?.let { add(it.trim()) }
                if (!enlarged || !compactInfo) account?.let { add(it.trim()) }
                if (!compactInfo) row.note?.trim()?.let { note ->
                    // The row already labels a linked refund, so don't repeat the generated note prefix.
                    add(if (row.refundOfId != null) note.removePrefix("退款 · ").trim() else note)
                }
                if (!compactInfo) tags.forEach { add("#" + it) }
            }.filter { it.isNotBlank() && it != title.trim() }.distinct().joinToString(" · ")
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSoft,
                    maxLines = if (enlarged) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (enlarged && compactInfo && !account.isNullOrBlank() && account.trim()!=title.trim()) {
                Text(account.trim(), style=MaterialTheme.typography.bodySmall, color=InkSoft,
                    maxLines=1, overflow=TextOverflow.Ellipsis)
            }
            if (stacked) {
                LedgerRowAmount(displayAmount, color, row.occurredAt, Modifier.fillMaxWidth())
            }
        }
        if (!stacked) {
            Spacer(Modifier.width(9.dp))
            LedgerRowAmount(displayAmount, color, row.occurredAt)
        }
    }
}

@Composable
private fun LedgerRowAmount(amount: String, color: Color, occurredAt: Long, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val style = MoneyMedium.copy(fontFeatureSettings = "tnum", color = color)
        if (amount.length * LocalDensity.current.fontScale > 12f) {
            BasicText(amount, style = style, maxLines = 1, autoSize = TextAutoSize.StepBased(9.sp, 16.sp, 1.sp))
        } else {
            BasicText(amount, style = style, maxLines = 1)
        }
        Text(ROW_TIME_FMT.format(Instant.ofEpochMilli(occurredAt).atZone(ZoneId.systemDefault())),
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = InkFaint, maxLines = 1)
    }
}

@Composable
private fun EmptyState(text: String, hint: String?, action: String? = null, onAction: (() -> Unit)? = null) {
    val v = kapiVisual()
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        if (hint != null) {
            Box(Modifier.size(56.dp).background(v.surface, CircleShape), contentAlignment = Alignment.Center) {
                Icon(if (action != null) Icons.Filled.Search else Icons.Outlined.ReceiptLong,
                    null, tint = v.accent, modifier = Modifier.size(25.dp))
            }
        }
        Text(text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, color = v.ink)
        hint?.let { Text(it, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = v.secondary) }
        if (action != null && onAction != null) KapiVisualAction(onClick = onAction,
            tone = KapiActionTone.Utility) { Text(action) }
    }
}

private fun isCurrentMonth(state: LedgerUiState) = state.month == YearMonth.now()

// ---------------------------------------------------------------------------
// 纯函数：分组与汇总。没有 Compose 依赖，可以直接跑 JVM 单测。
// ---------------------------------------------------------------------------

data class DayGroup(val day: LocalDate, val rows: List<TxnEntity>, val expenseMinor: Long)

fun groupByDay(rows: List<TxnEntity>, zone: ZoneId = ZoneId.systemDefault(), originals: List<TxnEntity> = rows): List<DayGroup> =
    rows
        .groupBy { Instant.ofEpochMilli(it.occurredAt).atZone(zone).toLocalDate() }
        .toSortedMap(compareByDescending { it })
        .map { (day, list) ->
            DayGroup(
                day = day,
                rows = list.sortedByDescending { it.occurredAt },
                // 自转账（toAccountId 非空）不算支出：与 observeSummary 同一口径。
                // 漏掉它的日子，日头上的"支出 ¥12110"和顶部卡片的 ¥10.20 对不上。
                expenseMinor = list.netTotals(originals).expense,
            )
        }

/** 按分类汇总本月支出。返回金额倒序——用户看统计页第一眼想看的是花得最多的。 */
fun expenseByCategory(
    rows: List<TxnEntity>,
): List<Pair<String?, Long>> =
    rows.netByCategory().map { it.key to it.value }.sortedByDescending { it.second }
