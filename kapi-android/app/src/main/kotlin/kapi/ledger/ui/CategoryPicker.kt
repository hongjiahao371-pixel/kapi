package kapi.ledger.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kapi.ledger.data.CategoryEntity
import kotlinx.coroutines.launch

private fun categoryAccent(dark: Boolean) = if (dark) Color(0xFF64B4FF) else Color(0xFF0067D9)

private data class CategoryPage(val key: String, val major: CategoryEntity?, val searching: Boolean,
    val entries: List<CategoryEntity>)

/** 共用四列分类宫格：只浏览和选择，不直接修改账单。 */
@OptIn(ExperimentalAnimationApi::class)
@Composable
internal fun CategoryPickerContent(
    categories: List<CategoryEntity>,
    isExpense: Boolean,
    selectedId: String?,
    onSelect: (CategoryEntity) -> Unit,
    onCreate: suspend (String, String?, String?) -> CategoryEntity?,
    onClose: () -> Unit,
    enabled: Boolean = true,
    onEditIcon: (suspend (String, String?) -> Unit)? = null,
    allowCreate: Boolean = true,
    summary: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
) {
    val dark = LocalKapiDark.current
    val ink = if (dark) Color(0xFFF5F5F7) else Color(0xFF1C1C1E)
    val subtle = if (dark) Color(0xFFB1B1B7) else Color(0xFF6D6D72)
    val field = if (dark) Color(0xFF343438) else Color(0xFFF1F1F4)
    val accent = categoryAccent(dark)
    val motion = !LocalKapiReducedMotion.current
    val kind = if (isExpense) "EXPENSE" else "INCOME"
    val available = categories.filter { !it.deleted && it.kind == kind }.sortedBy { it.sortOrder }
    val ids = available.map { it.id }.toSet()
    val majors = available.filter { it.parentId == null || it.parentId !in ids }
    var majorId by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var createOpen by remember { mutableStateOf(false) }
    var editIconOpen by remember { mutableStateOf(false) }
    val major = available.firstOrNull { it.id == majorId }
    val picked = available.firstOrNull { it.id == selectedId }
    val parent = picked?.parentId?.let { id -> available.firstOrNull { it.id == id } }
    val searching = query.isNotBlank()
    val shown = if (searching) available.filter { it.name.contains(query.trim(), ignoreCase = true) }
        else if (major != null) available.filter { it.parentId == major.id } else majors
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val rootScroll = rememberLazyGridState()
    val page = CategoryPage(if (searching) "search" else major?.id ?: "root", major, searching, shown)
    val transition = updateTransition(page, label = "category-page")
    val pageEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    fun backToRoot() { majorId = null; query = ""; focus.clearFocus(); keyboard?.hide() }
    BackHandler(enabled = enabled && (major != null || searching)) { backToRoot() }
    fun choose(category: CategoryEntity) { focus.clearFocus(); keyboard?.hide(); onSelect(category) }

    // Size the sheet from its root so drilling down never moves the header.
    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    // Allocate room for four CJK characters and a disclosure arrow without shrinking text.
    val width = LocalConfiguration.current.screenWidthDp - 40
    val cellWidth = with(androidx.compose.ui.platform.LocalDensity.current) { 14.sp.toDp().value * 4 } + 12f
    val columns = ((width + 8) / (cellWidth + 8)).toInt().coerceIn(2, 4)
    val count = majors.size + if (allowCreate) 1 else 0
    val rows = ((count + columns - 1) / columns).coerceIn(3, 5)
    val extra = (if (selectedId != null) 50 else 0) + (if (summary != null || footer != null) 60 else 0)
    val desired = (156 + rows * 94 + extra).dp
    val sheetHeight = if (scale > 1.15f || majors.any { it.name.length > 5 }) screenHeight * .86f else minOf(desired, screenHeight * .86f)
    Column(Modifier.fillMaxWidth().height(sheetHeight).padding(horizontal = 20.dp).padding(top = 8.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 58.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.animation.AnimatedVisibility(visible = major != null || searching,
                enter = fadeIn(tween(if (motion) 160 else 0)), exit = fadeOut(tween(if (motion) 120 else 0))) {
                AppIconButton(enabled = enabled, onClick = { backToRoot() }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "返回大类", tint = accent,
                        modifier = Modifier.size(30.dp))
                }
            }
            Crossfade(targetState = major?.name ?: if (isExpense) "支出分类" else "收入分类",
                animationSpec = tween(if (motion) 160 else 0), modifier = Modifier.weight(1f), label = "category-title") { title ->
                Text(title, fontSize = 23.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold,
                    color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            AppIconButton(enabled = enabled, onClick = onClose) {
                Box(Modifier.size(31.dp).background(field, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Close, "关闭分类选择", tint = subtle, modifier = Modifier.size(19.dp))
                }
            }
        }
        summary?.invoke()
        val searchStyle = MaterialTheme.typography.bodyLarge.copy(color = ink)
        BasicTextField(value = query, onValueChange = { query = it }, enabled = enabled,
            singleLine = true, textStyle = searchStyle, cursorBrush = SolidColor(accent),
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp).heightIn(min = 48.dp),
            decorationBox = { input ->
                Row(Modifier.fillMaxWidth().background(field, RoundedCornerShape(14.dp))
                    .heightIn(min = 44.dp).padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Search, null, tint = subtle, modifier = Modifier.size(21.dp))
                    Box(Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 7.dp)) {
                        if (query.isEmpty()) Text("搜索分类", style = searchStyle, color = subtle)
                        input()
                    }
                    if (query.isNotEmpty()) AppIconButton(onClick = { query = "" }, enabled = enabled) {
                        Icon(Icons.Filled.Close, "清空搜索", tint = subtle, modifier = Modifier.size(18.dp))
                    }
                }
            })
        // A stable viewport keeps the sheet and its save/cancel controls still during drill-down.
        transition.AnimatedContent(
            modifier = Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)),
            contentKey = { it.key },
            transitionSpec = {
                if (!motion) return@AnimatedContent EnterTransition.None togetherWith ExitTransition.None
                val direction = if (targetState.key == "root") -1 else 1
                (slideInHorizontally(tween(300, easing = pageEasing)) { direction * it } +
                    fadeIn(tween(220), initialAlpha = .35f)) togetherWith
                    (slideOutHorizontally(tween(300, easing = pageEasing)) { -direction * it / 3 } +
                        fadeOut(tween(180))) using SizeTransform(clip = true)
            }) { target ->
            // Read the target snapshot so outgoing and incoming grids retain their own categories.
            if (target.searching && target.entries.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("没有找到这个分类", color = subtle)
                }
            } else LazyVerticalGrid(columns = GridCells.Fixed(columns),
                state = if (target.key == "root") rootScroll else rememberLazyGridState(),
                modifier = Modifier.fillMaxSize(), overscrollEffect = null,
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(13.dp),
                contentPadding = PaddingValues(top = 9.dp, bottom = 14.dp)) {
                target.major?.takeUnless { target.searching }?.let { parentCategory ->
                    item(key = "all-${parentCategory.id}") {
                        CategoryCell(parentCategory, "全部${parentCategory.name}", selectedId == parentCategory.id,
                            enabled = enabled && !transition.isRunning, onClick = { choose(parentCategory) })
                    }
                }
                items(target.entries, key = { it.id }) { category ->
                    val children = available.count { it.parentId == category.id }
                    CategoryCell(category, category.name,
                        selectedId == category.id || (!target.searching && target.major == null && parent?.id == category.id),
                        childCount = if (!target.searching && target.major == null) children else 0,
                        parentName = if (target.searching) category.parentId?.let { id -> available.firstOrNull { it.id == id }?.name } else null,
                        enabled = enabled && !transition.isRunning, onClick = {
                            if (!target.searching && target.major == null) {
                                focus.clearFocus(); keyboard?.hide(); majorId = category.id
                            } else choose(category)
                        })
                }
                if (allowCreate) item(key = "create-category") {
                    CategoryCell(null, "自定义", false, enabled = enabled && !transition.isRunning,
                        onClick = { createOpen = true })
                }
            }
        }
        if (picked != null) Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Check, null, tint = accent, modifier = Modifier.size(18.dp))
            Text(listOfNotNull(parent?.name, picked.name).joinToString(" › "), modifier = Modifier.weight(1f)
                .padding(start = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = accent, style = MaterialTheme.typography.bodyMedium)
            if (picked.id.startsWith("cat-u-") && onEditIcon != null) {
                AppTextButton(enabled = enabled, onClick = { editIconOpen = true }) { Text("修改图标") }
            }
        }
        footer?.invoke()
        Spacer(Modifier.height(12.dp))
    }
    if (createOpen) CategoryCreateDialog(major, majors, onCreate,
        onCreated = { createOpen = false; choose(it) }, onDismiss = { createOpen = false })
    if (editIconOpen && picked != null && onEditIcon != null) {
        CategoryIconDialog(picked, onEditIcon, onDismiss = { editIconOpen = false })
    }
}

