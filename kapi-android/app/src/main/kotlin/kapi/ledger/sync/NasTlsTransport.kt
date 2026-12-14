package kapi.ledger.sync

import android.content.Context
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** Transport upgrades leave logical URLs, family namespaces, IDs and cursors intact. */
class NasTlsTransport(context:Context):Call.Factory {
    private val prefs=context.applicationContext.getSharedPreferences("nas_tls_transport",Context.MODE_PRIVATE)
    private val plain=SyncClient.defaultHttpClient()
    private data class Route(val serialized:String,val target:HttpUrl,val client:OkHttpClient)
    private val cache=mutableMapOf<String,Route>()
    data class Config(val source:String,val target:String,val caPem:String) {
        fun json()=JSONObject().put("source",source).put("target",target).put("ca",caPem).toString()
        val fingerprint:String get()=fingerprint(certificate(caPem))
    }
    @Synchronized override fun newCall(request:Request):Call {
        val source=request.url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString().trimEnd('/')
        val raw=prefs.getString(source,null) ?: return plain.newCall(request)
        val route=cache[source]?.takeIf {it.serialized==raw} ?: run {
            val c=decode(raw);validate(c)
            Route(raw,c.target.toHttpUrl(),trustedClient(c.caPem)).also {if(cache.size>=16)cache.clear();cache[source]=it}
        }
        val target=request.url.newBuilder().scheme("https").host(route.target.host).port(route.target.port).build()
        return route.client.newCall(request.newBuilder().url(target).build())
    }
    fun config(source:String):Config?=prefs.getString(origin(source),null)?.let(::decode)
    fun install(config:Config) {
        validate(config)
        check(prefs.edit().putString(config.source,config.json()).commit()) {"保存 HTTPS 配置失败"}
    }
    fun remove(source:String){check(prefs.edit().remove(origin(source)).commit())}
    companion object {
        fun origin(raw:String):String {
            val u=raw.toHttpUrl();require(u.username.isEmpty()&&u.password.isEmpty()&&u.query==null&&u.fragment==null){"NAS 地址不可包含凭据或查询参数"}
            return u.newBuilder().encodedPath("/").build().toString().trimEnd('/')
        }
        private fun decode(raw:String):Config {val j=JSONObject(raw);return Config(j.getString("source"),j.getString("target"),j.getString("ca"))}
        fun certificate(pem:String):X509Certificate {
            require(pem.toByteArray().size<=65536){"证书文件过大"}
            val cert=CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(pem.toByteArray())) as X509Certificate
            cert.checkValidity();require(cert.basicConstraints>=0){"请选择 NAS 的 CA 证书，不是私钥或服务器叶证书"};return cert
        }
        fun fingerprint(cert:X509Certificate)=MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString(":"){"%02X".format(it.toInt() and 255)}
        fun validate(c:Config) {
            require(c.source==origin(c.source)&&c.target==origin(c.target)){"请填写 NAS 首页地址，不要带路径"}
            require(c.target.toHttpUrl().isHttps&&c.source.toHttpUrl().host==c.target.toHttpUrl().host){"HTTPS 地址必须属于当前同一台 NAS"}
            certificate(c.caPem)
        }
        fun trustedClient(pem:String):OkHttpClient {
            val ca=certificate(pem);val ks=KeyStore.getInstance(KeyStore.getDefaultType()).apply {load(null);setCertificateEntry("nas-ca",ca)}
            val tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {init(ks)}.trustManagers.filterIsInstance<X509TrustManager>().single()
            val ssl=SSLContext.getInstance("TLS").apply {init(null,arrayOf(tm),null)}
            return SyncClient.defaultHttpClient().newBuilder().sslSocketFactory(ssl.socketFactory,tm).build()
        }
        /** Test the verified HTTPS endpoint without transmitting a device credential. */
        fun probe(c:Config) {
            validate(c)
            trustedClient(c.caPem).newCall(Request.Builder().url(c.target+"/v1/health").build()).execute().use {r->
                require(r.isSuccessful&&JSONObject(r.body?.string().orEmpty()).optBoolean("ok")){"HTTPS 连接未通过健康检查"}
            }
        }
    }
}
