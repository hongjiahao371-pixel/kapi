package kapi.ledger.ui

import kapi.ledger.container
import androidx.compose.runtime.saveable.rememberSaveable

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ImportExport
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Rule
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Sync
import android.provider.Settings
import android.content.Intent
import android.net.Uri
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kapi.ledger.llm.LlmStore
import kapi.ledger.sync.SyncCoordinator
import kapi.ledger.sync.SyncEngine
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kapi.ledger.auto.AutoPermissions
import kapi.ledger.auto.AutoBookStore
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import kapi.ledger.data.LedgerImportExport
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.togetherWith
import androidx.compose.animation.AnimatedContent
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kapi.ledger.BuildConfig

private val STAMP = SimpleDateFormat("M月d日 HH:mm", Locale.getDefault())

/**
 * 设置 · 同步 + 大模型。
 *
 * 配对流程是三步而不是一步：探测 → 配对。合并成一步的话，"NAS 没开机"和
 * "配对码过期了"会共用一条错误文案，而这两件事用户接下来要做的事完全相反。
 */
@Composable
fun SyncSettingsScreen(
    vm: LedgerViewModel,
    onBack: () -> Unit,
    detail: String? = null,
    onOpenDetail: (String) -> Unit = {},
    contentPadding: PaddingValues,
    onOpenLlmSettings: () -> Unit,
    onOpenAccounts: () -> Unit = {},
    onOpenBudget: () -> Unit = {},
    onOpenRules: () -> Unit = {},
    onOpenBackup: () -> Unit = {},
    onOpenAssets: () -> Unit = {},
    onOpenInvestment: () -> Unit = {},
    onOpenReview: () -> Unit = {},
    onOpenRecurring: () -> Unit = {},
    onOpenPrivacy: () -> Unit = {},
    onOpenPro: () -> Unit = {},
    onOpenBooks: () -> Unit = {},
    onOpenAdvanced: () -> Unit = {},
    onOpenNasManagement: () -> Unit = {},
    llmStore: LlmStore? = null,
    autoBookStore: kapi.ledger.auto.AutoBookStore? = null,
    onOpenDrafts: () -> Unit = {},
    transfer: LedgerImportExport? = null,
    deviceId: String = "",
    draftCount: Int = 0,
    // 切换一级页面时保留设置页的滚动位置。
    scrollState: ScrollState = rememberScrollState(),
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val pro by LocalContext.current.container.proStore.status.collectAsStateWithLifecycle()
    val autoPermissions by rememberAutoPermissions()
    val scope = rememberCoroutineScope()
    var showPair by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var llm by remember(llmStore, detail) { mutableStateOf(llmStore?.load()) }
    val pageLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(pageLifecycleOwner, llmStore) {
        val observer=LifecycleEventObserver {_,event->
            if(event==Lifecycle.Event.ON_RESUME) llm=llmStore?.load()
        }
        pageLifecycleOwner.lifecycle.addObserver(observer)
        onDispose {pageLifecycleOwner.lifecycle.removeObserver(observer)}
    }

            LiquidBackground(Modifier.fillMaxSize(), dark = LocalKapiDark.current) {
            Column(Modifier.fillMaxSize()) {
                PageHeader(detail ?: "设置",
                    onBack = if (detail != null) onBack else null,
                    backDescription = "返回设置", modifier = Modifier.statusBarsPadding())
                Column(Modifier.weight(1f).verticalScroll(scrollState)
                    .padding(horizontal = 20.dp).padding(top = 8.dp, bottom = contentPadding.calculateBottomPadding() + 16.dp)) {
                    when (detail) {
                        "自动记账" -> autoBookStore?.let { AutoBookSection(it, onOpenDrafts, draftCount) }
                        "诊断与反馈" -> DiagnosticsSection()
                        "家庭账本" -> FamilySection(vm)
                        "导入与导出" -> transfer?.let { TransferSection(transfer = it, deviceId = deviceId, vm = vm) }
                        "NAS 同步" -> {
                            if(state.isPaired) NasTlsSection()
                            // ---- NAS 同步 ----
                            SettingsCard {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (state.isPaired) BrandSoft else MaterialTheme.colorScheme.surfaceVariant
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = if (state.isPaired) Icons.Filled.Dns else Icons.Filled.CloudOff,
                                            contentDescription = null,
                                            tint = if (state.isPaired) BrandDeep else InkFaint,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text("NAS 同步", style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            text = syncStatusLine(state, busy),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (state.lastError != null) ExpenseRed else InkSoft,
                                        )
                                    }
                                }

                                Spacer(Modifier.height(12.dp))

                                if (state.isPaired) {
                                    AppPrimaryButton(
                                        onClick = {
                                            busy = true
                                            message = null
                                            scope.launch {
                                                message = when (val r = vm.syncNow()) {
                                                    is SyncEngine.SyncResult.Success ->
                                                        "同步完成，上传 ${r.pushed} 条改动，接收 ${r.pulled} 条改动"
                                                    is SyncEngine.SyncResult.Rejected ->
                                                        "${r.count} 项冲突已按 NAS 较新版本合并，请核对"
                                                    is SyncEngine.SyncResult.NotPaired -> "还没配 NAS"
                                                    is SyncEngine.SyncResult.Failed -> r.failure.detail
                                                }
                                                busy = false
                                            }
                                        },
                                        enabled = !busy,
                                        shape = MaterialTheme.shapes.medium,
                                        colors = ButtonDefaults.buttonColors(containerColor = Brand),
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                    ) {
                                        Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(if (busy) "同步中…" else "立即同步")
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    AppSecondaryButton(
                                        onClick = {
                                            vm.disconnect()
                                            message = "已断开。本机的账还在，只是不会再推给 NAS。"
                                        },
                                        enabled = !busy,
                                        shape = MaterialTheme.shapes.medium,
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                    ) { Text("断开连接") }
                                } else {
                                    Text(
                                        "没连 NAS 也能正常记账。连接之后账单会同步到你自己的机器上，" +
                                            "不上传任何云端。",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = InkSoft,
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    AppPrimaryButton(
                                        onClick = { showPair = true },
                                        shape = MaterialTheme.shapes.medium,
                                        colors = ButtonDefaults.buttonColors(containerColor = Brand),
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                    ) { Text("连接 NAS") }
                                }
                            }


                            if (message != null) Text(message!!, color = BrandDeep,
                                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
                        }
                        else -> {
                            SettingsGroup("记账与识别") {
                                if (autoBookStore != null) SettingsEntry(Icons.Outlined.Visibility, "自动记账",
                                    when {
                                        !autoBookStore.accessibilityEnabled -> "已暂停 · 识别与弹窗"
                                        autoPermissions.accessibilityLive -> "已开启 · 识别与弹窗"
                                        else -> "${autoPermissions.label} · 点击检查"
                                    }) { onOpenDetail("自动记账") }
                                if (draftCount > 0) SettingsEntry(Icons.Filled.FactCheck, "待确认账单", "$draftCount 笔待处理", onOpenDrafts)
                                SettingsEntry(Icons.Filled.Rule, "分类规则", "商户归类 · 自定义规则", onOpenRules)
                                SettingsEntry(Icons.Filled.FactCheck, "账单整理与对账", "批量分类 · 查重 · 退款关联", onOpenReview)
                                SettingsEntry(Icons.Filled.Event, "周期账单提醒", "订阅 · 房租 · 还款", onOpenRecurring)
                                SettingsEntry(Icons.Filled.Psychology, "大模型识别", when {
                                    llm?.isConfigured != true -> "未配置 · 可使用本地规则"
                                    llm?.isLocalEndpoint() == true -> "已配置 · 本地端点"
                                    else -> "已配置 · 截图发送到云端端点"
                                }, onOpenLlmSettings)
                            }
                            SettingsGroup("账本与资产") {
                                SettingsEntry(Icons.Filled.Book, "账本管理", "日常 · 旅行 · 装修", onOpenBooks)
                                SettingsEntry(Icons.Filled.AccountBalanceWallet, "账户管理", "现金 · 银行卡 · 支付账户", onOpenAccounts)
                                SettingsEntry(Icons.Filled.Savings, "预算管理", "月预算 · 分类额度", onOpenBudget)
                                SettingsEntry(Icons.Filled.AccountBalanceWallet, "资产与余额", "期初余额 · 资产负债", onOpenAssets)
                                SettingsEntry(Icons.Filled.TrendingUp, "投资持仓", "基金 · 股票 · 每日行情", onOpenInvestment)
                            }
                            SettingsGroup("数据与同步") {
                                if (transfer != null) SettingsEntry(Icons.Filled.ImportExport, "导入与导出", "微信 / 支付宝 · 银行 · 其他账本") { onOpenDetail("导入与导出") }
                                SettingsEntry(Icons.Filled.Backup, "完整备份与恢复", "账单与设置一起备份", onOpenBackup)
                                SettingsEntry(Icons.Filled.Sync, "NAS 同步", syncStatusLine(state, busy)) { onOpenDetail("NAS 同步") }
                                SettingsEntry(Icons.Filled.Book, "家庭账本", "共享家庭开支 · 保留个人账本") { onOpenDetail("家庭账本") }
                                SettingsEntry(Icons.Filled.Dns, "NAS 管理", "快照 · 完整备份 · 电脑面板", onOpenNasManagement)
                            }
                            SettingsGroup("更多功能") {
                                SettingsEntry(Icons.Filled.Lock, "隐私与权限", "隐私政策 · 权限说明 · SDK 清单", onOpenPrivacy)
                                SettingsEntry(Icons.Filled.Assessment, "诊断与反馈", "导出日志 · 记录识别现场") { onOpenDetail("诊断与反馈") }
                                SettingsEntry(Icons.Filled.Assessment, "高级统计与年度报告", "同比环比 · 商户排行 · 年度报告", onOpenAdvanced)
                                SettingsEntry(Icons.Filled.Psychology, "归账 Pro", if (pro.enabled || pro.validUntil > 0) pro.source else "权益 · 购买与恢复", onOpenPro)
                            }
                            Text("版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）", color = InkSoft,
                                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 12.dp, top = 18.dp))
                        }
                    }
                }
            }
            }

    if (showPair) {
        PairDialog(
            busy = busy,
            onDismiss = { if (!busy) showPair = false },
            onSubmit = { url, code ->
                busy = true
                scope.launch {
                    when (val outcome = vm.pair(url, code)) {
                        is SyncCoordinator.PairOutcome.Paired -> {
                            message = "已连接，NAS 上有 ${outcome.rowsOnServer} 笔"
                            showPair = false
                        }
                        is SyncCoordinator.PairOutcome.Failed -> message = outcome.message
                    }
                    busy = false
                }
            },
        )
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, style = MaterialTheme.typography.labelLarge, color = InkSoft,
        modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 8.dp))
    SettingsCard(content = content)
}

