package kapi.ledger.ui

import kapi.ledger.diagnostics.DiagnosticLog as Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import kapi.core.llm.LlmConfig
import kapi.ledger.llm.LlmClient
import kapi.ledger.llm.LlmFailure
import kapi.ledger.llm.LlmStore
import kotlinx.coroutines.launch

/**
 * 常见端点预设。
 *
 * 只给 baseUrl 和模型名两个占位——**不预置任何 API Key**，这是 BYOK 的定义。
 * 预置第三方 key 看着省事，但意味着发布这个包的人替你付钱，且所有人共用一把
 * key 被风控ban；更糟的是用户会以为那是安全的。
 */
private data class Preset(
    val label: String,
    val baseUrl: String,
    val model: String,
    val visionModel: String,
    val hint: String,
)

private val PRESETS = listOf(
    Preset("DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat", "", "便宜，但不支持图片"),
    Preset("硅基流动", "https://api.siliconflow.cn/v1", "Qwen/Qwen2.5-7B-Instruct", "Qwen/Qwen2.5-VL-7B-Instruct", "有多个开源模型可选"),
    Preset("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini", "gpt-4o-mini", "认图"),
    Preset("Ollama 本机", "http://127.0.0.1:11434/v1", "qwen2.5:7b", "qwen2.5vl:7b", "数据完全不出户"),
    Preset("LM Studio 本机", "http://127.0.0.1:1234/v1", "local-model", "", "数据完全不出户"),
)

/** 探测结果。三态而不是布尔：能分清"能连上"和"能认图"是两回事。 */
private sealed interface ProbeState {
    data object Idle : ProbeState
    data object Busy : ProbeState
    data class Ok(val reply: String) : ProbeState
    data class Err(val detail: String) : ProbeState
}