@Composable
private fun CategoryCell(category: CategoryEntity?, name: String, selected: Boolean,
    childCount: Int = 0, parentName: String? = null, enabled: Boolean, onClick: () -> Unit) {
    val dark = LocalKapiDark.current
    val accent = categoryAccent(dark)
    val neutral = if (dark) Color(0xFFF5F5F7) else Color(0xFF252529)
    val ink = if (selected || category == null) accent else neutral
    val subtle = if (dark) Color(0xFFA5A5AA) else Color(0xFF797980)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp))
        .background(if (selected) accent.copy(alpha = if (dark) .18f else .09f) else Color.Transparent)
        .semantics {
            this.selected = selected
            if (childCount > 0) stateDescription = "含 ${childCount} 个子分类"
        }
        .glassClickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.height(40.dp), contentAlignment = Alignment.Center) {
            if (category == null) Icon(Icons.Filled.Add, null, tint = accent, modifier = Modifier.size(29.dp))
            else CategoryArtwork(category.name, category.icon, size = 40.dp)
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (childCount > 0 && name.length <= 2 && androidx.compose.ui.platform.LocalDensity.current.fontScale < 1.3f)
                Spacer(Modifier.width(12.dp))
            Text(name, color = ink, fontSize = 14.sp, lineHeight = 19.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            if (childCount > 0) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
                tint = if (selected) accent else subtle, modifier = Modifier.size(13.dp))
        }
        if (parentName != null) Text(parentName, color = subtle, fontSize = 11.sp, maxLines = 1)
    }
}

