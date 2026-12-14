package kapi.ledger.llm

import android.content.Context
import android.net.Uri
import kapi.core.investment.HoldingScreenshotParser
import kapi.core.llm.LlmConfig
import kapi.core.llm.TransactionDraft
import kapi.core.llm.TransactionExtractor
import kapi.ledger.diagnostics.DiagnosticLog as Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Routing for screenshots deliberately selected by the user, never background captures. */
internal object ScreenshotRecognition {
    data class Bill(val draft: TransactionDraft, val text: String?, val onDevice: Boolean,val foreign:kapi.core.auto.ForeignReceipt.Receipt?=null)

    suspend fun bill(
        context: Context, uri: Uri, config: LlmConfig, client: LlmClient?, hints: List<String>,
        onCloud: (Boolean) -> Unit = {},
        local: suspend () -> OcrRecognizer.BillResult = { OcrRecognizer.recognizeBill(context, uri) },
    ): Bill {
        var text: String? = null
        if (!config.cloudOnlyScreenshots) {
            try {
                val result = local()
                text = result.ocr.rowText().ifBlank { result.ocr.text }
                kapi.core.auto.ForeignReceipt.review(text)?.let {foreign->return Bill(foreign.preview(),text,true,foreign)}
                result.parsed?.best?.takeIf { it.isUsable }?.let { return Bill(it, text, true) }
                Log.i("ScreenshotRecognition", "local bill had no amount; trying configured cloud")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { Log.w("ScreenshotRecognition", "local bill failed: ${e.javaClass.simpleName}") }
        }
        if (!config.isConfigured || client == null) throw LlmFailure.Protocol(
            if (config.cloudOnlyScreenshots) "已开启仅云端识别，请先在设置 → 大模型识别中配置接口地址、模型名和 API Key。"
            else "端侧没能读出金额。配置云端大模型（设置 → 大模型识别）可以处理更复杂的截图。"
        )
        Log.i("ScreenshotRecognition", "bill mode=${if(config.cloudOnlyScreenshots) "cloud-only" else "cloud-fallback"}")
        onCloud(config.cloudOnlyScreenshots)
        val image = withContext(Dispatchers.IO) { ScreenshotLoader.load(context, uri) }
        val response=client.recognizeScreenshot(config, image.base64, image.mimeType, hints)
        val extracted=TransactionExtractor.extract(response)
        val currencyProvided=Regex("\"(?:currency|currency_code|币种)\"\\s*:\\s*\"[^\"\\s][^\"]*\"").containsMatchIn(response)
        val parsed=if(currencyProvided)extracted else extracted.copy(drafts=extracted.drafts.map {it.copy(currency="UNKNOWN")})
        val foreignDraft=parsed.best?.takeIf {it.amountMinor>0 && it.currency!="CNY"}
        if(foreignDraft!=null) {
            val code=foreignDraft.currency.takeIf {it in kapi.core.llm.ForeignMoney.codes}
            val synthetic="交易详情\n"+foreignDraft.merchant.orEmpty()+"\n实付 "+(code ?: "$")+" "+kapi.core.llm.Money.toYuanDisplay(foreignDraft.amountMinor)+"\n当前状态 支付成功\n支付时间 "+java.time.Instant.ofEpochMilli(foreignDraft.occurredAt.takeIf {it>0} ?: System.currentTimeMillis()).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime().toString()
            val foreign=kapi.core.auto.ForeignReceipt.review(synthetic)
            if(foreign!=null)return Bill(foreignDraft.copy(amountMinor=0,currency="CNY"),text,false,foreign)
            throw LlmFailure.Protocol("识别到外币，请核对币种后使用外币换算填写金额")
        }
        val draft = parsed.best?.takeIf { it.isUsable } ?: throw LlmFailure.Protocol(
            "云端没能从这张图里读出金额。" + (parsed.anomalies.firstOrNull()?.let { "（$it）" } ?: "") + "请换一张截图或手动填写。"
        )
        return Bill(draft, text, false)
    }

    suspend fun cloudHoldings(context: Context, uri: Uri, config: LlmConfig, client: LlmClient): List<HoldingScreenshotParser.Candidate> {
        if (!config.isConfigured) throw LlmFailure.Protocol("请先在设置 → 大模型识别中配置接口地址、模型名和 API Key。")
        Log.i("ScreenshotRecognition", "holding mode=${if(config.cloudOnlyScreenshots) "cloud-only" else "explicit-cloud"}")
        val image = withContext(Dispatchers.IO) { ScreenshotLoader.load(context, uri, 2400) }
        return client.recognizeHoldings(config, image.base64, image.mimeType)
    }
}
