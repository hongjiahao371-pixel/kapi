package kapi.ledger.llm

import kapi.core.llm.ForeignMoney
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Anonymous currency pair/date lookup. No amounts, receipts, tokens or names are transmitted. */
object ReferenceRateClient {
    data class Quote(val rate:String,val date:String,val source:String="Frankfurter")
    private val cache=ConcurrentHashMap<String,Quote>()
    private val client=OkHttpClient.Builder().addInterceptor(kapi.ledger.privacy.PrivacyAccess.interceptor).connectTimeout(5,TimeUnit.SECONDS).readTimeout(8,TimeUnit.SECONDS).callTimeout(10,TimeUnit.SECONDS).build()
    suspend fun fetch(code:String,date:String):Quote=withContext(Dispatchers.IO) {
        require(code in ForeignMoney.codes && code!="CNY") {"请选择外币"}
        val requested=LocalDate.parse(date);require(!requested.isAfter(LocalDate.now())) {"未来日期请手动核对汇率"}
        val key="$code/$date";cache[key]?.let {return@withContext it}
        client.newCall(Request.Builder().url("https://api.frankfurter.dev/v2/rate/"+code.lowercase()+"/cny?date="+date).build()).execute().use {response->
            check(response.isSuccessful) {"暂时无法获取参考汇率，可手动填写"}
            val data=JSONObject(response.body?.string() ?: error("汇率响应为空"))
            check(data.getString("base").equals(code,true) && data.getString("quote").equals("CNY",true)) {"汇率币种不符"}
            val day=LocalDate.parse(data.getString("date"))
            check(!day.isAfter(requested) && !day.isBefore(requested.minusDays(10))) {"参考汇率日期不适用，请手动核对"}
            Quote(ForeignMoney.rate(data.getString("rate")).stripTrailingZeros().toPlainString(),day.toString()).also {cache[key]=it;if(cache.size>128)cache.clear()}
        }
    }
}
