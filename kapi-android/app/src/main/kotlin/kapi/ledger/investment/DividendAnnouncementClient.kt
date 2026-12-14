package kapi.ledger.investment

import kapi.core.investment.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.TimeUnit

/** Public requests contain security codes only, never positions, accounts or quantities. */
class DividendAnnouncementClient {
    data class Result(val symbol:String,val rows:List<DividendAnnouncement> = emptyList(),val error:String?=null)
    private val http=OkHttpClient.Builder().addInterceptor(kapi.ledger.privacy.PrivacyAccess.interceptor).callTimeout(12,TimeUnit.SECONDS).connectTimeout(5,TimeUnit.SECONDS).build()
    suspend fun fetch(symbols:List<String>):List<Result> = coroutineScope {
        require(symbols.size<=50 && symbols.all(PublicQuoteParser::validSymbol))
        val limit=Semaphore(3)
        symbols.distinct().sorted().map {symbol->async(Dispatchers.IO) {limit.withPermit {
            try {
                val code=symbol.substringAfter(':')
                val fund=symbol.startsWith("FUND:") || InvestmentSections.kind(symbol)==InvestmentSection.ETF
                val url=if(fund) "https://fundf10.eastmoney.com/fhsp_$code.html".toHttpUrl() else "https://datacenter-web.eastmoney.com/api/data/v1/get".toHttpUrl().newBuilder()
                    .addQueryParameter("reportName","RPT_SHAREBONUS_DET").addQueryParameter("columns","ALL").addQueryParameter("filter","(SECURITY_CODE=\"$code\")")
                    .addQueryParameter("pageSize","100").addQueryParameter("pageNumber","1").addQueryParameter("sortColumns","EX_DIVIDEND_DATE").addQueryParameter("sortTypes","-1").addQueryParameter("source","WEB").addQueryParameter("client","WEB").build()
                val body=http.newCall(Request.Builder().url(url).header("User-Agent","Mozilla/5.0").header("Referer",if(fund) "https://fundf10.eastmoney.com/" else "https://data.eastmoney.com/").build()).execute().use {res->
                    require(res.isSuccessful) {"分红服务返回 HTTP ${res.code}"}
                    val bytes=res.body?.byteStream()?.use {stream->val out=java.io.ByteArrayOutputStream();val b=ByteArray(8192);while(true){val n=stream.read(b);if(n<0)break;require(out.size()+n<=2*1024*1024){"分红响应过大"};out.write(b,0,n)};out.toByteArray()} ?: error("分红响应为空")
                    bytes.toString(Charsets.UTF_8)
                }
                ensureActive();Result(symbol,if(fund) DividendAnnouncements.fund(symbol,body) else DividendAnnouncements.stock(symbol,body))
            }catch(e:CancellationException){throw e}catch(e:Exception){Result(symbol,error=if(e is java.io.IOException) "分红公告暂时无法连接，请稍后重试" else e.message ?: "分红公告格式无法确认")}
        }}}.awaitAll()
    }
}