@Composable
fun LlmSettingsScreen(
    store: LlmStore,
    client: LlmClient,
    onDone: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val saved = remember { store.load() }

    var baseUrl by remember { mutableStateOf(saved.baseUrl) }
    var apiKey by remember { mutableStateOf(saved.apiKey) }
    var model by remember { mutableStateOf(saved.model) }
    var cloudOnly by remember { mutableStateOf(saved.cloudOnlyScreenshots) }
    var revealKey by remember { mutableStateOf(false) }
    var probe by remember { mutableStateOf<ProbeState>(ProbeState.Idle) }

    val draft = saved.copy(baseUrl = baseUrl, apiKey = apiKey, model = model, cloudOnlyScreenshots = cloudOnly)
    // 三态而不是两态。没配置 ≠ 本地端点：LlmConfig.isLocalEndpoint() 在空地址上
    // 返回 false，空配置要是直接走「非本机」分支，一个 key 都没填的新用户
    // 就会看到红色的"截图会发到这个地址"告警——他压根没填地址。
    val isConfigured = draft.isConfigured
    val isLocal = isConfigured && draft.isLocalEndpoint()
    val isPlaintextCloud = isConfigured && !isLocal && baseUrl.trim().startsWith("http://")

    fun persist() = store.save(draft)

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        PageHeader("大模型识别", onDone)

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = KapiPageMargin).padding(top = 8.dp, bottom = 16.dp)
        ) {
            // ---- 数据去向：这页最重要的一块 ----
            //
            // 这个 App 卖的是"数据只在我自己的机器上"。这句话在账单上是真的
            // （账单只走 NAS），但**截图会不会出户取决于用户填的端点**。
            // 不说清楚，用户填完云端 key 还以为全程离线——那就是骗人。
            DataFlowCard(isLocal = isLocal, isPlaintextCloud = isPlaintextCloud, configured = isConfigured)

            Spacer(Modifier.height(16.dp))

            // ---- 预设 ----
            SectionLabel("常见端点")
            PRESETS.forEach { p ->
                val active = baseUrl.trim() == p.baseUrl
                PresetRow(
                    preset = p,
                    selected = active,
                    onClick = {
                        baseUrl = p.baseUrl
                        if (model.isBlank() || PRESETS.any { it.model == model || it.visionModel == model }) {
                            model = p.visionModel.ifBlank { p.model }
                        }
                        probe = ProbeState.Idle
                    },
                )
            }

            Spacer(Modifier.height(18.dp))
            SectionLabel("自己填")
            LlmField(
                value = baseUrl,
                onChange = { baseUrl = it; probe = ProbeState.Idle },
                label = "接口地址",
                placeholder = "https://api.deepseek.com/v1",
            )
            Spacer(Modifier.height(10.dp))
            LlmField(
                value = model,
                onChange = { model = it; probe = ProbeState.Idle },
                label = "模型名",
                placeholder = "服务商提供的视觉模型名称",
            )
            Spacer(Modifier.height(10.dp))
            LlmField(
                value = apiKey,
                onChange = { apiKey = it; probe = ProbeState.Idle },
                label = "API Key",
                placeholder = "本机端点可以留空",
                visual = if (revealKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailing = {
                    Text(
                        if (revealKey) "隐藏" else "显示",
                        style = MaterialTheme.typography.bodySmall,
                        color = Brand,
                        modifier = Modifier.clickable { revealKey = !revealKey },
                    )
                },
            )

            Spacer(Modifier.height(14.dp))
            Text("只需填写接口地址、模型名和 API Key。支持 OpenAI 兼容接口、Responses、Claude Messages 和 Gemini generateContent；请使用支持图片的模型。",
                style = MaterialTheme.typography.bodySmall, color = InkSoft)
            Text("可填服务商的 API 基础地址或完整识图接口；特殊签名、额外请求头等接口暂不支持。保存后点击‘测试识图’确认。",
                style = MaterialTheme.typography.bodySmall, color = InkFaint)

            Spacer(Modifier.height(16.dp))
            SettingsPanel(spacing = 10.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("仅使用云端模型识别", style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f))
                    Switch(checked = cloudOnly, onCheckedChange = { cloudOnly = it },
                        modifier = Modifier.semantics { contentDescription = "仅使用云端模型识别开关" })
                }
                Text(if (cloudOnly) "账单和持仓截图直接发送到上方配置的 AI 接口，跳过端侧 OCR。需要网络，调用可能产生费用；失败会提示原因，结果仍需核对后保存。"
                    else "账单截图先在本机识别，读不出金额时使用已配置的云端接口；持仓截图可在核对时手动选择云端。",
                    style = MaterialTheme.typography.bodySmall, color = InkSoft)
                Text("点击下方“保存”后生效。自动读屏记账和文件导入使用各自的识别设置。",
                    style = MaterialTheme.typography.bodySmall, color = InkFaint)
            }

            // ---- 探测 ----
            Spacer(Modifier.height(18.dp))
            when (val p = probe) {
                is ProbeState.Ok -> ProbeBanner(true, p.reply)
                is ProbeState.Err -> ProbeBanner(false, p.detail)
                else -> Unit
            }
            if (probe is ProbeState.Ok || probe is ProbeState.Err) Spacer(Modifier.height(10.dp))

            AppSecondaryButton(
                onClick = {
                    persist()
                    probe = ProbeState.Busy
                    scope.launch {
                        probe = try {
                            ProbeState.Ok("文字连接通过：${client.ping(draft).take(40)}；可继续测试识图")
                        } catch (e: LlmFailure) {
                            // 保留接口返回的具体失败原因。
                            Log.e("LlmSettings", "ping failed: ${e.javaClass.name}", e)
                            ProbeState.Err(e.detail)
                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            Log.e("LlmSettings", "ping failed: ${e.javaClass.name}", e)
                            ProbeState.Err("出错了：${e.javaClass.simpleName}")
                        }
                    }
                },
                enabled = draft.isConfigured && probe !is ProbeState.Busy,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text(if (probe is ProbeState.Busy) "测试中…" else "测试连接") }

            Spacer(Modifier.height(8.dp))
            AppSecondaryButton(
                onClick = {
                    persist()
                    probe = ProbeState.Busy
                    scope.launch {
                        probe = try { ProbeState.Ok(client.probeVision(draft)) }
                        catch (e: LlmFailure) { ProbeState.Err(e.detail) }
                        catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            ProbeState.Err("识图测试失败：${e.javaClass.simpleName}")
                        }
                    }
                },
                enabled = draft.isConfigured && probe !is ProbeState.Busy,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("测试识图") }
            Text("仅发送生成的测试图，不读取你的截图或账本；会消耗少量接口额度。",
                style = MaterialTheme.typography.bodySmall, color = InkFaint)

            Spacer(Modifier.height(10.dp))
            AppPrimaryButton(
                onClick = { persist(); onDone() },
                enabled = draft.isConfigured,
                shape = MaterialTheme.shapes.medium,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (draft.isConfigured) Brand else InkFaint.copy(alpha = 0.30f),
                ),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("保存") }

            if (saved.isConfigured) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "清空",
                    style = MaterialTheme.typography.bodyMedium,
                    color = ExpenseRed,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .clickable { store.clear(); onDone() }
                        .padding(12.dp),
                )
            }

            Spacer(Modifier.height(10.dp))
            Text(
                if (store.isEncryptedAtRest()) {
                    "API Key 存在系统加密存储里，不出现在任何日志中。"
                } else {
                    "注意：这台设备拿不到系统密钥库，API Key 目前是明文保存的。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = InkFaint,
            )
            Spacer(Modifier.height(32.dp))
        }
    }
}

