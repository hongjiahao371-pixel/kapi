package kapi.ledger.pro

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.io.ByteArrayOutputStream

data class NasSnapshot(val name: String, val size: Long, val createdAt: Long)
class NasBackupClient(private val http:okhttp3.Call.Factory=kapi.ledger.sync.SyncClient.defaultHttpClient()) {
    private suspend fun read(base: String, token: String, suffix: String, limit: Int): ByteArray = withContext(Dispatchers.IO) {
        require(token.isNotBlank()) { "请先连接 NAS" }
        val url=base.trimEnd('/')+suffix
        require(url.startsWith("http://") || url.startsWith("https://")) { "NAS 地址无效" }
        http.newCall(Request.Builder().url(url).header("Authorization","Bearer $token").build()).execute().use { r ->
            require(r.isSuccessful) { if(r.code==401) "NAS 登录失效，请重新配对" else "NAS 返回 ${r.code}，请检查服务版本" }
            val body=requireNotNull(r.body);require(body.contentLength()<=limit) { "备份过大，请从电脑面板下载" }
            body.byteStream().use { input -> val out=ByteArrayOutputStream();val buf=ByteArray(8192)
                while(true) { val n=input.read(buf);if(n<0) break;require(out.size()+n<=limit) { "文件超过大小限制" };out.write(buf,0,n) };out.toByteArray()
            }
        }
    }
    suspend fun list(base: String,token: String): List<NasSnapshot> {
        val obj=Json.parseToJsonElement(read(base,token,"/v1/backups",1024*1024).toString(Charsets.UTF_8)).jsonObject
        return obj["items"]?.takeUnless { it==JsonNull }?.jsonArray?.map { element -> val v=element.jsonObject
            NasSnapshot(v.getValue("name").jsonPrimitive.content,v.getValue("size").jsonPrimitive.long,v.getValue("created_at").jsonPrimitive.long)
        } ?: emptyList()
    }
    suspend fun download(base: String,token: String)=read(base,token,"/v1/backup",32*1024*1024)
}
