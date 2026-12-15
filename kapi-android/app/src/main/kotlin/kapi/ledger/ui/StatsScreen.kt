package kapi.ledger.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kapi.ledger.data.TxnEntity
import kapi.ledger.data.financeEntry
import java.time.YearMonth

/**
 * 统计。
 *
 * 只回答一个问题：**这段时间的钱花在哪了**。按分类金额倒序，条形长度按占
 * 图中分类总额的占比，环形、进度条与数字使用相同分母。
 *
 * 周/月两个维度（2026-10-03 咔皮对齐 P2；咔皮是 周/月/年/自定义）。
 * 月走 [LedgerViewModel] 的既有状态；周**刻意不走 vm**——周会跨月
 * （9/29–10/5），vm 的整根数据管道都建立在 YearMonth 上，为周去改它要动
 * 账本页和汇总页。周模式在这页内部自己查区间（[kapi.ledger.data.TxnDao.inRange]），
 * 数据量是 7 天的行，现场查毫无压力。
 */
@Composable
fun StatsScreen(
    vm: LedgerViewModel,
    container: kapi.ledger.AppContainer,
    listState: LazyListState = rememberLazyListState(),
    scrollTail: androidx.compose.ui.unit.Dp = 0.dp,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    onOpenAdvanced: () -> Unit = {},
    onOpenCategory: (String?,String,Long,Long) -> Unit = {_,_,_,_->},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val allTransactions by vm.allRows.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val names = remember(categories) { categories.associate { it.id to it.name } }
    val iconsOf = remember(categories) { categories.associate { it.id to it.icon } }

    // ---- 维度状态：month（vm 管）/ week（本页自管，offset 相对本周）----
    var mode by rememberSaveable { androidx.compose.runtime.mutableStateOf("month") }
    var weekOffset by rememberSaveable { androidx.compose.runtime.mutableStateOf(0) }


    var yearOffset by rememberSaveable { androidx.compose.runtime.mutableStateOf(0) }



    val zone = java.time.ZoneId.systemDefault()
    val today = java.time.LocalDate.now(zone)
    val weekStart = remember(weekOffset, today) {
        today.plusWeeks(weekOffset.toLong())
            .with(java.time.DayOfWeek.MONDAY)
    }
    val weekEnd = weekStart.plusDays(7)
    val yearStart = remember(yearOffset, today) {
        today.plusYears(yearOffset.toLong()).withDayOfYear(1)
    }
    val yearEnd = yearStart.plusYears(1)
    val selectedRows = remember(allTransactions, state.rows, state.month, weekStart, yearStart, mode) {
        if (mode == "month") state.rows else {
            val start = (if (mode == "week") weekStart else yearStart).atStartOfDay(zone).toInstant().toEpochMilli()
            val end = (if (mode == "week") weekEnd else yearEnd).atStartOfDay(zone).toInstant().toEpochMilli()
            allTransactions.filter { it.occurredAt >= start && it.occurredAt < end }
        }
    }
    val originals = remember(allTransactions) { allTransactions.associate { it.id to it.financeEntry() } }
    val snapshot = remember(selectedRows, originals) { statisticsSnapshot(selectedRows, originals) }
    val byCategory = snapshot.categories
    val monthlyTotals = remember(selectedRows, originals, mode) {
        if (mode == "year") yearExpenseTrend(selectedRows, originals, zone) else emptyList()
    }
    val totalExpense = byCategory.sumOf { it.second }
    val selectedNet = snapshot.totals.expense
    val totalIncome = snapshot.totals.income
    val totalBalance = snapshot.totals.balance
    val loaded = state.loaded
    val start = when (mode) { "week" -> weekStart; "year" -> yearStart; else -> state.month.atDay(1) }
    val end = when (mode) { "week" -> weekEnd; "year" -> yearEnd; else -> state.month.plusMonths(1).atDay(1) }
    fun openCategory(id: String?) = onOpenCategory(id, names[id] ?: "未分类",
        start.atStartOfDay(zone).toInstant().toEpochMilli(), end.atStartOfDay(zone).toInstant().toEpochMilli())
    val reduced = LocalKapiReducedMotion.current
    val reveal = remember { Animatable(if (reduced) 1f else 0f) }
    // One shared progress for this period, even when a lazy item leaves and re-enters the viewport.
    LaunchedEffect(start, mode, loaded, reduced, totalExpense > 0) {
        if (!loaded || reduced) reveal.snapTo(1f) else {
            reveal.snapTo(0f)
            reveal.animateTo(1f, tween(480, easing = FastOutSlowInEasing))
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding()),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 2.dp,
            bottom = 18.dp + scrollTail,
        ),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item {
            val visual = kapiVisual()
            KapiScreenTitle("统计", horizontalPadding = 0.dp,
                trailing = {
                    KapiIconAction(onClick = onOpenAdvanced) {
                        Icon(Icons.Filled.Assessment, "高级统计与年度报告", tint = visual.accent)
                    }
                })
        }
        item {
            val periods = listOf("week", "month", "year")
            KapiSegments(listOf("周", "月", "年"), periods.indexOf(mode),
                onSelect = { mode = periods[it] }, modifier = Modifier.padding(bottom = 10.dp))
            if (mode == "week") {
                WeekHeader(
                    start = weekStart,
                    isCurrent = weekOffset == 0,
                    onPrev = { weekOffset -= 1 },
                    onNext = { weekOffset += 1 },
                )
            } else if (mode == "year") {
                YearHeader(
                    year = yearStart.year,
                    isCurrent = yearOffset == 0,
                    onPrev = { yearOffset -= 1 },
                    onNext = { yearOffset += 1 },
                )
                if (loaded) MonthTrendBars(
                    totals = monthlyTotals, year = yearStart.year, reveal = reveal.asState(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                )
            } else {
                StatsHeader(
                    month = state.month,
                    onPrev = { vm.shiftMonth(-1) },
                    onNext = { vm.shiftMonth(1) },
                )
            }
        }

        if (!loaded) {
            item { FinanceEmpty("正在载入…", "正在读取当前账本的统计数据。", Modifier.padding(top = 12.dp)) }
        } else if (byCategory.isEmpty()) {
            item { TotalBlock(selectedNet, totalIncome, totalBalance, Modifier.padding(top = 4.dp, bottom = 12.dp)) }
            item {
                val (title, note) = when {
                    selectedRows.isEmpty() -> "该周期暂无流水" to "可切换到其他周、月或年查看记录。"
                    selectedNet < 0 -> "没有净支出为正的分类" to "关联退款冲减超过支出，净支出为负。内部划转不计收支。"
                    else -> "没有净支出为正的分类" to "关联退款冲减支出；内部划转不计收支。"
                }
                FinanceEmpty(title, note)
            }
        } else {
            item {
                TotalBlock(
                    total = selectedNet,
                    income = totalIncome,
                    balance = totalBalance,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                )
            }
            item {
                val slices = byCategory.map { (id, minor) -> (names[id] ?: "未分类") to minor }
                FinancePanel(Modifier.padding(bottom = 10.dp), spacing = 6.dp) {
                    KapiSectionHeading("支出构成")
                    DonutChart(slices, totalExpense, reveal.asState()) { index -> openCategory(byCategory[index].first) }
                    Text("占比按净支出为正的分类计算", style = MaterialTheme.typography.bodySmall, color = InkSoft)
                }
            }
            items(byCategory, key = { it.first ?: "_" }) { (id, minor) ->
                CategoryBar(
                    modifier = Modifier.padding(bottom = 8.dp),
                    onClick = { openCategory(id) },
                    name = names[id] ?: "未分类",
                    icon = id?.let { iconsOf[it] },
                    minor = minor,
                    share = if (totalExpense > 0) minor.toFloat() / totalExpense.toFloat() else 0f,
                )
            }
        }
    }
}

