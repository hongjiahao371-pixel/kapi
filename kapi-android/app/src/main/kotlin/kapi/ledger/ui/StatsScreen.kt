package kapi.ledger.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import kapi.core.llm.Money
import kapi.ledger.data.TxnEntity
import kapi.ledger.data.financeEntry
import java.time.YearMonth

/**
 * 统计。
 *
 * 只回答一个问题：**这段时间的钱花在哪了**。按分类金额倒序，条形长度按占
 * 最大项的比例——不用绝对值刻度，因为用户比的是"餐饮比交通多多少"，
 * 不是"餐饮是不是 40%"。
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
    val maxMinor = byCategory.maxOfOrNull { it.second } ?: 0L
    val totalExpense = byCategory.sumOf { it.second }
    val selectedNet = snapshot.totals.expense
    val totalIncome = snapshot.totals.income
    val totalBalance = snapshot.totals.balance
    val loaded = state.loaded

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = contentPadding.calculateTopPadding() + 4.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item {
            val visual = kapiVisual()
            KapiScreenTitle("统计", subtitle = "了解花在哪、还剩多少", horizontalPadding = 0.dp,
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
                    totals = monthlyTotals,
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
                    modifier = Modifier.padding(top = 4.dp, bottom = 20.dp),
                )
            }
            item {
                // 环形图放在"合计"和"排行"之间。之前这页只有一个总数 + 一排
                // 横条，一屏里没有任何一处能一眼看出**结构**——横条要一行一行
                // 读才能拼出"居住占了八成"，而环形一眼就有。
                val names2 = byCategory.map { (id, minor) -> (names[id] ?: "未分类") to minor }
                FinancePanel(Modifier.padding(bottom = 12.dp), spacing = 8.dp) {
                    KapiSectionHeading("支出构成", "仅展示净支出为正的分类；占比按图中分类计算。")
                    DonutChart(slices = names2, total = totalExpense,
                        modifier = Modifier.fillMaxWidth().height(
                            if (LocalDensity.current.fontScale >= 1.45f) 174.dp else 148.dp))
                }
            }
            items(byCategory, key = { it.first ?: "_" }) { (id, minor) ->
                CategoryBar(
                    modifier = Modifier.padding(bottom = 8.dp),
                    onClick = {
                        val start=when(mode) { "week" -> weekStart; "year" -> yearStart; else -> state.month.atDay(1) }
                        val end=when(mode) { "week" -> weekEnd; "year" -> yearEnd; else -> state.month.plusMonths(1).atDay(1) }
                        onOpenCategory(id,names[id] ?: "未分类",start.atStartOfDay(zone).toInstant().toEpochMilli(),end.atStartOfDay(zone).toInstant().toEpochMilli())
                    },
                    name = names[id] ?: "未分类",
                    icon = id?.let { iconsOf[it] },
                    minor = minor,
                    ratio = if (maxMinor > 0) minor.toFloat() / maxMinor.toFloat() else 0f,
                    share = if (totalExpense > 0) minor.toFloat() / totalExpense.toFloat() else 0f,
                )
            }
        }
    }
}

/**
 * 支出构成环形图。
 *
 * ## 三个踩过的点
 *
 * **颜色必须在 Canvas 外面解析。** `categoryTone` 是 `@Composable`（它要读
 * `isSystemInDarkTheme()`），而 `Canvas` 的 lambda 是 `DrawScope`——不是
 * composable 上下文，在里面调会直接编译不过。正确做法是先 `map` 成一个
 * `List<Color>` 再传进去。
 *
 * **段与段之间必须留缝。** 不留缝的话相邻两段的抗锯齿边缘会互相混色，
 * 边界糊成一条说不清的颜色带；留 2.5° 就够，缝太宽会让只有两三项的月份
 * 看起来像被咬掉几口。
 *
 * **只有一项时不要留缝。** 360° 减掉缝 = 359.5°，起点和终点错开的那 0.5°
 * 在视觉上是一个缺口，读起来像"还有一项没画出来"。所以缝只加在**段与段之间**，
 * 不加在首尾。
 */
