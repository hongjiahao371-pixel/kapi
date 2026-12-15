package kapi.ledger.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kapi.ledger.KapiApp
import kapi.ledger.privacy.PrivacyMode
import kapi.ledger.privacy.PrivacyStore
import org.json.JSONObject

/** The same content also builds the public support site's policy and disclosure pages. */
private fun policy(context: Context): JSONObject = context.assets.open("privacy-policy.json").bufferedReader().use {
    JSONObject(it.readText())
}

@Composable private fun PrivacyCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = .86f)) {
        Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun PrivacyWelcomeScreen(onAccept: () -> Unit, onLocalOnly: () -> Unit, onBack: (() -> Unit)? = null) {
    var document by rememberSaveable { mutableStateOf<String?>(null) }
    if (document != null) {
        PrivacyDocumentScreen(document!!) { document = null }
        return
    }
    if (onBack != null) BackHandler { onBack() }
    LiquidBackground(Modifier.fillMaxSize(), dark = LocalKapiDark.current) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            if (onBack != null) PageHeader("隐私选择", onBack)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Surface(shape = RoundedCornerShape(22.dp), color = BrandSoft) {
                    Icon(Icons.Outlined.Lock, null, tint = BrandDeep, modifier = Modifier.padding(18.dp).size(30.dp))
                }
                Text("你的账本，由你掌握", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, color = Ink)
                Text("开始前，先了解归账如何使用数据。", color = InkSoft, style = MaterialTheme.typography.bodyLarge)
                PrivacyCard {
                    Text("本地记账，无需注册", fontWeight = FontWeight.SemiBold)
                    Text("账单保存在本机。不同意隐私政策，也可以手动记账、查看统计、导入导出和备份。", color = InkSoft)
                    HorizontalDivider(color = InkFaint.copy(alpha = .15f))
                    Text("可选能力，分别开启", fontWeight = FontWeight.SemiBold)
                    Text("自动读屏、自动截图和系统卡片需另行开启并取得系统授权。云端 AI 和 NAS 只有在你配置并使用时才连接。", color = InkSoft)
                    Text("文字识别与支付 SDK 的用途、信息范围及调用时机，可在清单中查看。", color = InkSoft)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    AppTextButton(onClick = { document = "隐私政策" }) { Text("隐私政策全文") }
                    AppTextButton(onClick = { document = "第三方 SDK 清单" }) { Text("SDK 清单") }
                }
                Text("运营主体：盘龙区六鹫林新媒体科技工作室（个体工商户）\n政策版本：${PrivacyStore.VERSION}", color = InkSoft,
                    style = MaterialTheme.typography.bodySmall)
            }
            Column(Modifier.fillMaxWidth().background(Paper.copy(alpha = .96f)).navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AppPrimaryButton(onClick = onAccept, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("同意并继续") }
                AppSecondaryButton(onClick = onLocalOnly, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("不同意，仅本地记账") }
            }
        }
    }
}

