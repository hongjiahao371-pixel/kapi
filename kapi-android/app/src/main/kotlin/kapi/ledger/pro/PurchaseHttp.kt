package kapi.ledger.pro

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import kapi.core.pro.ProPolicy
import java.util.concurrent.TimeUnit

internal class PurchaseHttp(base:String):PurchaseTransport {
    private val origin=base.trimEnd('/').toHttpUrl().also {require(it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.query==null && it.fragment==null)}
    private val http=OkHttpClient.Builder().addInterceptor(kapi.ledger.privacy.PrivacyAccess.interceptor).followRedirects(false).followSslRedirects(false).callTimeout(15,TimeUnit.SECONDS).connectTimeout(8,TimeUnit.SECONDS).build()
    private suspend fun request(path:String,token:String?=null,nonce:String?=null,body:JsonObject?=null):String=withContext(Dispatchers.IO) {
        val url=(origin.toString().trimEnd('/')+path).toHttpUrl().newBuilder().apply {if(nonce!=null)addQueryParameter("receipt_nonce",nonce)}.build()
        val req=Request.Builder().url(url).header("Accept","application/json").header("Cache-Control","no-store").apply {
            if(token!=null)header("Authorization","Bearer $token")
            if(body!=null)post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
        }.build()
        http.newCall(req).execute().use {response->
            val stream=response.body?.byteStream() ?: error("购买服务返回为空")
            val buffer=java.io.ByteArrayOutputStream();val bytes=ByteArray(4096)
            while(true){val n=stream.read(bytes);if(n<0)break;require(buffer.size()+n<=32768){"购买服务响应过大"};buffer.write(bytes,0,n)}
            val value=buffer.toString("UTF-8")
            if(!response.isSuccessful) error(runCatching {Json.parseToJsonElement(value).jsonObject["message"]?.jsonPrimitive?.content}.getOrNull() ?: "暂时无法核对购买（${response.code}），原有权益保留")
            value
        }
    }
    override suspend fun reconcileAfdian(session:PurchaseSession,nonce:String,tradeNo:String):String {
        require(session.id.matches(Regex("[a-f0-9]{32}")))
        return request("/v1/commerce/orders/"+session.id+"/afdian-query",session.token,nonce,buildJsonObject {put("trade_no",tradeNo)})
    }
    override suspend fun catalogue()=request("/v1/commerce/catalog")
    override suspend fun create(session:PurchaseSession,nonce:String)=request("/v1/commerce/orders",session.token,nonce,buildJsonObject {put("request_id",session.requestId);put("product_id",session.productID);put("platform","android");put("channel",session.channel)})
    override suspend fun order(session:PurchaseSession,nonce:String,queryProvider:Boolean):String {
        require(session.id.matches(Regex("[a-f0-9]{32}")))
        return request("/v1/commerce/orders/"+session.id+(if(queryProvider) "/refresh" else ""),session.token,nonce,if(queryProvider)buildJsonObject {} else null)
    }
}