/** 分组列表只显示状态和入口；解释与操作进入详情，避免首屏充满按钮。 */
@Composable
private fun SettingsEntry(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val separatorColor = InkFaint.copy(alpha = .12f)
    Row(Modifier.fillMaxWidth().heightIn(min = 58.dp)
        .glassClickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
        .drawBehind {
            val inset = 42.dp.toPx()
            drawLine(separatorColor, androidx.compose.ui.geometry.Offset(inset, size.height),
                androidx.compose.ui.geometry.Offset(size.width, size.height), strokeWidth = .5.dp.toPx())
        }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f)),
            contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = InkSoft, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, color = Ink)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = InkSoft, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(6.dp))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = InkSoft, modifier = Modifier.size(18.dp))
    }
}


private fun syncStatusLine(state: LedgerUiState, busy: Boolean): String = when {
    busy -> "正在同步…"
    !state.isPaired -> "未连接"
    state.lastError != null -> "上次同步失败"
    state.pendingCount > 0 -> "${state.pendingCount} 笔待同步"
    state.lastSyncAt > 0 -> "上次同步 ${formatSyncStamp(state.lastSyncAt)}"
    else -> "已连接，还没有同步过"
}

/** 安静的设置分组容器，不在正文叠加重投影。 */
@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    SettingsPanel(content = content)
}

