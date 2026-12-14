package kapi.ledger.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.background
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Button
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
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
    onOpenSettings: () -> Unit,
    onOpenBooks: () -> Unit = {},
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val books by remember(container) { container.db.ledgerDao().observeAll() }.collectAsStateWithLifecycle(initialValue=emptyList())
    val allTransactions by vm.allRows.collectAsStateWithLifecycle()
    // 标签：txnId → [tag]。设备本地（txn_tag 表），用于行展示 + 按标签筛选。
    val familyAuthors by vm.familyAuthors.collectAsStateWithLifecycle()
    val tagRows by vm.txnTags.collectAsStateWithLifecycle()
    val tagsByTxn = remember(tagRows) { tagRows.groupBy({ it.txnId }, { it.tag }) }
    val allTags = remember(tagRows) { tagRows.map { it.tag }.distinct().sorted() }
    var tagFilter by rememberSaveable { mutableStateOf<String?>(null) }

    // 预算和金额使用同一个选中月份，历史月不能套用当前月预算。
    val budgetSnapshot by vm.monthBudgets.collectAsStateWithLifecycle()
    val monthBudget = budgetSnapshot?.takeIf { it.month == state.month && it.ledgerId == state.ledgerId }
        ?.rows?.firstOrNull { it.categoryId == null }?.amountMinor
    val categories by vm.categories.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val categoryNames = remember(categories) { categories.associate { it.id to it.name } }
    val categoryIcons = remember(categories) { categories.associate { it.id to it.icon } }
    val accountNames = remember(accounts) { accounts.associate { it.id to it.name } }
    val scope = rememberCoroutineScope()
    // 点开的是**编辑**面板，删除是面板里的一个按钮。
    // 原来点一下直接弹"确定删除吗"——那是个**不可逆**操作放在最顺手的位置上，
    // 而用户点一行时想做的事九成是"改一下分类"。自动分类判错时尤其如此：
    // 没有这里就没有改的入口，也就没有自学习的数据。
    var editing by remember { mutableStateOf<TxnEntity?>(null) }
    var askDelete by remember { mutableStateOf<TxnEntity?>(null) }
    // 长按进入多选模式：选中的 txnId 集合，支持批量删除。
    var selectionMode by remember(state.month, state.ledgerId, tagFilter) { mutableStateOf(false) }
    val selected = remember(state.month, state.ledgerId, tagFilter) { mutableStateListOf<String>() }
    var askBatchDelete by remember(state.month, state.ledgerId, tagFilter) { mutableStateOf<List<String>?>(null) }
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
    // 按标签筛选：选中标签时只显示打了它的账。
    val visibleRows = remember(state.rows, tagFilter, tagsByTxn) {
        if (tagFilter == null) state.rows
        else state.rows.filter { tagsByTxn[it.id]?.contains(tagFilter) == true }
    }
    val visibleIds = remember(visibleRows) { visibleRows.map { it.id }.toSet() }
    LaunchedEffect(visibleIds) {
        selected.retainAll(visibleIds)
    }
    BackHandler(enabled = selectionMode && askBatchDelete == null && !deleting) { exitSelection() }

    val grouped = remember(visibleRows,allTransactions) { groupByDay(visibleRows, originals=allTransactions) }

    // 月度合计跟着筛选走：筛选后的行重算汇总，用户看到的数字自洽。
    val monthSummary = remember(visibleRows) {
        var e = 0L; var i = 0L
        for (r in visibleRows) {
            if (r.toAccountId != null) continue
            when (r.direction) {
                "INCOME" -> i += r.amountMinor
                "EXPENSE" -> e += r.amountMinor
            }
        }
        kapi.ledger.data.MonthSummary(e, i)
    }

    Scaffold(
        modifier = modifier,
        // 透明：KapiRoot 已经铺了液态背景，这里再铺一层不透明底色，
        // 玻璃和光斑就全被盖死了——页面会退回成一块平色。
        containerColor = Color.Transparent,
        // 底部导航条由外层 KapiRoot 画，所以这里的 inset 必须归零，
        // 否则 Scaffold 会自己再垫一份，列表底部凭空多出一大块空白。
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { inner ->
        // 工具栏和列表必须纵向排布；同层叠放会让满屏列表遮住删除按钮。
        Column(
            modifier = Modifier.fillMaxSize().padding(
                top = contentPadding.calculateTopPadding() + inner.calculateTopPadding() + 4.dp,
            ),
        ) {
            // 同一个固定高度的栏切换内容，不改变下面列表的起点和滚动位置。
            Box(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 16.dp)) {
                Crossfade(
                    targetState = selectionMode,
                    animationSpec = tween(160),
                    modifier = Modifier.fillMaxSize(),
                    label = "ledger-selection-toolbar",
                ) { selecting ->
                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        if (selecting) {
                            Text("已选 ${selected.size} 笔", style = MaterialTheme.typography.titleSmall, color = Ink)
                            Spacer(Modifier.weight(1f))
                            val allSelected = visibleIds.isNotEmpty() && selected.containsAll(visibleIds)
                            AppTextButton(enabled = !deleting && visibleIds.isNotEmpty(), onClick = {
                                selected.clear()
                                if (!allSelected) selected.addAll(visibleIds)
                            }) {
                                Text(if (allSelected) "全不选" else if (tagFilter == null) "全选本月" else "全选筛选", color = Brand)
                            }
                            AppTextButton(enabled = !deleting && selected.isNotEmpty(), onClick = { askBatchDelete = selected.toList() }) {
                                Text(if (deleting) "删除中" else "删除", color = ExpenseRed)
                            }
                            AppTextButton(enabled = !deleting, onClick = { exitSelection() }) { Text("取消", color = InkSoft) }
                        } else {
                            AppTextButton(onClick = onOpenBooks) {
                                Text((books.firstOrNull { it.id == state.ledgerId }?.name ?: "我的账本") + "  ›", color = Ink)
                            }
                            Spacer(Modifier.weight(1f))
                            AppTextButton(enabled = state.loaded && visibleRows.isNotEmpty(), onClick = { selectionMode = true }) {
                                Text("多选", color = Brand)
                            }
                        }
                    }
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 0.dp,
                    bottom = contentPadding.calculateBottomPadding() + 24.dp,
                ),
            ) {
                item {
                    MonthBar(
                        state = state,
                        onPrev = { vm.shiftMonth(-1) },
                        onNext = { vm.shiftMonth(1) },
                        onToday = { vm.goToCurrentMonth() },
                        // 齿轮保留着：底部导航说明"这是三个平级页面"，而设置
                        // 从任何页面一键可到更符合"顺手"这个直觉。配 NAS 是
                        // 低频操作，但它是这个产品最核心的一步，藏在二级页里
                        // 等于把它变成一个"没人会找到的功能"。
                        onSettings = onOpenSettings,
                    )
                }

                item {
                    SummaryCard(
                        state.copy(summary = monthSummary),
                        monthBudget,
                        Modifier.padding(top = 4.dp),
                    )
                }
                if (allTags.isNotEmpty()) {
                    item(key = "tag-filter") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            item {
                                TagFilterChip("全部", tagFilter == null) { tagFilter = null }
                            }
                            items(allTags) { t ->
                                TagFilterChip("#" + t, tagFilter == t) { tagFilter = if (tagFilter == t) null else t }
                            }
                        }
                    }
                }

                if (!state.loaded) {
                    item { EmptyState("正在载入…", showHint = false) }
                } else if (state.rows.isEmpty()) {
                    item {
                        EmptyState(
                            if (isCurrentMonth(state)) "这个月还没有记账" else "这个月没有记录",
                            showHint = true,
                        )
                    }
                } else if (visibleRows.isEmpty()) {
                    item { EmptyState("没有符合标签的记录", showHint = false) }
                } else {
                    for (group in grouped) {
                        item(key = "h-${group.day}") { DayHeader(group) }
                        items(group.rows, key = { it.id }) { row ->
                            val isSelected = row.id in selected
                            TxnRow(
                                row = row,
                                category = row.categoryId?.let { categoryNames[it] },
                                categoryIcon = row.categoryId?.let { categoryIcons[it] },
                                account = row.accountId?.let { accountNames[it] },
                                tags = tagsByTxn[row.id].orEmpty(),
                                recorder = familyAuthors[row.id],
                                selectionMode = selectionMode,
                                selected = isSelected,
                                onClick = {
                                    if (!deleting) {
                                        if (selectionMode) toggleSelect(row.id) else editing = row
                                    }
                                },
                                onLongClick = {
                                    if (!deleting) {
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

    askBatchDelete?.let { ids ->
        FormDialog(
            onDismissRequest = { askBatchDelete = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
            title = { Text("删除选中的 ${ids.size} 笔？") },
            text = {
                val book = books.firstOrNull { it.id == state.ledgerId }?.name ?: "我的账本"
                Text("$book · ${state.month.year}年${state.month.monthValue}月" +
                    (tagFilter?.let { " · #$it 筛选结果" } ?: "") +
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
private fun MonthBar(
    state: LedgerUiState,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onToday: () -> Unit,
    onSettings: () -> Unit,
) {
    val isCurrent = isCurrentMonth(state)
    Box(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(
            modifier = Modifier.align(Alignment.Center),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIconButton(onClick = onPrev) {
                Icon(Icons.Filled.ChevronLeft, contentDescription = "上一月", tint = InkSoft)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "${state.month.monthValue} 月",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = if (isCurrent) "${state.month.year} 年 · 本月" else "${state.month.year} 年",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isCurrent) Brand else InkFaint,
                )
            }
            AppIconButton(onClick = onNext) {
                Icon(Icons.Filled.ChevronRight, contentDescription = "下一月", tint = InkSoft)
            }
        }

        // 回到本月：只在离开了本月时出现，给一个常驻的"本月"按钮不如
        // 在标题里标出"你现在不在本月"来得省地方。
        if (!isCurrent) {
            Text(
                text = "回到本月",
                style = MaterialTheme.typography.labelMedium,
                color = Brand,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .clip(RoundedCornerShape(8.dp))
                    .glassClickable { onToday() }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }

        AppIconButton(
            onClick = onSettings,
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            Icon(Icons.Filled.Settings, contentDescription = "设置", tint = InkSoft)
        }
    }
}

@Composable
private fun SummaryCard(
    state: LedgerUiState,
    monthBudget: Long?,
    modifier: Modifier = Modifier,
) {
    val negative = state.summary.balanceMinor < 0
    val periodLabel = if (isCurrentMonth(state)) "本月" else "${state.month.monthValue}月"
    CondensedCard(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${periodLabel}结余",
                    style = MaterialTheme.typography.titleMedium,
                    color = Ink,
                )
            }

            Spacer(Modifier.height(4.dp))
            Text(
                text = "¥ ${Money.toYuanDisplay(state.summary.balanceMinor)}",
                style = MoneyLarge,
                color = Ink,
                maxLines = 1,
            )

            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth()) {
                // 两列**左对齐**、竖条挂标签——咔皮的排版。竖条颜色是语义：
                // 支出红、收入绿，比字的颜色更快一层。
                SummaryColumn("月净支出", state.summary.expenseMinor, ExpenseRed, Modifier.weight(1f))
                SummaryColumn("月收入", state.summary.incomeMinor, IncomeGreen, Modifier.weight(1f))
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
                            "¥ " + Money.toYuanDisplay(if(over) -remain else remain),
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
}

@Composable
private fun SummaryColumn(
    label: String,
    minor: Long,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .width(3.dp)
                .height(26.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(accent),
        )
        Spacer(Modifier.width(8.dp))
        Column {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = InkSoft,
            )
            Text(
                "¥ ${Money.toYuanDisplay(minor)}",
                style = MoneyMedium,
                color = Ink,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DayHeader(group: DayGroup) {
    val isToday = group.day == LocalDate.now()
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (isToday) "今天" else DAY_FMT.format(group.day),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            WEEKDAY[group.day.dayOfWeek.value - 1],
            style = MaterialTheme.typography.bodySmall,
            color = InkFaint,
        )
        Spacer(Modifier.weight(1f))
        // 当日无支出就什么都不显示——"支出 ¥0.00" 是一行纯噪音，
        // 咔皮的列表里没有这种零账提示。
        if (group.expenseMinor != 0L) {
            Text(
                "净支出 ¥${Money.toYuanDisplay(group.expenseMinor)}",
                style = MaterialTheme.typography.bodySmall,
                color = InkSoft,
            )
        }
    }
}

/** 行内时刻。日期已经由日分组头表达，行内只补 HH:mm——自动记账存的
 * 是账单页解析出的「支付时间」，不是识别那一刻，用户对账时两边的
 * 时间能对上。 */
private val ROW_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")

/** 编辑弹窗标题里的完整时刻。弹窗脱离了列表的日分组上下文，
 * 光 HH:mm 对不上账（用户拿它跟微信账单页核对的），日期必须带上。 */
private val TXN_FULL_TIME_FMT = DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm")

@Composable
private fun TxnRow(
    row: TxnEntity,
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
    // 取色按**分类名**而不是 categoryId：id 在不同设备、不同同步顺序下会变，
    // 而"橙色 = 购物"是用户要记住的东西。统计页用的是同一张表，两处颜色一致。
    val tone = categoryTone(category)
    val title = ledgerTransactionTitle(row, category)
    val sign = if (isExpense) "-" else "+"
    val color = when (row.direction) {
        "INCOME" -> IncomeGreen
        "EXPENSE" -> ExpenseRed
        else -> InkSoft
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) Brand.copy(alpha = 0.14f) else Color.Transparent)
            .glassClickable(onLongClick = onLongClick) { onClick() }
            .padding(vertical = 10.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(tone.container),
            contentAlignment = Alignment.Center,
        ) {
            CategoryArtwork(category, categoryIcon, size = 30.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // 副标题不能把标题再抄一遍。标题已经用了分类的时候（没填商户和备注），
            // 副标题就只留账户——否则每行都会显示两次"餐饮"。
            val subtitle = buildList {
                if(kapi.core.sync.SyncNamespace.isFamilyId(row.ledgerId))recorder?.takeIf {it.isNotBlank()}?.let {add(it)}
                if (title != category) category?.let { add(it) }
                add(row.note ?: account ?: "")
                tags.forEach { add("#" + it) }
            }.filter { it.isNotBlank() }.joinToString(" · ")
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSoft,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        if (selectionMode) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(if (selected) Brand else Color.Transparent)
                    .border(1.5.dp, if (selected) Brand else InkSoft.copy(alpha = 0.5f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) Text("✓", style = MaterialTheme.typography.labelSmall, color = Color.White)
            }
            Spacer(Modifier.width(6.dp))
        }
        // 金额下面垫一行 HH:mm：放在右列而不塞进副标题，是因为副标题
        // 已经是「类目 · 备注 · 标签」拼的，再挤进去会被省略号吃掉。
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = sign + Money.toYuanDisplay(row.amountMinor),
                style = MoneyMedium,
                color = color,
                maxLines = 1,
            )
            Text(
                text = ROW_TIME_FMT.format(
                    Instant.ofEpochMilli(row.occurredAt).atZone(ZoneId.systemDefault()),
                ),
                style = MaterialTheme.typography.labelSmall,
                color = InkFaint,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun EmptyState(text: String, showHint: Boolean) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.size(64.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Outlined.ReceiptLong,
                    contentDescription = null,
                    tint = InkFaint,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (showHint) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "点底部「记一笔」开始记录",
                style = MaterialTheme.typography.bodyMedium,
                color = InkSoft,
                textAlign = TextAlign.Center,
            )
        }
    }
}


@Composable
private fun TagFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = if (selected) Ink else InkSoft,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) MaterialTheme.colorScheme.surface.copy(alpha = 0.78f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f))
            .border(0.7.dp, InkFaint.copy(alpha = if (selected) 0.14f else 0f), RoundedCornerShape(14.dp))
            .glassClickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
    )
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
