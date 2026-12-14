package kapi.ledger.investment

import kapi.core.investment.ExchangeInstrumentMatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Queries only a public security name/code; no image, account, shares or amounts are sent. */
object ExchangeInstrumentRepository {
    private val http=OkHttpClient.Builder().addInterceptor(kapi.ledger.privacy.PrivacyAccess.interceptor).callTimeout(12,TimeUnit.SECONDS).build()
    private val cache=java.util.concurrent.ConcurrentHashMap<String,List<ExchangeInstrumentMatcher.Entry>>()
    suspend fun match(name:String,code:String?)=withContext(Dispatchers.IO) {
        val query=code?.takeIf {it.matches(Regex("\\d{6}"))} ?: ExchangeInstrumentMatcher.normalized(name)
        require(query.length in 2..100) {"请补充证券名称或六位代码"}
        fun fetch(term:String):List<ExchangeInstrumentMatcher.Entry> = cache[term] ?: run {
            val url="https://searchapi.eastmoney.com/api/suggest/get".toHttpUrl().newBuilder()
                .addQueryParameter("input",term).addQueryParameter("type","14").addQueryParameter("count","8").build()
            http.newCall(Request.Builder().url(url).build()).execute().use {response ->
                require(response.isSuccessful) {"证券名称查询暂不可用，可手动填写代码及市场"}
                val body=response.body ?: error("证券名称服务返回空结果")
                require(body.contentLength()<=500_000) {"证券名称结果过大"}
                val bytes=body.byteStream().use {stream ->
                    val output=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
                    while(true) {val count=stream.read(buffer);if(count<0)break;require(output.size()+count<=500_000);output.write(buffer,0,count)}
                    output.toByteArray()
                }
                require(bytes.size<=500_000)
                ExchangeInstrumentMatcher.parse(bytes.toString(Charsets.UTF_8)).also {cache[term]=it}
            }
        }
        var entries=fetch(query)
        if(entries.isEmpty() && code.isNullOrBlank()) {
            // OCR typos and broker abbreviations may find suggestions, but cannot qualify
            // for automatic filling: matching still compares with the complete original name.
            val alternatives=(if(query.contains("ETF") && query.length>5) listOf(query.drop(1)) else emptyList())+
                listOf(query.dropLast(1),query.take(2))
            for(term in alternatives.distinct().filter {it.length>=2}) {
                entries=fetch(term)
                if(entries.isNotEmpty())break
            }
        }
        ExchangeInstrumentMatcher.match(name,code,entries)
    }
}