@Composable
private fun PairDialog(
    busy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (String, String) -> Unit,
) {
    var url by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    // 配对码是 6 位数字。位数对了才能提交，比点了没反应再报错友好得多。
    val codeValid = code.length == 6 && code.all { it.isDigit() }
    val urlValid = url.isNotBlank()

    FormDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
        title = { Text("连接 NAS") },
        text = {
            Column {
                FormField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("服务器地址") },
                    placeholder = { Text("192.168.1.10:8787") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "NAS 容器日志里会打印局域网地址和配对码，直接抄过来。",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkFaint,
                )
                Spacer(Modifier.height(14.dp))
                FormField(
                    value = code,
                    onValueChange = { input -> code = input.filter { it.isDigit() }.take(6) },
                    label = { Text("配对码") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "地址带不带 http:// 都认，端口别漏。",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkFaint,
                )
            }
        },
        confirmButton = {
            DialogConfirmButton(
                onClick = { onSubmit(url, code) },
                enabled = urlValid && codeValid && !busy,
            ) { Text(if (busy) "连接中…" else "连接") }
        },
        dismissButton = {
            DialogDismissButton(onClick = onDismiss, enabled = !busy) { Text("取消", color = InkSoft) }
        },
    )
}

/** 把毫秒时间戳格式化成「9月29日 21:41」。零值显示成横线而不是 1970 年。 */
fun formatSyncStamp(millis: Long): String =
    if (millis <= 0L) "—" else STAMP.format(Date(millis))

/**
 * 导入 / 导出。
 *
 * ## 为什么用 SAF 而不是直接写文件 + FileProvider
 *
 * SAF（`ACTION_CREATE_DOCUMENT` / `ACTION_OPEN_DOCUMENT`）让**系统文件选择器**
 * 替我们问用户存哪、开哪个。三个好处都是硬的：
 *  1. **不要任何存储权限**。`READ_EXTERNAL_STORAGE` 是那种用户一看就警觉、
 *     审核也盯着的权限，而这里完全不需要。
 *  2. 不用自己造 `FileProvider` + `<paths>` + 中间文件再挪过去那一套，
 *     也就没有"临时文件留在 cache 里没清掉"的问题。
 *  3. 用户可以存到微信、网盘、下载目录——"发给自己"这种最常见的需求
 *     直接在选择器里就完成了。
 *
 * ## 三个按钮不是三选一
 *
 * CSV 给**人**看（Excel / Numbers，导出列名是中文、金额带正负号可直接求和）；
 * JSON 给**程序**看（完整保真、能原样导回来）；导入只收 JSON。
 * CSV 往返是有损的——分类名对不上就没了，而且"什么是转账"在文本里没有表示。
 * 所以不提供 CSV 导入：给一个必然半途出错的功能，比不给更糟。
 */
