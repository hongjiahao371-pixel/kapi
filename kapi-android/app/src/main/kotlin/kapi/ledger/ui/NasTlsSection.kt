package kapi.ledger.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kapi.ledger.container
import kapi.ledger.sync.NasTlsTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.ByteArrayOutputStream

@Composable
internal fun NasTlsSection() {
    val context = LocalContext.current
    val container = context.container
    val source = runCatching { NasTlsTransport.origin(container.tokenStore.baseUrl) }.getOrNull() ?: return
    val visual = kapiVisual()
    var active by remember(source) { mutableStateOf(container.nasTlsTransport.config(source)) }
    var target by remember(source) {
        mutableStateOf(active?.target ?: source.toHttpUrl().newBuilder().scheme("https").port(8789).build().toString().trimEnd('/'))
    }
    var pem by remember(source) { mutableStateOf("") }
    var verified by remember(source) { mutableStateOf(false) }
    var busy by remember(source) { mutableStateOf(false) }
    var message by remember(source) { mutableStateOf<String?>(null) }
    var error by remember(source) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching {
            requireNotNull(context.contentResolver.openInputStream(uri)) { "无法打开证书文件" }.use { input ->
                ByteArrayOutputStream().apply {
                    val buffer = ByteArray(4096)
                    var total = 0
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        require(total <= 65536) { "证书文件过大" }
                        write(buffer, 0, n)
                    }
                }.toByteArray().toString(Charsets.UTF_8)
            }
        }.onSuccess {
            pem = it
            verified = false
            message = null
        }.onFailure {
            error = true
            message = it.message ?: "读取证书失败"
        }
    }
    val cert = remember(pem) { runCatching { NasTlsTransport.certificate(pem) }.getOrNull() }

    KapiPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            KapiSectionHeading("安全传输", if (active != null) "已启用自选证书" else "当前使用 ${source.toHttpUrl().scheme.uppercase()} 连接")
            active?.let { Text(it.target, color = visual.accent, style = MaterialTheme.typography.bodySmall) }
            Text("只为这个 NAS 信任你选择的证书。启用后，校验失败会停止同步，不会退回 HTTP；原有账本身份不变。",
                color = visual.secondary, style = MaterialTheme.typography.bodySmall)
            FormField(target, { target = it }, label = { Text("NAS 的 HTTPS 地址") }, singleLine = true,
                enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            active?.let { saved ->
                val address = target.trim().trimEnd('/')
                if (address != saved.target && address.isNotEmpty()) {
                    Text("仅更换同一台 NAS 的局域网地址。使用原 CA 验证新旧地址，保留个人与家庭账本的同步进度。",
                        color = visual.secondary, style = MaterialTheme.typography.bodySmall)
                    KapiVisualAction(onClick = {
                        busy = true
                        message = null
                        scope.launch {
                            try {
                                active = withContext(Dispatchers.IO) { container.nasTlsTransport.moveEndpoint(saved, address) }
                                error = false
                                message = "HTTPS 地址已更新，可立即同步个人与家庭账本。"
                            } catch (e: Exception) {
                                error = true
                                message = "换址失败，请核对地址、原 CA 和新旧地址证书。"
                            } finally {
                                busy = false
                            }
                        }
                    }, enabled = !busy, modifier = Modifier.fillMaxWidth(), tone = KapiActionTone.Secondary) {
                        Text(if (busy) "校验中…" else "验证并更新 NAS 地址")
                    }
                }
            }
            KapiVisualAction(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !busy,
                modifier = Modifier.fillMaxWidth(), tone = KapiActionTone.Utility) { Text("选择 NAS CA 证书") }
            if (cert != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("证书指纹 SHA-256", color = visual.ink, style = MaterialTheme.typography.titleSmall)
                    Text(NasTlsTransport.fingerprint(cert), color = visual.secondary,
                        style = MaterialTheme.typography.bodySmall)
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(value = verified, enabled = !busy, role = Role.Checkbox,
                                onValueChange = { verified = it }),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = verified, onCheckedChange = null, enabled = !busy)
                        Text("已与 NAS 终端或可信渠道提供的指纹核对一致", Modifier.weight(1f),
                            color = visual.secondary, style = MaterialTheme.typography.bodySmall)
                    }
                }
            } else if (pem.isNotBlank()) {
                Text("请选择有效的 NAS CA 证书（ca.crt），不要选择私钥。",
                    color = ExpenseRed, style = MaterialTheme.typography.bodySmall)
            }
            KapiVisualAction(
                onClick = {
                    busy = true
                    message = null
                    scope.launch {
                        try {
                            val config = NasTlsTransport.Config(source, target.trim().trimEnd('/'), pem)
                            withContext(Dispatchers.IO) {
                                NasTlsTransport.probe(config)
                                container.nasTlsTransport.install(config)
                            }
                            active = config
                            error = false
                            message = "HTTPS 校验通过，后续个人及家庭同步将使用加密连接。"
                        } catch (e: Exception) {
                            error = true
                            message = e.message ?: "HTTPS 未启用，原有连接未更改"
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy && verified && cert != null,
                modifier = Modifier.fillMaxWidth(), tone = KapiActionTone.Secondary,
            ) { Text(if (busy) "校验中…" else "校验并启用 HTTPS") }
            message?.let {
                Text(it, color = if (error) ExpenseRed else visual.secondary, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
    }
}