/** Keep each chart symbol in sync with its segment and bar, including custom categories. */
@Composable
private fun chartInk(name: String): Color {
    val base = categoryTone(name).base
    return if (LocalKapiDark.current) androidx.compose.ui.graphics.lerp(base, Color.White, .34f)
    else androidx.compose.ui.graphics.lerp(base, Color.Black, .10f)
}

/** The chart and legend share a palette and denominator. Never paint a minimum
 * wedge bigger than the category it represents. The complete ranking follows. */
@Composable
private fun DonutChart(slices: List<Pair<String, Long>>, total: Long,
    reveal: androidx.compose.runtime.State<Float>, onOpen: (Int) -> Unit) {
    if (total <= 0) return
    val colors = slices.map { (name, _) -> chartInk(name) }
    val v = kapiVisual()
    val proportions = slices.map { (it.second.toDouble() / total).toFloat() }
    val ring: @Composable () -> Unit = {
        Box(Modifier.size(124.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = size.minDimension * .123f
                val diameter = size.minDimension - stroke
                val topLeft = androidx.compose.ui.geometry.Offset((size.width-diameter)/2, (size.height-diameter)/2)
                val arcSize = androidx.compose.ui.geometry.Size(diameter, diameter)
                val pen = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke)
                drawArc(v.raised, 0f, 360f, false, topLeft, arcSize, style = pen)
                var start = 0f
                for (i in proportions.indices) {
                    val angle = 360f * proportions[i]
                    val gap = if (proportions.size == 1) 0f else minOf(2.2f, angle * .15f)
                    val sweep = minOf(angle, reveal.value * 360f - start) - gap
                    if (sweep > 0f) drawArc(colors[i], start - 90f + gap / 2f, sweep, false, topLeft, arcSize, style = pen)
                    start += angle
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(slices.size.toString(), style = MaterialTheme.typography.titleLarge, color = v.ink)
                Text("分类", style = MaterialTheme.typography.labelMedium, color = v.secondary)
            }
        }
    }
    val legend: @Composable () -> Unit = {
        Column {
            slices.take(3).forEachIndexed { index, (name, _) ->
                KapiTapSurface({ onOpen(index) }, Modifier.fillMaxWidth(), fill = Color.Transparent,
                    onClickLabel = "查看分类明细") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(9.dp).background(colors[index], CircleShape))
                        Text(name, color = v.ink, style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(formatShare(proportions[index]), style = MaterialTheme.typography.labelLarge, color = v.ink)
                    }
                }
            }
            if (slices.size > 3) Text("另有 ${slices.size - 3} 个分类", style = MaterialTheme.typography.bodySmall, color = v.secondary)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 298.dp || LocalDensity.current.fontScale > 1.22f) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { ring(); legend() }
        } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            ring()
            Box(Modifier.weight(1f)) { legend() }
        }
    }
}