// ---------------------------------------------------------------------------

@Composable
private fun DataFlowCard(isLocal: Boolean, isPlaintextCloud: Boolean, configured: Boolean) {
    val accent = when {
        !configured -> InkFaint
        isPlaintextCloud -> ExpenseRed
        isLocal -> Brand
        else -> ExpenseRed
    }
    val icon = when {
        !configured -> Icons.Filled.Lock
        isLocal -> Icons.Filled.Lock
        else -> Icons.Filled.Public
    }
    val title = when {
        !configured -> "还没配置"
        isLocal -> "端点在你自己机器上"
        else -> "端点在云端"
    }
    val body = when {
        !configured -> "端侧截图识别无需配置，也不联网。填写云端服务后可测试识图，识别困难时使用云端。"
        isLocal -> "截图不经过任何第三方。你在 NAS 上跑的模型就是你的模型。"
        isPlaintextCloud ->
            "账单仍然只同步到你的 NAS，但**截图会发到这个地址**，" +
                "而且用的是明文 http——API Key 会以明文过网络。换 https，或者指向本机端点。"
        else ->
            "账单仍然只同步到你的 NAS，但**截图会发到这个地址**。" +
                "介意的话，可以在 NAS 上跑一个本地端点填进来。"
    }

    SettingsPanel(spacing = 10.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = accent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, color = Ink)
        }
        Text(body.replace("**", ""), style = MaterialTheme.typography.bodySmall, color = InkSoft)
    }
}

@Composable
private fun PresetRow(preset: Preset, selected: Boolean, onClick: () -> Unit) {
    Box(Modifier.padding(bottom = 8.dp)) {
        SettingsChoiceRow(preset.label, preset.hint, selected, onClick)
    }
}

@Composable
private fun ProbeBanner(ok: Boolean, text: String) {
    val accent = if (ok) Brand else ExpenseRed
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(accent.copy(alpha = 0.10f))
            .padding(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            if (ok) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(17.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = accent)
    }
}

@Composable
private fun LlmField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    placeholder: String,
    visual: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
) {
    FormField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        singleLine = true,
        visualTransformation = visual,
        trailingIcon = trailing,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = InkFaint,
        modifier = Modifier.padding(bottom = 8.dp),
    )
}