/** Keep the sheet anchored: grid flings must never move/dismiss the surrounding editor.
 * ModalBottomSheet owns IME/navigation insets; the fixed, constrained viewport shrinks for the keyboard.
 * Closing stays explicit (X, scrim or Back) and the grid keeps native scrolling. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CategorySelectionSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetGesturesEnabled = false, dragHandle = null,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp), content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CategoryPickerSheet(categories: List<CategoryEntity>, isExpense: Boolean, selectedId: String?,
    onPick: (CategoryEntity?) -> Unit, onDismiss: () -> Unit,
    onCreate: suspend (String, String?, String?) -> CategoryEntity?) {
    CategorySelectionSheet(onDismiss = onDismiss) {
        CategoryPickerContent(categories, isExpense, selectedId, onSelect = { onPick(it); onDismiss() },
            onCreate = onCreate, onClose = onDismiss)
    }
}

@Composable
private fun EmojiChoices(value: String?, onChange: (String?) -> Unit, enabled: Boolean = true) {
    LazyVerticalGrid(columns = GridCells.Fixed(8), modifier = Modifier.fillMaxWidth().heightIn(max = 132.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(CategoryEmoji.CUSTOM_CHOICES) { emoji ->
            Text(emoji, fontSize = 20.sp, textAlign = TextAlign.Center,
                modifier = Modifier.clip(RoundedCornerShape(10.dp))
                    .background(if (value == emoji) BrandSoft else Color.Transparent)
                    .glassClickable(enabled = enabled) { onChange(if (value == emoji) null else emoji) }
                    .padding(vertical = 6.dp))
        }
    }
}

@Composable
private fun CategoryCreateDialog(parent: CategoryEntity?, majors: List<CategoryEntity>, onCreate: suspend (String, String?, String?) -> CategoryEntity?,
    onCreated: (CategoryEntity) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var icon by rememberSaveable { mutableStateOf<String?>(null) }
    var parentId by rememberSaveable { mutableStateOf(parent?.id) }
    var parentMenu by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    FormDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text("新建分类") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box {
                AppTextButton(enabled = !busy, onClick = { parentMenu = true }) {
                    Text("所属大类：" + (majors.firstOrNull { it.id == parentId }?.name ?: "新建大类"))
                }
                DropdownMenu(expanded = parentMenu, onDismissRequest = { parentMenu = false }) {
                    DropdownMenuItem(text = { Text("新建大类") }, onClick = { parentId = null; parentMenu = false })
                    majors.forEach { major -> DropdownMenuItem(text = { Text(major.name) },
                        onClick = { parentId = major.id; parentMenu = false }) }
                }
            }
            FormField(name, { name = it.take(20); error = null }, enabled = !busy, singleLine = true,
                placeholder = { Text("比如 猫主子") }, modifier = Modifier.fillMaxWidth())
            EmojiChoices(icon, { icon = it }, !busy)
            FormField(icon.orEmpty(), { icon = it.take(8).ifBlank { null } }, enabled = !busy,
                singleLine = true, placeholder = { Text("也可输入任意表情") }, modifier = Modifier.fillMaxWidth())
            error?.let { Text(it, color = ExpenseRed) }
        } }, confirmButton = { DialogConfirmButton(enabled = !busy && name.isNotBlank(), onClick = {
            busy = true
            scope.launch {
                val result = runCatching { onCreate(name.trim(), parentId, icon) }
                busy = false
                result.getOrNull()?.let(onCreated) ?: run { error = "创建失败，请重试" }
            }
        }) { Text(if (busy) "创建中…" else "建并选中") } },
        dismissButton = { DialogDismissButton(enabled = !busy, onClick = onDismiss) { Text("取消") } })
}

@Composable
private fun CategoryIconDialog(category: CategoryEntity, onSave: suspend (String, String?) -> Unit, onDismiss: () -> Unit) {
    var icon by rememberSaveable { mutableStateOf(category.icon) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    FormDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text("分类图标") },
        text = { Column {
            EmojiChoices(icon, { icon = it }, !busy)
            FormField(icon.orEmpty(), { icon = it.take(8).ifBlank { null } }, enabled = !busy,
                singleLine = true, placeholder = { Text("输入任意表情") })
            if (error) Text("保存失败，请重试", color = ExpenseRed)
        } }, confirmButton = { DialogConfirmButton(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                val result = runCatching { onSave(category.id, icon) }
                busy = false
                if (result.isSuccess) onDismiss() else error = true
            }
        }) { Text("保存图标") } }, dismissButton = { DialogDismissButton(enabled = !busy, onClick = onDismiss) { Text("取消") } })
}
