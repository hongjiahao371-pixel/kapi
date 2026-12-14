package kapi.ledger.llm

import kapi.ledger.diagnostics.DiagnosticLog as Log
import kapi.core.llm.LlmConfig
import kapi.core.llm.VisionApi
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 调用任意 OpenAI 兼容端点。
 *
 * 和 [kapi.ledger.sync.SyncClient] 同一套纪律：
 *  - **全部方法是 suspend**，内部 `enqueue`。调用方忘记切线程也不会炸。
 *    踩过 `NetworkOnMainThreadException` —— `rememberCoroutineScope()` 绑的是主线程，
 *    而 `scope.launch { client.xxx() }` 一调一个准。
 *  - **每层错误都同时给 [LlmFailure.detail] 和 [Exception]`**。只放 data class 字段的话
 *    `Throwable.message` 是 null，界面上就只剩"识别失败"四个字。
 *  - **绝不把 API Key 写进日志或异常消息。**
 */
sealed class LlmFailure : Exception() {
    abstract val detail: String
    override val message: String get() = detail

    /** 地址不对 / 网络不通。 */
    data class Unreachable(override val detail: String) : LlmFailure()

    /** Key 错、余额不足、被限流。区别对待，因为用户该做的事完全不同。 */
    data class Auth(override val detail: String) : LlmFailure()

    /** 连上了但模型不认识这个请求——多半是 baseUrl 少了 /v1，或者模型不支持图片。 */
    data class Unsupported(override val detail: String) : LlmFailure()

    /** 端点返回了我们读不懂的东西。 */
    data class Protocol(override val detail: String) : LlmFailure()

    /** 超时。 */
    data class Timeout(override val detail: String) : LlmFailure()
}

class LlmClient(
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
    private val http: OkHttpClient = OkHttpClient.Builder().addInterceptor(kapi.ledger.privacy.PrivacyAccess.interceptor)
        .connectTimeout(10, TimeUnit.SECONDS)
        // 大模型看图动辄十几秒，读取超时必须给得比同步宽松得多，否则正常识别会被
        // 自己的超时打断，而用户看到的只是"失败"。
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .callTimeout(100, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
) {
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    /**
     * 让模型看一眼图，吐出记账草稿。
     *
     * 返回**模型回复的原始文本**，解析交给 `TransactionExtractor`——它才是那个
     * "永不抛异常"的地方。这里不解析，解析失败就不该连累整个请求。
     */
    suspend fun recognizeScreenshot(
        config: LlmConfig,
        imageBase64: String,
        mimeType: String,
        categoryHints: List<String>,
    ): String {
        if (!config.isConfigured) {
            throw LlmFailure.Unreachable("还没填写云端识别配置，请到设置填写接口地址和模型名。")
        }
        return execute(config, SYSTEM_PROMPT, userPrompt(categoryHints), imageBase64, mimeType, 4000)
    }

    suspend fun recognizeReverseRepos(config:LlmConfig,imageBase64:String,mimeType:String):List<kapi.core.investment.ReverseRepoParser.Candidate> {
        require(config.isConfigured) {"请先配置云端接口地址、模型和 API Key"}
        return kapi.core.investment.ReverseRepoVision.parse(execute(config,"仅返回可核对的人民币逆回购JSON。",kapi.core.investment.ReverseRepoVision.PROMPT,imageBase64,mimeType,6000))
    }
    suspend fun recognizeHoldings(config:LlmConfig,imageBase64:String,mimeType:String):List<kapi.core.investment.HoldingScreenshotParser.Candidate> {
        if(!config.isConfigured) throw LlmFailure.Unreachable("请先配置云端接口地址、模型和 API Key")
        val raw=execute(config,kapi.core.investment.HoldingVision.SYSTEM,kapi.core.investment.HoldingVision.PROMPT,imageBase64,mimeType,6000)
        return try {kapi.core.investment.HoldingVision.parse(raw)} catch(e:Exception) {
            throw LlmFailure.Protocol("云端没有返回可核对的人民币基金字段，当前结果已保留。请重新选择截图或更换识图模型。")
        }
    }

    /** Optional import advice uses the same text protocols/configuration as ping. */
    suspend fun analyzeImport(config:LlmConfig,batch:kapi.core.io.AiImportAnalysis.Batch):List<kapi.core.io.AiImportAnalysis.Suggestion> {
        if(!config.isConfigured) throw LlmFailure.Unreachable("请先配置 AI 接口地址和模型名")
        val raw=execute(config,kapi.core.io.AiImportAnalysis.SYSTEM,kapi.core.io.AiImportAnalysis.prompt(batch),null,"image/jpeg",6000)
        return try {kapi.core.io.AiImportAnalysis.parse(raw,batch)} catch(_:Exception) {
            throw LlmFailure.Protocol("AI 分类建议格式无效或与账单不符。本地识别结果已保留，可重试或继续本地导入。")
        }
    }

    suspend fun analyzeImportFields(config:LlmConfig,table:kapi.core.io.SmartBillParser.Table):Map<kapi.core.io.SmartBillParser.Field,Int> {
        val raw=execute(config,kapi.core.io.ImportFieldAI.SYSTEM,kapi.core.io.ImportFieldAI.prompt(table),null,"image/jpeg",2000)
        return kapi.core.io.ImportFieldAI.parse(raw,table)
    }

    /** Text reachability is separate from the image capability test. */
    suspend fun ping(config: LlmConfig): String {
        if (!config.isConfigured) throw LlmFailure.Unreachable("接口地址和模型名都要填")
        return execute(config, "", "Reply with pong", null, "image/jpeg", 128)
    }

    /** 用本机生成的测试账单验证图片通路，不读取用户相册或账本。 */
    suspend fun probeVision(config: LlmConfig): String {
        val encoded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val bitmap = android.graphics.Bitmap.createBitmap(720, 900, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                val canvas = android.graphics.Canvas(bitmap)
                canvas.drawColor(android.graphics.Color.WHITE)
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.BLACK; textSize = 48f
                }
                listOf("TEST STORE", "Payment successful", "Paid CNY 12.34", "2026-10-10 12:30:00")
                    .forEachIndexed { index, line -> canvas.drawText(line, 40f, 100f + index * 140f, paint) }
                java.io.ByteArrayOutputStream().use { out ->
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, out)
                    android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
                }
            } finally { bitmap.recycle() }
        }
        val raw = recognizeScreenshot(config, encoded, "image/jpeg", emptyList())
        val draft = kapi.core.llm.TransactionExtractor.extract(raw).best
        if (draft?.amountMinor != 1234L || draft.direction != kapi.core.llm.Direction.EXPENSE) {
            throw LlmFailure.Protocol("接口已返回，但未正确读出测试图的支出 ¥12.34。请检查模型是否支持图片，或更换模型。")
        }
        return "识图通过：读出测试账单支出 ¥12.34"
    }

    // -----------------------------------------------------------------------

    private fun userPrompt(hints: List<String>): String = buildString {
        append("这是一张账单或支付截图。请提取出金额、收支方向、商户、分类和备注。\n")
        if (hints.isNotEmpty()) {
            append("如果判断分类，请优先从这些已有分类里选最接近的一个：")
            append(hints.joinToString("、"))
            append("。\n")
        }
        append("只输出 JSON，不要任何解释文字。")
    }

    private data class HttpReply(val status: Int, val text: String)

    private suspend fun execute(config: LlmConfig, system: String, prompt: String,
                                image: String?, mime: String, maxTokens: Int): String {
        fun wire(completionTokens: Boolean = false) = try {
            VisionApi.request(config, system, prompt, image, mime, maxTokens, completionTokens)
        } catch (_: Exception) { throw LlmFailure.Unsupported("接口地址格式不正确。请填写服务商的 API 基础地址或完整接口地址，模型名需单独填写。") }
        val initial = wire()
        var reply = post(config, initial)
        if (VisionApi.needsCompletionTokens(reply.status, reply.text, initial.endpoint.protocol)) {
            reply = post(config, wire(completionTokens = true))
        }
        Log.i(TAG, "云端接口 protocol=${initial.endpoint.protocol} HTTP=${reply.status}，返回字符数=${reply.text.length}")
        val safe = scrub(reply.text, config.apiKey).take(200)
        when (reply.status) {
            401, 403 -> throw LlmFailure.Auth("Key 或模型权限被拒绝（HTTP ${reply.status}）。检查 Key、服务地区、模型权限及账户状态。")
            404 -> throw LlmFailure.Unsupported("接口或模型不存在（HTTP 404）。检查服务商的 API 接入地址与模型名。")
            429 -> throw LlmFailure.Protocol("接口额度不足或被限流（HTTP 429），请检查额度或稍后重试。")
            400, 422 -> throw LlmFailure.Unsupported("接口拒绝请求（HTTP ${reply.status}）。请检查模型能力、参数及接口格式。服务端：$safe")
            in 300..399 -> throw LlmFailure.Unsupported("接口发生重定向（HTTP ${reply.status}）。请填写最终 API 地址后重试。")
        }
        if (reply.status !in 200..299) throw LlmFailure.Protocol("服务端返回 ${reply.status}：$safe")
        return VisionApi.readContent(reply.text, initial.endpoint.protocol)?.let { scrub(it, config.apiKey) }
            ?: throw LlmFailure.Protocol("回复里没有可读的识别结果（可能被拦截或输出被截断），请检查模型配置。")
    }

    private suspend fun post(config: LlmConfig, wire: VisionApi.WireRequest): HttpReply {
        val request = try {
            Request.Builder().url(wire.endpoint.url)
                .post(wire.body.toString().toRequestBody(JSON_MEDIA))
                .apply { wire.headers.forEach { (name, value) -> header(name, value) } }.build()
        } catch (_: Exception) { throw LlmFailure.Unsupported("接口地址或 API Key 格式不正确，请检查是否包含换行等多余字符。") }
        return suspendCancellableCoroutine { cont ->
            val call = http.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            fun fail(e: IOException) {
                if (!cont.isActive) return
                val timeout = e is java.io.InterruptedIOException
                val failure = if (timeout) LlmFailure.Timeout("模型响应超时，请稍后重试或换一个更快的模型。")
                else LlmFailure.Unreachable("连不上 ${safeHost(config.baseUrl)} 或回复中断。请检查网络和接口地址。（${e.javaClass.simpleName}）")
                // No exception stack: network exception messages may include URL query credentials.
                Log.e(TAG, "request failed: ${e.javaClass.simpleName}")
                cont.resumeWithException(failure)
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = fail(e)
                override fun onResponse(call: Call, response: Response) {
                    if (!cont.isActive) { response.close(); return }
                    try {
                        response.use { r ->
                            val body = r.body
                            val source = body?.source()
                            val limit = 2L * 1024 * 1024
                            if ((body?.contentLength() ?: 0) > limit || source?.request(limit + 1) == true) {
                                if (cont.isActive) cont.resumeWithException(LlmFailure.Protocol("接口回复过大，请检查是否填写了正确的模型接口。"))
                            } else {
                                val text = source?.readUtf8().orEmpty()
                                if (cont.isActive) cont.resume(HttpReply(r.code, text))
                            }
                        }
                    } catch (e: IOException) { fail(e) }
                }
            })
        }
    }

    /** 只留主机名。异常和日志里出现完整 URL 就可能带出内网结构，key 更不能出现。 */
    private fun safeHost(baseUrl: String): String = runCatching {
        java.net.URI(baseUrl).host
    }.getOrNull() ?: "该地址"

    /** 万一服务端把 key 回显在错误里，抹掉再往上抛。 */
    private fun scrub(text: String, apiKey: String): String =
        if (apiKey.isBlank()) text else text.replace(apiKey.trim(), "***")

    private companion object {
        const val TAG = "LlmClient"
    }
}

private val SYSTEM_PROMPT = """
你是一个记账助手。用户会给你一张账单、支付记录或交易流水的截图，你要把它提取成结构化数据。

严格要求：
1. 只输出一个 JSON 对象，不要 markdown 围栏，不要任何解释文字。
2. 金额字段 amount 用原币主单位的数字，不要带货币符号、千分位或正负号。必须提供 currency（ISO 币种，如 CNY、USD、HKD、JPY）；只有 ¥/￥ 或 $ 而没有明确币种文字时，currency 必须用 UNKNOWN，不能按手机地区猜；₩/￦为KRW，฿为THB，円为JPY。币种不明用 UNKNOWN。若同时有人民币实际扣款和外币标价，amount/currency 使用人民币实际扣款/CNY，不自行换汇。
3. direction 只能是 EXPENSE 或 INCOME 两个值，用英文大写。
4. 拿不准的字段就省略，不要编。宁可少给字段，也不要给错的。
5. confidence 是 0 到 1 之间的小数，表示你对这一笔的把握程度。金额看不清就给 0.2 以下。

输出格式：
{"amount": 23.50, "direction": "EXPENSE", "merchant": "星巴克", "category": "餐饮", "note": "拿铁", "occurred_at": "2026-09-29T15:30:00", "confidence": 0.9}
""".trimIndent()