@Composable
private fun DonutChart(
    slices: List<Pair<String, Long>>,
    total: Long,
    modifier: Modifier = Modifier,
    onOpenAdvanced: () -> Unit = {},
) {
    // 颜色在 composable 作用域里解析，不能留到 DrawScope 里。
    val colors = slices.map { (name, _) -> categoryTone(name).base }
    val mins = slices.map { it.second }

    val progress by animateFloatAsState(
        targetValue = if (total > 0) 1f else 0f,
        animationSpec = tween(durationMillis = 620, easing = FastOutSlowInEasing),
        label = "donut",
    )

    Box(modifier, contentAlignment = Alignment.Center) {
        // 【必须锁成正方形】donut 是弧，半径只有一个值。外面如果给的是
        // fillMaxWidth + 固定高度（912 × 499 这种），弧会跟着一起被拉扁，
        // 画出来是一个**椭圆环**——统计页第一眼最扎眼的错就是这个。
        // 弧的尺寸只能从 size 里取，而 size 就是 Canvas 自己的尺寸，
        // 所以要正方形就得先把 Canvas 本身做成正方形，不能靠 drawArc 里补偿。
        Canvas(Modifier.size(132.dp)) {
            if (total <= 0) return@Canvas
            val stroke = size.minDimension * 0.135f
            val half = stroke / 2f
            val arcSize = androidx.compose.ui.geometry.Size(
                size.width - stroke,
                size.height - stroke,
            )
            val topLeft = androidx.compose.ui.geometry.Offset(half, half)
            val gap = if (mins.size > 1) 2.5f else 0f

            var start = -90f
            for (i in mins.indices) {
                val frac = mins[i].toFloat() / total.toFloat()
                val sweep = frac * 360f * progress
                if (sweep <= 0.01f) continue
                drawArc(
                    color = colors[i],
                    startAngle = start + gap / 2f,
                    sweepAngle = (sweep - gap).coerceAtLeast(0.6f),
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke),
                )
                start += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("支出构成", style = MaterialTheme.typography.labelSmall, color = InkSoft)
            Text(
                "${slices.size} 个分类",
                style = MoneyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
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
    FinancePanel(Modifier.padding(bottom = 8.dp), spacing = 0.dp) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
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

/** 年模式的月度趋势：12 根细条，高度按最大月归一。 */
@Composable
private fun MonthTrendBars(totals: List<Long>, modifier: Modifier = Modifier) {
    val max = totals.maxOrNull() ?: 0L
    val negative = totals.mapIndexedNotNull { index, minor ->
        if (minor < 0) "${index + 1} 月：¥ ${Money.toYuanDisplay(minor)}" else null
    }
    FinancePanel(modifier, spacing = 0.dp) {
        KapiSectionHeading("每月净支出趋势",
            if (negative.isEmpty()) "灰色短线表示净支出为零。" else "只为正值绘制蓝柱；负值见下方。")
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth().height(72.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            totals.forEachIndexed { i, v ->
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(
                                52.dp * ((if (max > 0) v.toFloat() / max else 0f).coerceIn(0.04f, 1f)),
                            )
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (v > 0) Brand else InkFaint.copy(alpha = 0.25f)),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${i + 1}",
                        style = MaterialTheme.typography.labelSmall,
                        color = InkFaint,
                    )
                }
            }
        }
        if (negative.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("净支出为负（关联退款冲减超过支出）",
                color = kapiVisual().secondary, style = MaterialTheme.typography.bodySmall)
            Text(negative.joinToString("、"), color = kapiVisual().ink, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun TotalBlock(total: Long, income: Long, balance: Long, modifier: Modifier = Modifier) {
    val v = kapiVisual()
    FinancePanel(modifier, prominent = true, spacing = 12.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("净支出", style = MaterialTheme.typography.labelMedium, color = v.secondary)
            Text("¥ ${Money.toYuanDisplay(total)}", style = MoneyLarge, color = v.ink)
        }
        FinanceMetricPair(
            first = { FinanceMetric("收入", "¥ ${Money.toYuanDisplay(income)}", IncomeGreen) },
            second = { FinanceMetric("结余", "¥ ${Money.toYuanDisplay(balance)}",
                if (balance >= 0) v.accent else ExpenseRed) },
        )
    }
}

@Composable
private fun CategoryBar(name: String, icon: String?, minor: Long, ratio: Float, share: Float,
    modifier: Modifier = Modifier, onClick: () -> Unit) {
    val tone = categoryTone(name)
    val v = kapiVisual()
    val animated by animateFloatAsState(
        targetValue = ratio.coerceIn(0f, 1f), animationSpec = tween(durationMillis = 420), label = "bar",
    )
    KapiTapSurface(onClick = onClick, modifier = modifier.fillMaxWidth(),
        shape = KapiPanelShape, fill = v.surface, onClickLabel = "查看分类明细") {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                CategoryArtwork(name, icon, size = 25.dp)
                Text(name, style = MaterialTheme.typography.bodyLarge, color = v.ink,
                    modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("¥ ${Money.toYuanDisplay(minor)}", color = v.ink, style = MaterialTheme.typography.titleMedium)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = v.secondary, modifier = Modifier.size(16.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(7.dp).clip(CircleShape).background(v.raised)) {
                    Box(Modifier.fillMaxWidth(animated).height(7.dp).clip(CircleShape).background(tone.base))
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
