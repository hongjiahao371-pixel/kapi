package kapi.ledger.investment

import kapi.core.investment.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.*
import java.util.concurrent.TimeUnit

/** Foreground only. Sends instrument codes, never account names, balances or trades. */
class PublicQuoteClient {
    private val http=OkHttpClient.Builder().addInterceptor(kapi.ledger.privacy.PrivacyAccess.interceptor).callTimeout(12,TimeUnit.SECONDS).connectTimeout(5,TimeUnit.SECONDS).build()
    suspend fun fetch(symbols:List<String>):List<Quote> = coroutineScope {
        require(symbols.size<=50 && symbols.all(PublicQuoteParser::validSymbol)) { "行情代码格式无效或数量超过 50" }
        val limit=Semaphore(3)
        symbols.distinct().map {symbol->async(Dispatchers.IO) {limit.withPermit {
            try { one(symbol) } catch(e:CancellationException) {throw e} catch(e:Exception) {
                Quote(symbol,source="手机公开行情",error=when(e) {
                    is java.net.UnknownHostException -> "无法连接行情服务，请检查网络"
                    is java.net.SocketTimeoutException, is java.io.InterruptedIOException -> "行情请求超时，请稍后重试"
                    is java.io.IOException -> "行情网络连接失败，请稍后重试"
                    else -> e.message ?: "行情数据无法解析"
                })
            }
        }}}.awaitAll()
    }
    private fun read(url:String,referer:String,client:OkHttpClient=http):String {
        val req=Request.Builder().url(url).header("User-Agent","Mozilla/5.0").header("Referer",referer).build()
        return client.newCall(req).execute().use {res->
            require(res.isSuccessful) { "行情服务返回 HTTP ${res.code}" }
            val body=res.body ?: error("行情响应为空")
            require(body.contentLength()<=8*1024*1024) { "行情响应过大" }
            body.byteStream().use { stream->val b=readBounded(stream);require(b.size<=8*1024*1024) {"行情响应过大"};b.toString(Charsets.UTF_8) }
        }
    }
    private fun readBounded(stream:java.io.InputStream):ByteArray {
        val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
        while(true) {val count=stream.read(buffer);if(count<0) break;require(out.size()+count<=8*1024*1024) { "行情响应过大" };out.write(buffer,0,count)}
        return out.toByteArray()
    }
    private fun one(symbol:String):Quote {
        val (market,code)=symbol.split(':')
        if(market=="FUND") return PublicQuoteParser.fund(symbol,read("https://fund.eastmoney.com/pingzhongdata/$code.js","https://fund.eastmoney.com/"))
        try {
            val fast=http.newBuilder().callTimeout(3,TimeUnit.SECONDS).build()
            val prefix=if(market=="SH") "1" else "0"
            return PublicQuoteParser.stock(symbol,read("https://push2his.eastmoney.com/api/qt/stock/kline/get?secid=$prefix.$code&fields1=f1,f2,f3,f4,f5,f6&fields2=f51,f52,f53,f54,f55,f56&klt=101&fqt=0&end=20500101&lmt=5","https://quote.eastmoney.com/",fast))
        } catch(_:Exception) { /* Independent unadjusted close provider. */ }
        return PublicQuoteParser.stock(symbol,read("https://web.ifzq.gtimg.cn/appstock/app/fqkline/get?param=${market.lowercase()}$code,day,,,5,","https://gu.qq.com/"),tencent=true)
    }
}
