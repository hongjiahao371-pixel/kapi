package kapi.ledger.investment

import android.content.Context
import android.util.AtomicFile
import kapi.core.investment.FundNameMatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import kotlinx.serialization.encodeToString
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.InputStream
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Downloads a public complete list only on request. Screenshot text never enters a network request. */
object FundCatalogRepository {
    const val SOURCE="https://fund.eastmoney.com/js/fundcode_search.js"
    private val json=Json {ignoreUnknownKeys=true}
    private val lock=Mutex()
    private var memory:FundNameMatcher.Catalog?=null
    private val http=OkHttpClient.Builder().addInterceptor(kapi.ledger.privacy.PrivacyAccess.interceptor).connectTimeout(8,TimeUnit.SECONDS).readTimeout(15,TimeUnit.SECONDS)
        .callTimeout(25,TimeUnit.SECONDS).followRedirects(false).build()
    private const val LIMIT=8*1024*1024
    suspend fun load(context:Context):FundNameMatcher.Catalog=withContext(Dispatchers.IO) {lock.withLock {
        memory ?: run {
            // AAPT expands .gz source assets and strips their suffix in the APK.
            val bundled=context.assets.open("fund-catalog.json").use {decode(bounded(it))}
            val cached=runCatching {AtomicFile(File(context.filesDir,"fund-catalog.json")).openRead().use {decode(bounded(it))}}.getOrNull()
            (cached?.takeIf {it.updatedAt>=bundled.updatedAt} ?: bundled).also {memory=it}
        }
    }}
    suspend fun refresh(context:Context):FundNameMatcher.Catalog=withContext(Dispatchers.IO) {lock.withLock {
        val bytes=try {
            http.newCall(Request.Builder().url(SOURCE).header("User-Agent","Guizhang/1.0").build()).execute().use {response ->
                require(response.isSuccessful) {"名称库更新失败（${response.code}），继续使用本机名称库"}
                response.body?.byteStream()?.use(::bounded) ?: error("名称库响应为空")
            }
        } catch(e:java.io.IOException) {throw IllegalStateException("名称库连接暂不可用，已保留本机名称库，请稍后重试",e)}
        val text=bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF").trim()
        val array=Regex("^var\\s+r\\s*=\\s*(\\[.*])\\s*;?$",RegexOption.DOT_MATCHES_ALL).matchEntire(text)?.groupValues?.get(1)
            ?: error("名称库格式不支持，继续使用本机名称库")
        val entries=json.parseToJsonElement(array).jsonArray.map { row ->
            val fields=row.jsonArray;require(fields.size>=4)
            FundNameMatcher.Entry(fields[0].jsonPrimitive.content,fields[2].jsonPrimitive.content,fields[3].jsonPrimitive.content)
        }
        val catalog=FundNameMatcher.Catalog(SOURCE,LocalDate.now(ZoneId.of("Asia/Shanghai")).toString(),entries)
        validate(catalog)
        val file=AtomicFile(File(context.filesDir,"fund-catalog.json"));val stream=file.startWrite()
        try {stream.write(json.encodeToString(catalog).toByteArray());file.finishWrite(stream)}
        catch(e:Exception) {file.failWrite(stream);throw e}
        catalog.also {memory=it}
    }}
    private fun decode(bytes:ByteArray)=json.decodeFromString<FundNameMatcher.Catalog>(bytes.toString(Charsets.UTF_8)).also(::validate)
    private fun validate(c:FundNameMatcher.Catalog) {
        require(c.source==SOURCE && c.entries.size in 1000..60000) {"名称库内容不完整"}
        require(LocalDate.parse(c.updatedAt)<=LocalDate.now(ZoneId.of("Asia/Shanghai"))) {"名称库日期无效"}
        require(c.entries.all {it.code.matches(Regex("\\d{6}")) && it.name.length in 4..120 && it.type.length<=80}) {"名称库条目无效"}
        require(c.entries.map {it.code}.distinct().size==c.entries.size) {"名称库代码重复"}
    }
    private fun bounded(stream:InputStream):ByteArray {
        val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
        while(true) {val n=stream.read(buffer);if(n<0)break
            require(out.size()+n<=LIMIT) {"名称库过大，请稍后更新"};out.write(buffer,0,n)}
        return out.toByteArray()
    }
}