@Composable
private fun TransferSection(
    transfer: LedgerImportExport,
    deviceId: String,
    vm: LedgerViewModel,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingName by rememberSaveable { mutableStateOf("") }
    var pendingRows by rememberSaveable { mutableStateOf(0) }

    // 提示**就地显示**，不往页面顶部的 message 里塞。
    // 顶部那个 message 是给"连接 NAS / 立即同步"用的，渲染在 NAS 卡片下面；
    // 这一张卡在页面最底部，用户点导出时正盯着屏幕下半部分——
    // 提示跑到屏幕外，表现就是"点了没反应，重试三次，然后卸了 App"。
    // 动作的反馈必须出现在动作旁边。
    var note by remember { mutableStateOf<String?>(null) }
    var noteIsError by remember { mutableStateOf(false) }

    fun say(text: String, isError: Boolean = false) {
        note = text
        noteIsError = isError
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val token = pending
        pending = null
        if (token != null) scope.launch {
            if (uri == null) PendingDocumentExport.discard(context, token)
            else {
                busy = true
                runCatching { PendingDocumentExport.write(context, token, uri) }
                    .onSuccess { say("导出 $pendingRows 笔到 $pendingName") }
                    .onFailure { say("导出没成功：${it.message?.take(80) ?: "未知原因"}", isError = true) }
                busy = false
            }
        }
    }

    var importPreview by remember { mutableStateOf<LedgerImportExport.Preview?>(null) }
    fun readImport(uri:android.net.Uri) {
        scope.launch {
            busy=true
            runCatching { withContext(Dispatchers.IO) {
                val bytes=context.contentResolver.openInputStream(uri)?.use { stream ->
                    val out=java.io.ByteArrayOutputStream(); val buffer=ByteArray(8192)
                    while(true) { val n=stream.read(buffer); if(n<0) break; require(out.size()+n<=kapi.core.io.BillFileReader.MAX_BYTES) { "文件超过 20 MB，请分批导入" };out.write(buffer,0,n) };out.toByteArray()
                } ?: error("文件无法读取")
                val name=context.contentResolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)?.use {cursor->
                    if(cursor.moveToFirst()) cursor.getString(0) else null
                }
                transfer.previewFile(bytes).copy(fileName=name)
            } }.onSuccess { importPreview=it;note=null }.onFailure { say("未导入：${it.message}",true) }
            busy=false
        }
    }
    val importLauncher=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if(uri!=null) readImport(uri) }
    val billLauncher=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if(uri!=null) readImport(uri) }
    var historyOpen by remember {mutableStateOf(false)}
    if(historyOpen) FullPageDialog(onDismiss={historyOpen=false}) {ImportHistoryScreen(transfer,deviceId,{historyOpen=false})}
    importPreview?.let { p -> ImportPreviewScreen(p,transfer,deviceId,{ importPreview=null }) { msg -> importPreview=null;say(msg) } }

    // ---- 清空全部账单（危险区，双重确认 + 输入"删除"才能执行）----
    var showPurgeConfirm by remember { mutableStateOf(false) }
    var purgeInput by remember { mutableStateOf("") }
    var purging by remember { mutableStateOf(false) }

    fun purgeAll() {
        purging = true
        scope.launch {
            val n = vm.clearAllBills()
            purging = false
            say("已清空 $n 笔账单（历史账目保留为已删除，可同步到 NAS）", isError = false)
        }
    }

    fun startExport(json: Boolean) {
        scope.launch {
            busy = true
            runCatching {
                when (val r = if (json) transfer.exportJson() else transfer.exportCsv()) {
                    is LedgerImportExport.ExportResult.Empty -> say("还没有账可以导出", isError = true)
                    is LedgerImportExport.ExportResult.Ok -> {
                        pending = PendingDocumentExport.stage(context, r.text)
                        pendingName = r.fileName
                        pendingRows = r.rowCount
                        exportLauncher.launch(r.fileName)
                    }
                }
            }.onFailure { say("导出失败：${it.message}", isError = true) }
            busy = false
        }
    }

    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("导入导出", style = MaterialTheme.typography.titleMedium, color = Ink)
                Text(
                    "账目一直是你自己的。导出来存到哪、发去哪，你说了算",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSoft,
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AppSecondaryButton(
                shape = MaterialTheme.shapes.medium,
                onClick = { startExport(false) },
                enabled = !busy && pending==null,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text("导出 CSV", color = BrandDeep) }

            AppSecondaryButton(
                shape = MaterialTheme.shapes.medium,
                onClick = { startExport(true) },
                enabled = !busy && pending==null,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text("导出 JSON", color = BrandDeep) }
        }

        Spacer(Modifier.height(10.dp))

        AppSecondaryButton(
                shape = MaterialTheme.shapes.medium,
            onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(if (busy) "处理中…" else "从 JSON 文件导入", color = BrandDeep)
        }

        Spacer(Modifier.height(10.dp))

        // 账单导入单独一档，不和 JSON 挤在一行。
        // 它的说明文字长（三行导出步骤），挤在两个等宽按钮里会被压成两行还截断。
        AppSecondaryButton(
            shape = MaterialTheme.shapes.medium,
            onClick = { billLauncher.launch(arrayOf("text/csv", "text/plain", "text/comma-separated-values", "text/tab-separated-values",
                "application/vnd.ms-excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/zip", "application/x-zip-compressed", "application/pdf", "application/json", "application/octet-stream", "*/*")) },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(if (busy) "处理中…" else "智能导入账单", color = BrandDeep)
        }
        Spacer(Modifier.height(10.dp))
        AppSecondaryButton(onClick={historyOpen=true},enabled=!busy,shape=MaterialTheme.shapes.medium,
            modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) {Text("导入历史与撤销",color=BrandDeep)}


        Spacer(Modifier.height(8.dp))
        var showImportHelp by remember { mutableStateOf(false) }
        AppTextButton(onClick = { showImportHelp = !showImportHelp }) {
            Text(if (showImportHelp) "收起导入说明" else "如何导出微信 / 支付宝账单？")
        }
        androidx.compose.animation.AnimatedVisibility(showImportHelp) {
        Text(
            "微信：我 → 服务 → 钱包 → 账单 → 右上「…」→ 常见问题 → 下载账单 → 选「用于个人对账」，" +
                "微信会发到邮箱，解压码也在通知里。\n" +
                "支付宝：电脑浏览器打开 alipay.com 交易记录，下载查询结果。\n" +
                "充值、提现、信用卡还款这类钱在账户间搬家的不算账，会自动跳过并告诉你跳了多少。",
            style = MaterialTheme.typography.bodySmall,
            color = InkFaint,
        )
        }

        Spacer(Modifier.height(10.dp))
        Text(
            "CSV 丢进中文表格能直接求和，JSON 能原样导回来。导入会自动跳过重复的，" +
                "支持微信、支付宝和其他软件的 CSV / TSV / XLS / XLSX。多表会逐张核对；借贷、报销等无法等价迁移的内容会明确提示。先核对收支、账户和分类，再确认写入。",
            style = MaterialTheme.typography.bodySmall,
            color = InkFaint,
        )


    }
    Spacer(Modifier.height(14.dp))
    SettingsCard {
        // ---- 危险区：清空全部账单（2026-10-04 新增）----
        Text("危险区", style = MaterialTheme.typography.labelMedium, color = ExpenseRed)
        Spacer(Modifier.height(6.dp))
        Text(
            "清空全部账单：所有账单标记为已删除（合计与统计立即归零），账户/分类/设置保留。" +
                "删除会同步到 NAS，可在回收站恢复。",
            style = MaterialTheme.typography.bodySmall,
            color = InkSoft,
        )
        Spacer(Modifier.height(8.dp))
        AppSecondaryButton(
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = ExpenseRed),
            onClick = { showPurgeConfirm = true },
            enabled = !busy && !purging,
        ) { Text("清空全部账单", color = ExpenseRed) }

        if (showPurgeConfirm) {
            FormDialog(
                onDismissRequest = { showPurgeConfirm = false; purgeInput = "" },
                title = { Text("清空全部账单？", color = ExpenseRed) },
                text = {
                    Column {
                        Text(
                            "将把所有账单标记为已删除（合计与统计立即归零），账户/分类/设置保留。" +
                                "删除会同步到 NAS，可在回收站恢复。",
                            style = MaterialTheme.typography.bodySmall,
                            color = InkSoft,
                        )
                        Spacer(Modifier.height(12.dp))
                        FormField(
                            shape = MaterialTheme.shapes.medium,
                            value = purgeInput,
                            onValueChange = { purgeInput = it },
                            placeholder = { Text("输入「删除」以确认", color = InkFaint) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
                confirmButton = {
                    DialogConfirmButton(
                        destructive = true, onClick = { showPurgeConfirm = false; purgeAll() },
                        enabled = purgeInput == "删除" && !purging,
                    ) { Text("确认清空", color = ExpenseRed) }
                },
                dismissButton = {
                    DialogDismissButton(onClick = { showPurgeConfirm = false; purgeInput = "" }) {
                        Text("取消", color = InkSoft)
                    }
                },
            )
        }
        // 反馈紧跟在按钮下面。放在卡片最末尾而不是按钮正中间，
        // 是因为出错时（没账可导、格式不对）那句话往往比按钮还长，
        // 挤在按钮中间会把两个等宽按钮挤变形。
        if (note != null) {
            Spacer(Modifier.height(12.dp))
            Surface(
                color = if (noteIsError) ExpenseRed.copy(alpha = 0.12f) else BrandSoft,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    note!!,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (noteIsError) ExpenseRed else BrandDeep,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
    }

    // ---- 版本号：放在页面最末尾，单独一小行
    //
    // 存在的理由是"装的是不是最新包"这个问题必须**一眼能答**。
    // 在 versionCode 写死成 1 的那段时间里，它既证明不了什么、界面上也看不见，
    // 于是每次装完包都要去 dex 里搜特征串才能确认——这一步人做不了，只能靠翻聊天记录。
    // versionCode 现在按天递增（见 app/build.gradle.kts），用户报一个数字过来，
    // 就能直接判断是不是新包，不用再拉 APK 验字节。
    Spacer(Modifier.height(12.dp))
    Text(
        buildString {
            append("版本 ")
            append(BuildConfig.VERSION_NAME)
            append("（")
            append(BuildConfig.VERSION_CODE)
            append("）")
            if (BuildConfig.DEBUG) append(" · 调试版")
        },
        style = MaterialTheme.typography.bodySmall,
        color = InkFaint,
    )
}

/**
 * 自动记账设置。
 *
 * 这一块要解决的核心矛盾：**权限是给系统的高危开关，功能是用户最省事的期待**。
 * 用户看到"无障碍"这三个字的第一反应是"这玩意能替我操作手机"，然后关掉。
 * 所以顺序必须是：先说清"只读屏幕上的文字、识别在本机"，再给开关，最后才说风险。
 *
 * 2026-10-01 起这里只剩一行。原设计是两条通路并排（通知栏 + 无障碍），并特意把
 * 通知栏标成主路、无障碍标成补充——那个判断当时有依据，但两条都删了之后
 * "补充"这个说法就成了自我贬低：它现在是**唯一**的通路，界面上不该这么自称。
 */
@Composable
internal fun AutoBookSection(
    store: kapi.ledger.auto.AutoBookStore,
    onOpenDrafts: () -> Unit,
    pendingCount: Int = 0,
) {
    val context = LocalContext.current
    var a11yOn by remember { mutableStateOf(store.accessibilityEnabled) }
    var preferScreenshot by remember { mutableStateOf(store.preferWalletScreenshot) }

    val perm by rememberAutoPermissions()

    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("自动记账", style = MaterialTheme.typography.titleMedium, color = Ink)
                Text(
                    "识别支付或账单页面，在手机本地完成，不联网、不花额度",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSoft,
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                if (!a11yOn) "已暂停" else perm.label,
                style = MaterialTheme.typography.labelMedium,
                color = if (perm.anythingWorks) Brand else InkFaint,
            )
        }

        Spacer(Modifier.height(20.dp))

        PermRow(
            icon = Icons.Outlined.Visibility,
            title = "读支付页面",
            subtitle = if (!a11yOn) "自动记账已暂停，不会读取支付页面；重新打开后恢复识别" else perm.explain(),
            permission = perm,
            enabled = a11yOn,
            onToggle = { a11yOn = it; store.accessibilityEnabled = it },
            onOpenSettings = { AutoPermissions.openAccessibilitySettings(context) },
        )

        AutoServiceHealthSection(perm, a11yOn)

        Spacer(Modifier.height(12.dp))
        Text("识别方式", style = MaterialTheme.typography.titleSmall, color = Ink)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("优先自动截图", style = MaterialTheme.typography.bodyLarge, color = Ink)
                Text(if (preferScreenshot) "微信、支付宝先截图识别；识别失败再尝试读屏"
                    else "当前优先读屏；读不到时自动截图识别（推荐）",
                    style = MaterialTheme.typography.bodySmall, color = InkSoft)
            }
            Switch(modifier = Modifier.semantics { contentDescription = "优先自动截图开关" }, checked = preferScreenshot, onCheckedChange = {
                preferScreenshot = it
                store.preferWalletScreenshot = it
                kapi.ledger.auto.KapiAccessibilityService.instance?.pauseForLedgerUi()
            }, enabled = android.os.Build.VERSION.SDK_INT >= 30)
        }
        Spacer(Modifier.height(8.dp))
        Text(if (android.os.Build.VERSION.SDK_INT < 30) "自动截图需要 Android 11 或以上；当前设备继续使用读屏。"
            else "微信读不到文字时会自动截图识别，可关闭系统“开关控制”。截图只在内存中处理，不保存到相册、不上传；仅识别支持的支付与账单页面，可能增加耗电。",
            style = MaterialTheme.typography.bodySmall, color = InkSoft)
        Spacer(Modifier.height(12.dp))
        ExpandableHelp("识别范围与隐私") {
        Text(
            "无障碍只读屏幕上的文字，不会点任何按钮、不会滑动屏幕、不会替你在任何 App 里操作。" +
                "微信、支付宝按所选方式识别；自动截图依赖无障碍服务授权，截图不保存、不上传，识别结束即释放。" +
                "淘宝、京东、美团、拼多多读取已付款订单详情。" +
                "浏览页上的商品价格不会作为入账依据。",
            style = MaterialTheme.typography.bodySmall,
            color = InkSoft,
        )
        }

        // A granted-but-disconnected service needs recovery guidance, not another
        // "allow restricted settings" prompt. Keep the system switch distinct.
        if (!perm.anythingWorks) {
            var showPermissionHelp by remember { mutableStateOf(false) }
            AppTextButton(onClick = { showPermissionHelp = !showPermissionHelp }) {
                Text(if (showPermissionHelp) "收起说明" else when (perm.status) {
                    kapi.ledger.auto.AutoPermissionState.Status.DISCONNECTED -> "开关已开，但服务没连上？"
                    kapi.ledger.auto.AutoPermissionState.Status.SYSTEM_PAUSED -> "查看系统暂停说明"
                    kapi.ledger.auto.AutoPermissionState.Status.UNKNOWN -> "查看状态检查说明"
                    else -> "找不到无障碍开关？"
                }, color = Brand)
            }
            androidx.compose.animation.AnimatedVisibility(showPermissionHelp) {
            Text(
                when (perm.status) {
                    kapi.ledger.auto.AutoPermissionState.Status.DISCONNECTED ->
                        "开关已开启与服务已连接是两件事。更新应用或系统回收进程后，服务可能需要重新连接。" +
                            "若持续未连接，请到系统无障碍设置关闭再开启本版本的归账服务。" +
                            "华为用户还可在手机设置中搜索「应用启动管理」，检查归账是否允许后台活动。" +
                            "仍未恢复时请导出诊断日志，无需卸载或清空账本。"
                    kapi.ledger.auto.AutoPermissionState.Status.SYSTEM_PAUSED -> perm.explain()
                    kapi.ledger.auto.AutoPermissionState.Status.UNKNOWN ->
                        "系统状态读取暂未成功，不能据此判断你没有授权。可返回系统无障碍设置核对，" +
                            "再回到归账；仍不一致时请导出诊断日志。"
                    else -> if (perm.otherInstallationEnabled) perm.explain()
                        else "若开关灰色且系统提示受限，请按以下步骤检查：\n\n" + AutoPermissions.SIDELOAD_RESTRICTION
                },
                style = MaterialTheme.typography.bodySmall,
                color = ExpenseRed,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .background(ExpenseRed.copy(alpha = 0.07f))
                    .padding(12.dp),
            )
            }
        }

    }
    Spacer(Modifier.height(14.dp))

        // ---- 弹窗偏好 ----
        //
        // 识别到支付后怎么呈现，二选一（形态对标商汤咔皮记账的「弹窗偏好设置」）：
        // - 顶部简约提醒：**自动入账**，顶部滑下一条轻提示（6 秒自动收起），
        //   底部带"今天已记录 N 次"汇总行。不打断当前页面。
        // - 底部详细确认：占屏 2/3 的确认窗，当场改类目/金额/账户再入账。
        // 两种都需要「显示在其它应用上层」权限；没授权时都静默跳过，
        // 草稿走待确认兜底，什么都不丢。
        val canOverlay = remember { mutableStateOf(Settings.canDrawOverlays(context)) }
        var popupStyle by remember {
            mutableStateOf(
                if (store.overlayConfirmEnabled) store.popupStyle else "off",
            )
        }
        var liveCapability by remember { mutableStateOf(kapi.ledger.auto.ReceiptLiveCompatibility.read(context)) }
        fun refreshSystemLive() {
            liveCapability = kapi.ledger.auto.ReceiptLiveCompatibility.read(context)
        }
        val notificationGrant = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refreshSystemLive() }
        val lifecycleOwner2 = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner2) {
            val obs = LifecycleEventObserver { _, e ->
                if (e == Lifecycle.Event.ON_RESUME) {
                    // 从授权页回来时重读授权状态；授权到手后按当前选择恢复
                    canOverlay.value = Settings.canDrawOverlays(context)
                    popupStyle = if (store.overlayConfirmEnabled) store.popupStyle else "off"
                    refreshSystemLive()
                }
            }
            lifecycleOwner2.lifecycle.addObserver(obs)
            onDispose { lifecycleOwner2.lifecycle.removeObserver(obs) }
        }
        SettingsCard {
            Text("弹窗偏好", style = MaterialTheme.typography.titleMedium, color = Ink)
            Text(
                when {
                    !canOverlay.value -> "需要「显示在其它应用上层」权限，点下方选项去授权"
                    popupStyle == AutoBookStore.POPUP_MINIMAL -> "自动入账，顶部轻提示，不打断当前页面"
                    popupStyle == AutoBookStore.POPUP_CAPSULE -> "先显示待确认胶囊，点击核对后才入账；系统实况展示由手机决定"
                    popupStyle == "off" -> "识别后只进入待确认，不打断当前操作"
                    else -> "每次弹出确认窗，当场改分类或金额再入账"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (canOverlay.value) InkSoft else Brand,
            )
            Spacer(Modifier.height(8.dp))
            PopupStyleOption(
                title = "顶部简约提醒（自动入账）",
                subtitle = "识别后直接记账，屏幕顶部滑下一条提示",
                selected = popupStyle == AutoBookStore.POPUP_MINIMAL,
                needGrant = !canOverlay.value,
            ) {
                if (!canOverlay.value) {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + context.packageName),
                        ),
                    )
                    return@PopupStyleOption
                }
                store.overlayConfirmEnabled = true
                store.popupStyle = AutoBookStore.POPUP_MINIMAL
                popupStyle = AutoBookStore.POPUP_MINIMAL
            }
            Spacer(Modifier.height(6.dp))
            PopupStyleOption(
                title = "底部详细确认（每次弹窗）",
                subtitle = "占屏 2/3 的确认窗，看一眼再入账",
                selected = popupStyle == AutoBookStore.POPUP_DETAILED,
                needGrant = false,
            ) {
                store.overlayConfirmEnabled = true
                store.popupStyle = AutoBookStore.POPUP_DETAILED
                popupStyle = AutoBookStore.POPUP_DETAILED
            }
            Spacer(Modifier.height(6.dp))
            PopupStyleOption(
                title = "实况胶囊（试验）",
                subtitle = "支持时显示系统实况；否则显示顶部小胶囊，确认后才记录",
                selected = popupStyle == AutoBookStore.POPUP_CAPSULE,
                needGrant = !canOverlay.value,
            ) {
                if (!canOverlay.value) {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + context.packageName)))
                    return@PopupStyleOption
                }
                store.overlayConfirmEnabled = true
                store.popupStyle = AutoBookStore.POPUP_CAPSULE
                popupStyle = AutoBookStore.POPUP_CAPSULE
                if (android.os.Build.VERSION.SDK_INT >= 33 &&
                    androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                    notificationGrant.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
            if (popupStyle == AutoBookStore.POPUP_CAPSULE) {
                Text(liveCapability.explanation(), style = MaterialTheme.typography.bodySmall,
                    color = if (liveCapability.notificationsEnabled && liveCapability.promotionAllowed) InkSoft else Brand)
                AppTextButton(onClick = {
                    if (!kapi.ledger.auto.ReceiptLiveCompatibility.openSettings(context))
                        android.widget.Toast.makeText(context, "请到系统设置查看归账的通知权限", android.widget.Toast.LENGTH_SHORT).show()
                }) { Text(if (liveCapability.notificationsEnabled && liveCapability.promotionAllowed) "系统实况显示设置" else "开启通知和系统实况") }
            }
            Spacer(Modifier.height(6.dp))
            PopupStyleOption(
                title = "不弹窗（只进待确认）",
                subtitle = "识别后安静地放进待确认页，想起来再处理",
                selected = popupStyle == "off",
                needGrant = false,
            ) {
                store.overlayConfirmEnabled = false
                popupStyle = "off"
            }
        }

        Spacer(Modifier.height(14.dp))
        SettingsCard {
        SettingsEntry(Icons.Filled.FactCheck, "去看待确认",
            if (pendingCount > 0) "$pendingCount 笔待处理" else "查看识别后待确认的账单", onOpenDrafts)
        }
}