@Composable
private fun StatsHeader(month: YearMonth, onPrev: () -> Unit, onNext: () -> Unit) =
    StatsPeriod("${month.monthValue} 月支出构成", "${month.year} 年", "上一月", "下一月", onPrev, onNext)

@Composable
private fun WeekHeader(start: java.time.LocalDate, isCurrent: Boolean, onPrev: () -> Unit, onNext: () -> Unit) {
    val last = start.plusDays(6)
    StatsPeriod(if (isCurrent) "本周支出构成" else "周支出构成",
        "${start.monthValue}.${start.dayOfMonth} – ${last.monthValue}.${last.dayOfMonth}",
        "上一周", "下一周", onPrev, onNext)
}

@Composable
private fun YearHeader(year: Int, isCurrent: Boolean, onPrev: () -> Unit, onNext: () -> Unit) =
    StatsPeriod(if (isCurrent) "今年支出构成" else "年支出构成", "$year 年", "上一年", "下一年", onPrev, onNext)

@Composable
private fun StatsPeriod(title: String, date: String, previous: String, next: String,
    onPrev: () -> Unit, onNext: () -> Unit) {
    val v = kapiVisual()
    KapiPanel(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            KapiIconAction(onClick = onPrev) { Icon(Icons.Filled.ChevronLeft, previous, tint = v.ink) }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, color = v.ink, style = MaterialTheme.typography.titleMedium,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Text(date, color = v.secondary, style = MaterialTheme.typography.labelMedium)
            }
            KapiIconAction(onClick = onNext) { Icon(Icons.Filled.ChevronRight, next, tint = v.ink) }
        }
    }
}