@Composable
internal fun PrivacySettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val information = remember { policy(context) }
    val app = context.applicationContext as KapiApp
    val mode by app.privacy.mode.collectAsState()
    var document by rememberSaveable { mutableStateOf<String?>(null) }
    var review by rememberSaveable { mutableStateOf(false) }
    var withdraw by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    if (document != null) { PrivacyDocumentScreen(document!!) { document = null }; return }
    if (review) {
        PrivacyWelcomeScreen(onAccept = { app.acceptPrivacy(); review = false },
            onLocalOnly = { app.useLocalOnly(); review = false }, onBack = { review = false })
        return
    }
    BackHandler(onBack = onBack)
    LiquidBackground(Modifier.fillMaxSize(), dark = LocalKapiDark.current) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            PageHeader("隐私与权限", onBack)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = KapiPageMargin, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                PrivacyCard {
                    Text(if (mode == PrivacyMode.ACCEPTED) "已同意隐私政策" else "当前为本地记账模式", style = MaterialTheme.typography.titleMedium)
                    Text(if (mode == PrivacyMode.ACCEPTED) "可选功能仍需单独配置或授权。你可以随时撤回，不会清除账单和已有权益。"
                        else "联网、截图识别和自动读屏已暂停。账单、账户、导入导出和备份仍可在本机使用。", color = InkSoft)
                    Text("政策版本：${PrivacyStore.VERSION}", color = InkSoft, style = MaterialTheme.typography.bodySmall)
                    if (mode != PrivacyMode.ACCEPTED) AppPrimaryButton(onClick = { review = true }, modifier = Modifier.fillMaxWidth()) { Text("阅读并选择授权") }
                }
                PrivacyCard {
                    listOf("隐私政策", "权限使用说明", "第三方 SDK 清单", "数据管理与删除说明").forEach { title ->
                        AppTextButton(onClick = { document = title }, modifier = Modifier.fillMaxWidth()) { Text(title) }
                    }
                }
                PrivacyCard {
                    Text("隐私联系", style = MaterialTheme.typography.titleMedium)
                    Text("盘龙区六鹫林新媒体科技工作室（个体工商户）", color = InkSoft)
                    Text("1981940361@qq.com", color = InkSoft)
                    information.optString("filing_number").takeIf { it.isNotBlank() }?.let { number ->
                        AppTextButton(onClick = {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://beian.miit.gov.cn/"))) }
                        }) { Text("APP 备案号：$number") }
                    }
                    Text("归账不要求注册开发者账号。NAS 和家庭账本中的身份、成员及备份由你自行管理。", color = InkSoft)
                }
                if (mode == PrivacyMode.ACCEPTED) AppSecondaryButton(onClick = { withdraw = true }, modifier = Modifier.fillMaxWidth()) { Text("撤回授权，切换本地模式") }
                error?.let { Text(it, color = ExpenseRed) }
                Spacer(Modifier.navigationBarsPadding().height(16.dp))
            }
        }
    }
    if (withdraw) AlertDialog(onDismissRequest = { withdraw = false }, title = { Text("切换为本地记账？") },
        text = { Text("将停止后续联网、自动读屏、截图识别和系统记账卡片。原账单、草稿、NAS 配置、API Key 和 Pro 权益都会保留。已发送的第三方请求无法撤回。") },
        confirmButton = { AppTextButton(onClick = { runCatching { app.useLocalOnly() }.onFailure { error = it.message }; withdraw = false }) { Text("切换本地模式") } },
        dismissButton = { AppTextButton(onClick = { withdraw = false }) { Text("取消") } })
}

@Composable
private fun PrivacyDocumentScreen(title: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val data = remember { policy(context) }
    BackHandler(onBack = onBack)
    LiquidBackground(Modifier.fillMaxSize(), dark = LocalKapiDark.current) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            PageHeader(title, onBack)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = KapiPageMargin, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("更新及生效日期：${data.getString("version")}", color = InkSoft, style = MaterialTheme.typography.bodySmall)
                when (title) {
                    "权限使用说明" -> {
                        val entries = data.getJSONArray("permissions")
                        for (i in 0 until entries.length()) {
                            val item = entries.getJSONObject(i)
                            PrivacyCard { Text(item.getString("name"), style = MaterialTheme.typography.titleMedium)
                                Text(item.getString("purpose")); Text(item.getString("control"), color = InkSoft) }
                        }
                    }
                    "第三方 SDK 清单" -> {
                        val entries = data.getJSONArray("sdks")
                        for (i in 0 until entries.length()) {
                            val item = entries.getJSONObject(i)
                            PrivacyCard {
                                Text(item.getString("name"), style = MaterialTheme.typography.titleMedium)
                                Text("${item.getString("provider")} · ${item.getString("version")}", color = InkSoft)
                                Text(item.getString("purpose")); Text(item.getString("data"), color = InkSoft)
                                Text(item.getString("timing"), color = InkSoft)
                                AppTextButton(onClick = {
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.getString("url")))) }
                                }) { Text("在浏览器查看服务商说明") }
                            }
                        }
                    }
                    else -> {
                        Text(data.getString("scope"), color = InkSoft)
                        val entries = data.getJSONArray("sections")
                        for (i in 0 until entries.length()) {
                            val item = entries.getJSONObject(i)
                            if (title == "数据管理与删除说明" && !item.getString("title").startsWith("九、")) continue
                            PrivacyCard {
                                Text(item.getString("title"), style = MaterialTheme.typography.titleMedium)
                                val paragraphs = item.getJSONArray("paragraphs")
                                for (j in 0 until paragraphs.length()) Text(paragraphs.getString(j), color = InkSoft)
                            }
                        }
                    }
                }
                Spacer(Modifier.navigationBarsPadding().height(16.dp))
            }
        }
    }
}