@Composable
private fun PopupStyleOption(
    title: String,
    subtitle: String,
    selected: Boolean,
    needGrant: Boolean,
    onClick: () -> Unit,
) {
    SettingsChoiceRow(title, subtitle, selected, onClick) {
        if (needGrant) Text("去授权", style = MaterialTheme.typography.labelMedium, color = Brand)
    }
}

@Composable
private fun PermRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    permission: kapi.ledger.auto.AutoPermissionState,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val granted = permission.accessibilityGranted
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(if (granted) BrandSoft else MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon, null,
                tint = if (granted) BrandDeep else InkFaint,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = Ink)
                Spacer(Modifier.width(6.dp))
                Text(
                    if (!enabled) "已暂停" else permission.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (granted) Brand else ExpenseRed,
                )
            }
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = InkSoft,
                maxLines = 3,
            )
        }
        Spacer(Modifier.width(8.dp))
        // 开关的状态必须取 `enabled && granted`，不能只取 enabled。
        // 这两个是不同的东西：enabled 是 App 内的开关（默认开），granted 是系统
        // 权限。只看 enabled 的话，系统权限没给的用户会看到一个亮着的开关，旁边
        // 却写着"未开"——而且点了它也确实什么都不会发生。
        //
        // 同理，打开时如果权限还没给，不去把 enabled 置 true（那只是让开关好看），
        // 直接把人送去系统设置：那才是唯一能真正改变结果的动作。
        Switch(
            checked = enabled && granted,
            onCheckedChange = { want ->
                if (want && !granted) onOpenSettings() else onToggle(want)
            },
        )
    }
    if (!permission.accessibilityLive) {
        Spacer(Modifier.height(4.dp))
        Text(
            if (granted) "检查系统服务连接 →" else "查看系统无障碍设置 →",
            style = MaterialTheme.typography.labelMedium,
            color = Brand,
            modifier = Modifier
                .padding(start = 47.dp)
                .glassClickable { onOpenSettings() },
        )
    }
}