/** A shared zero line keeps refunds visible even for a year with only negative months. */
@Composable
private fun MonthTrendBars(totals: List<Long>, year: Int, reveal: androidx.compose.runtime.State<Float>,
    modifier: Modifier = Modifier) {
    if (totals.size != 12) return
    val high = (totals.maxOrNull() ?: 0L).coerceAtLeast(0L).toDouble()
    val low = (totals.minOrNull() ?: 0L).coerceAtMost(0L).toDouble()
    val range = (high - low).coerceAtLeast(1.0)
    val baseline = (high / range).toFloat()
    var chosen by rememberSaveable(year) { androidx.compose.runtime.mutableIntStateOf(-1) }
    val current = if (chosen in totals.indices) chosen else totals.indices.maxBy { kotlin.math.abs(totals[it].toDouble()) }
    val v = kapiVisual()
    FinancePanel(modifier, spacing = 6.dp) {
        Text("每月净支出趋势", style = MaterialTheme.typography.titleMedium, color = v.ink)
        Text("${current+1} 月   ¥ ${ledgerGroupedYuan(totals[current])}", style = MoneyMedium, color = v.accent)
        val large = LocalDensity.current.fontScale > 1.3f
        Row(Modifier.fillMaxWidth().drawBehind {
            val y = 78.dp.toPx() * baseline
            drawLine(v.secondary.copy(alpha = .19f), androidx.compose.ui.geometry.Offset(0f, y),
                androidx.compose.ui.geometry.Offset(size.width, y), strokeWidth = 1.dp.toPx())
        }) {
            totals.forEachIndexed { i, value ->
                val active = i == current
                val tint = if (value < 0L) IncomeGreen else v.accent
                val color by androidx.compose.animation.animateColorAsState(tint.copy(alpha = if (active) 1f else .48f),
                    tween(if (LocalKapiReducedMotion.current) 0 else 190), label = "monthTint")
                KapiTapSurface(onClick = { chosen = i }, modifier = Modifier.weight(1f).semantics {
                    selected = active
                    contentDescription = "${i+1}月净支出 ${ledgerGroupedYuan(value)} 元"
                }, fill = Color.Transparent, shape = RoundedCornerShape(8.dp)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Canvas(Modifier.fillMaxWidth().height(78.dp)) {
                            val mid = size.height * baseline
                            val h = (value / range * size.height).toFloat() * reveal.value
                            val w = size.width * .56f
                            val x = (size.width - w) / 2
                            if (value == 0L) {
                                drawRoundRect(v.secondary.copy(alpha = .32f),
                                    androidx.compose.ui.geometry.Offset(x, (mid - 1.dp.toPx()).coerceIn(0f, size.height-2.dp.toPx())),
                                    androidx.compose.ui.geometry.Size(w, 2.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
                            } else if (h != 0f) {
                                drawRoundRect(Brush.verticalGradient(listOf(color, color.copy(alpha = color.alpha * .72f))),
                                    androidx.compose.ui.geometry.Offset(x, minOf(mid, mid-h)),
                                    androidx.compose.ui.geometry.Size(w, kotlin.math.abs(h)),
                                    androidx.compose.ui.geometry.CornerRadius(w / 2))
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(if (!large || i%3==0 || active) "${i+1}" else "",
                            maxLines = 1, style = MaterialTheme.typography.labelSmall,
                            color = if (active) v.accent else v.secondary,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
        if (low < 0) Text("绿色为退款冲减后净支出为负的月份", style = MaterialTheme.typography.bodySmall, color = v.secondary)
    }
}

@Composable
private fun TotalBlock(total: Long, income: Long, balance: Long, modifier: Modifier = Modifier) {
    val v = kapiVisual()
    FinancePanel(modifier, prominent = true, spacing = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("净支出", style = MaterialTheme.typography.labelMedium, color = v.secondary)
            Text("¥ ${ledgerGroupedYuan(total)}", style = MoneyLarge, color = v.ink)
        }
        FinanceMetricPair(
            first = { FinanceMetric("收入", "¥ ${ledgerGroupedYuan(income)}", IncomeGreen) },
            second = { FinanceMetric("结余", "¥ ${ledgerGroupedYuan(balance)}",
                if (balance >= 0) v.accent else ExpenseRed) },
        )
    }
}

@Composable
private fun CategoryBar(name: String, icon: String?, minor: Long, share: Float,
    modifier: Modifier = Modifier, onClick: () -> Unit) {
    val tint = chartInk(name)
    val v = kapiVisual()
    val animated by animateFloatAsState(
        targetValue = share.coerceIn(0f, 1f), animationSpec = if (LocalKapiReducedMotion.current) snap() else tween(340), label = "bar",
    )
    KapiTapSurface(onClick = onClick, modifier = modifier.fillMaxWidth(),
        shape = KapiPanelShape, fill = v.surface, onClickLabel = "查看分类明细") {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                CategoryArtwork(name, icon, size = 21.dp, tint = tint)
                Text(name, style = MaterialTheme.typography.bodyLarge, color = v.ink,
                    modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("¥ ${ledgerGroupedYuan(minor)}", color = v.ink, style = MaterialTheme.typography.titleMedium)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = v.secondary, modifier = Modifier.size(16.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(7.dp).clip(CircleShape).background(v.raised)) {
                    Box(Modifier.fillMaxWidth(animated).height(7.dp).clip(CircleShape).background(tint))
                }
                Text(formatShare(share), style = MaterialTheme.typography.labelMedium, color = v.secondary)
            }
        }
    }
}

/** 保留一位小数；只在实际占满时显示 100%，避免 100% 与小分类并存。 */
fun formatShare(share: Float): String {
    if (share.isNaN() || share <= 0f) return "0%"
    if (share >= 1f) return "100%"
    val pct = (share * 100f).coerceAtMost(99.9f)
    if (pct < 0.1f) return "<0.1%"
    return "%.1f%%".format(java.util.Locale.ROOT, pct)
}
