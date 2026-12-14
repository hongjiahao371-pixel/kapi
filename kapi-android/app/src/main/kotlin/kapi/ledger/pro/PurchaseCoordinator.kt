package kapi.ledger.pro

import android.content.Context
import kapi.core.pro.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import java.security.SecureRandom
import java.util.Base64
import java.net.URI
import java.util.Locale
import kapi.ledger.BuildConfig

data class PurchaseConfig(val enabled:Boolean,val url:String,val alipayAppId:String,val wechatAppId:String) {
    // Show the actual configured destination; never disclose credentials or URL query data.
    val gatewayDisclosure:String get() {
        val host=runCatching {URI(url).takeIf {it.scheme=="https" && it.rawUserInfo==null}?.host?.lowercase(Locale.ROOT)}.getOrNull()
            ?: return "发行方 HTTPS 订单入口"
        val provider=when {
            host.endsWith(".workers.dev")->"Cloudflare"
            host.endsWith(".ngrok-free.dev") || host.endsWith(".ngrok-free.app")->"ngrok"
            else->"发行方"
        }
        return "$provider HTTPS（$host）"
    }
    companion object {fun build()=PurchaseConfig(BuildConfig.PAYMENTS_ENABLED,BuildConfig.COMMERCE_URL,BuildConfig.ALIPAY_PAYMENT_APP_ID,BuildConfig.WECHAT_PAYMENT_APP_ID)}
}
data class PurchaseSession(val requestId:String,val token:String,val channel:String,val id:String="",val state:String="CREATED",val productID:String=ProPolicy.PRODUCT_ID)
data class PurchaseCheckout(val channel:String,val kind:String,val value:String,val productID:String=ProPolicy.PRODUCT_ID)
data class PurchaseUiState(val ready:Boolean=false,val busy:Boolean=false,val autoChecking:Boolean=false,val channels:List<String> = emptyList(),val current:PurchaseSession?=null,val selectedProductID:String=ProPolicy.offers.first().id,val offers:List<ProPolicy.Offer> = emptyList(),val message:String="商户接入准备中，支付暂未开放",val error:String?=null,val catalogueLoaded:Boolean=false)
interface PurchaseTransport {
    suspend fun catalogue():String
    suspend fun create(session:PurchaseSession,nonce:String):String
    suspend fun reconcileAfdian(session:PurchaseSession,nonce:String,tradeNo:String):String = error("当前服务不支持订单号核对")
    suspend fun order(session:PurchaseSession,nonce:String,queryProvider:Boolean):String
}
/** Only independent purchase preferences and signed rights are written. Never touches Room/sync. */
class PurchaseCoordinator(context:Context,private val rights:ProStore,val config:PurchaseConfig=PurchaseConfig.build(),transport:PurchaseTransport?=null,private val publicKey:String=ProLicense.PUBLIC_KEY,private val returnRetryDelays:List<Long> = listOf(0,1500,3000,5000,8000)) {
    private val prefs=context.applicationContext.getSharedPreferences("guizhang_purchase",0)
    private val remote=transport ?: if(config.enabled && config.url.isNotBlank()) PurchaseHttp(config.url) else null
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
    private val mutex=Mutex();private val random=SecureRandom();@Volatile private var lastBackground=0L;private var backgroundJob:Job?=null
    @Volatile private var foreground=false
    init {require(returnRetryDelays.isNotEmpty() && returnRetryDelays.size<=6 && returnRetryDelays.all {it in 0..12000})}
    private fun JsonObject.text(k:String)=get(k)?.jsonPrimitive?.content.orEmpty()
    private fun sessions():List<PurchaseSession> = runCatching {
        Json.parseToJsonElement(prefs.getString("sessions","[]")!!).jsonArray.map {it.jsonObject.let {o->PurchaseSession(o.text("request"),o.text("token"),o.text("channel"),o.text("id"),o.text("state"),o.text("product").ifEmpty {ProPolicy.PRODUCT_ID})}}
    }.getOrDefault(emptyList())
    private fun sessionJson(s:PurchaseSession)=buildJsonObject {put("request",s.requestId);put("token",s.token);put("channel",s.channel);put("id",s.id);put("state",s.state);put("product",s.productID)}
    private fun current()=sessions().lastOrNull {it.state=="CREATED"} ?: sessions().lastOrNull()
    private val mutable=MutableStateFlow(PurchaseUiState(current=current(),selectedProductID=current()?.productID?.takeIf {id->ProPolicy.offers.any{it.id==id}} ?: ProPolicy.offers.first().id))
    val state=mutable.asStateFlow()
    private fun remember(s:PurchaseSession) {
        val next=sessions().toMutableList();val index=next.indexOfFirst {it.requestId==s.requestId}
        if(index<0)next+=s else next[index]=s
        check(prefs.edit().putString("sessions",JsonArray(next.map(::sessionJson)).toString()).commit()) {"购买信息未保存，请稍后重试"}
        mutable.value=mutable.value.copy(current=s)
    }
    private fun nonce()=ByteArray(16).also(random::nextBytes).joinToString(""){"%02x".format(it)}
    private fun newToken()=Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
    private fun identityToken():String {
        val known=prefs.getString("purchase_identity",null) ?: sessions().lastOrNull()?.token ?: newToken()
        check(prefs.edit().putString("purchase_identity",known).commit());return known
    }
    fun selectProduct(id:String) {
        require(ProPolicy.offers.any {it.id==id});if(!mutable.value.busy)mutable.value=mutable.value.copy(selectedProductID=id)
    }
    private suspend fun <T> operation(block:suspend ()->T):T? = mutex.withLock {
        mutable.value=mutable.value.copy(busy=true,error=null)
        try {
            block()
        } catch(e:CancellationException) {
            throw e
        } catch(e:Exception) {
            val error = (e.message ?: "暂时无法核对购买，原有权益保留").take(180)
            mutable.value = mutable.value.copy(message = error, error = error)
            null
        }
        finally {mutable.value=mutable.value.copy(busy=false)}
    }
    suspend fun loadCatalogue()=operation {loadCatalogueLocked()}
    private suspend fun loadCatalogueLocked() {
        if(!config.enabled || remote==null){mutable.value=mutable.value.copy(ready=false,channels=emptyList(),catalogueLoaded=true);return}
        val obj=Json.parseToJsonElement(remote.catalogue()).jsonObject
        require(obj.text("receipt_protocol") in setOf("GZO1","GZO2") && obj.getValue("purchase_platforms").jsonArray.any {it.jsonPrimitive.content=="android"}) {"购买服务版本尚未就绪"}
        val catalogue=obj.getValue("catalogue").jsonObject
        val pricing=catalogue["pricing"]?.jsonObject
        var offered=emptyList<ProPolicy.Offer>()
        if(pricing!=null && obj.text("receipt_protocol")=="GZO2") {
            if(pricing["checkout_ready"]?.jsonPrimitive?.booleanOrNull!=true){mutable.value=mutable.value.copy(ready=false,channels=emptyList(),message="新方案验收中，支付暂未开放",catalogueLoaded=true);return}
            offered=pricing.getValue("offers").jsonArray.map {item->
                val p=item.jsonObject;val known=requireNotNull(ProOrderReceipt.offer(p.text("id")))
                require(known.id!=ProPolicy.PRODUCT_ID && p.text("currency")=="CNY" && p["amount_minor"]?.jsonPrimitive?.longOrNull==known.amountMinor && p["duration_days"]?.jsonPrimitive?.intOrNull==known.durationDays && p["permanent"]?.jsonPrimitive?.booleanOrNull==known.permanent)
                known
            }
            require(offered.map {it.id}.toSet()==ProPolicy.offers.map {it.id}.toSet() && offered.size==3)
            obj["available_offer_ids"]?.jsonArray?.map {it.jsonPrimitive.content}?.let {ids->
                require(ids.isNotEmpty() && ids.distinct().size==ids.size && ids.all {id->offered.any {it.id==id}}) {"可购买方案尚未就绪"}
                offered=offered.filter {it.id in ids}
            }
        } else {
            val product=catalogue.getValue("product").jsonObject
            require(product.text("id")==ProPolicy.PRODUCT_ID && product.text("currency")=="CNY" && product["amount_minor"]?.jsonPrimitive?.longOrNull==ProPolicy.PRICE_MINOR && product["permanent"]?.jsonPrimitive?.booleanOrNull==true)
        }
        val enabled=obj["payments_enabled"]?.jsonPrimitive?.booleanOrNull==true
        val channels=if(enabled)obj.getValue("channels").jsonArray.map {it.jsonPrimitive.content}.filter {when(it){"alipay"->config.alipayAppId.isNotBlank();"wechat"->config.wechatAppId.isNotBlank();"afdian"->true;else->false}} else emptyList()
        mutable.value=mutable.value.copy(ready=channels.isNotEmpty(),channels=channels,offers=offered,catalogueLoaded=true,selectedProductID=if(offered.isEmpty()) ProPolicy.PRODUCT_ID else mutable.value.selectedProductID.takeIf {id->offered.any {it.id==id}} ?: offered.first().id,message=if(channels.isEmpty()) "商户接入准备中，支付暂未开放" else if(offered.isEmpty()) "旧版永久购买核对" else offered.joinToString(" · ") {it.priceLabel}+"；不自动扣款")
    }
    private fun accept(raw:String,s:PurchaseSession,challenge:String):PurchaseSession {
        val obj=Json.parseToJsonElement(raw).jsonObject;val id=if(s.id.isNotEmpty())s.id else obj.text("id")
        val (_,proof)=ProOrderReceipt.response(raw,id,challenge,publicKey)
        require(proof.channel==s.channel && proof.productID==s.productID)
        val next=s.copy(id=id,state=proof.state)
        check(rights.activatePaidOrder(raw,id,challenge,s.token)) {"购买状态未通过核验，原有权益保留"}
        remember(next)
        if(next.state!="CREATED" && prefs.getString("wallet_launch_order","")==next.id)check(prefs.edit().remove("wallet_launch_order").commit())
        mutable.value=mutable.value.copy(message=when(proof.state){"PAID"->if(proof.permanent) "付款已核验，永久 Pro 已开通" else "付款已核验，Pro 有效期已更新";"REFUNDED"->"这笔购买已退款，基础记账与已有数据仍可使用";"CLOSED","EXPIRED"->"订单已关闭或超时，未开通权益";else->"尚未核对到付款，请勿重复支付，可稍后再次查询"})
        return next
    }
    private suspend fun resolve(s:PurchaseSession,queryProvider:Boolean):Pair<PurchaseSession,String> {
        var challenge=nonce()
        var raw=if(s.id.isEmpty())remote!!.create(s,challenge) else remote!!.order(s,challenge,false)
        var next=accept(raw,s,challenge)
        // A verified callback may already have settled the order. Avoid redundant
        // merchant queries when the signed local order is paid or refunded.
        if(queryProvider && s.id.isNotEmpty() && next.state=="CREATED") {
            challenge=nonce();raw=remote!!.order(next,challenge,true);next=accept(raw,next,challenge)
        }
        return next to raw
    }
    suspend fun prepare(channel:String,expectedProductID:String?=null):PurchaseCheckout?=operation {
        check(!rights.permanent) {"你已拥有永久 Pro，无需重复购买"}
        loadCatalogueLocked();check(channel in mutable.value.channels) {"该支付方式暂未开放"}
        var active=sessions().lastOrNull {it.state=="CREATED"}
        val product=expectedProductID ?: mutable.value.selectedProductID
        check(if(mutable.value.offers.isEmpty()) product==ProPolicy.PRODUCT_ID else mutable.value.offers.any {it.id==product}) {"所选方案尚未开放，请重新核对"}
        if(active!=null && (active.channel!=channel || active.productID!=product)) {
            active=resolve(active,true).first
            check(active.state!="CREATED") {"有一笔待核对订单，请先查询支付结果，再选择其他方式"}
            check(!rights.permanent) {"永久 Pro 已核验，无需重复购买"};active=null
        }
        val s=active ?: PurchaseSession(nonce(),identityToken(),channel,productID=product).also(::remember)
        val (next,raw)=resolve(s,true)
        if(next.state!="CREATED") return@operation null
        val checkout=Json.parseToJsonElement(raw).jsonObject.getValue("checkout").jsonObject
        val value=PurchaseCheckout(channel,checkout.text("kind"),checkout.text("value"),next.productID)
        require(value.value.length in 1..12000 && value.kind==when(channel){"wechat"->"wechat_app";"afdian"->"redirect";else->"alipay_app"})
        if(channel=="afdian") AfdianCheckout.validate(value.value,next.id)
        value
    }
    suspend fun reconcileAfdian(tradeNo:String)=operation {
        val s=current() ?: error("没有待核对订单，请先恢复购买凭据")
        check(s.channel=="afdian" && s.id.isNotEmpty() && remote!=null) {"请先选择爱发电订单"}
        require(tradeNo.matches(Regex("[A-Za-z0-9_-]{12,64}"))) {"请核对爱发电订单号"}
        val challenge=nonce();accept(remote!!.reconcileAfdian(s,challenge,tradeNo),s,challenge)
    }
    suspend fun refreshPurchase()=operation {
        val s=current() ?: error("没有待核对订单，可用购买凭据恢复")
        check(remote!=null) {"购买服务暂未配置，原有权益保留"};resolve(s,s.state=="CREATED")
    }
    @Synchronized fun onForeground() {foreground=true;refreshInBackground()}
    @Synchronized fun onBackground() {foreground=false;backgroundJob?.cancel();backgroundJob=null}
    @Synchronized fun onPrivacyChanged() {
        if(!kapi.ledger.privacy.PrivacyAccess.allowed){backgroundJob?.cancel();backgroundJob=null}
        else refreshInBackground(force=true)
    }
    @Synchronized fun refreshInBackground(force:Boolean=false) {
        rights.refresh()
        val known=sessions()
        if(!foreground || !kapi.ledger.privacy.PrivacyAccess.allowed || !config.enabled || remote==null || known.isEmpty() || backgroundJob?.isActive==true)return
        val pending=known.any {it.state=="CREATED"}
        val now=android.os.SystemClock.elapsedRealtime()
        if(!force && !pending && lastBackground>0 && now-lastBackground<15*60_000L)return
        backgroundJob=scope.launch {
            operation {
                mutable.value=mutable.value.copy(autoChecking=true)
                try {
                    // Only foreground checks retry. Repeated resume events share
                    // this job and never create an order or launch another wallet.
                    withTimeout(60_000) {
                        for(wait in if(pending)returnRetryDelays else listOf(0L)) {
                            if(wait>0)delay(wait)
                            if(!foreground || !kapi.ledger.privacy.PrivacyAccess.allowed)return@withTimeout
                            lastBackground=android.os.SystemClock.elapsedRealtime()
                            val outstanding=sessions().filter {it.state=="CREATED"}
                            val targets=outstanding.ifEmpty {sessions().filter {it.state=="PAID"}}
                            for(s in targets) {
                                try {resolve(s,s.state=="CREATED")}
                                catch(e:CancellationException){throw e}
                                catch(e:Exception){mutable.value=mutable.value.copy(message="暂时无法核对付款，订单与原有权益已保留")}
                            }
                            if(sessions().none {it.state=="CREATED"})return@withTimeout
                        }
                        if(sessions().any {it.state=="CREATED"})mutable.value=mutable.value.copy(message="付款结果仍待确认，请勿重复支付；下次返回归账会自动继续核对")
                    }
                } catch(e:TimeoutCancellationException) {
                    mutable.value=mutable.value.copy(message="核对暂时超时，订单已保留；下次返回归账会自动继续核对")
                } finally {mutable.value=mutable.value.copy(autoChecking=false)}
            }
        }
    }
    fun beginWalletLaunch(channel:String) {
        check(!rights.permanent) {"你已拥有永久 Pro，无需重复付款"}
        val s=current() ?: error("没有可继续的订单")
        check(s.channel==channel && s.state=="CREATED" && s.id.isNotEmpty()) {"请先重新核对订单"}
        check(prefs.edit().putString("wallet_launch_order",s.id).commit())
    }
    fun canHandleWechatReturn():Boolean {
        val id=prefs.getString("wallet_launch_order","").orEmpty()
        return id.isNotEmpty() && sessions().any {it.id==id && it.channel=="wechat" && it.state=="CREATED"}
    }
    fun recoveryCode():String?=current()?.takeIf {it.id.matches(Regex("[a-f0-9]{32}"))}?.let {s->
        val raw=buildJsonObject {put("id",s.id);put("token",s.token);put("channel",s.channel);put("product",s.productID)}.toString()
        "GZB1."+Base64.getUrlEncoder().withoutPadding().encodeToString(raw.toByteArray())
    }
    suspend fun restore(code:String):Boolean {
        val restored=operation {
        check(remote!=null) {"购买服务暂未配置，已有激活码仍可恢复"}
        require(code.length in 64..2048 && code.startsWith("GZB1.")) {"请核对完整购买凭据"}
        val obj=Json.parseToJsonElement(String(Base64.getUrlDecoder().decode(code.removePrefix("GZB1.")),Charsets.UTF_8)).jsonObject
        val s=PurchaseSession(nonce(),obj.text("token"),obj.text("channel"),obj.text("id"),productID=obj.text("product").ifEmpty {ProPolicy.PRODUCT_ID})
        require(s.id.matches(Regex("[a-f0-9]{32}")) && s.token.matches(Regex("[A-Za-z0-9_-]{43,128}")) && s.channel in setOf("wechat","alipay","afdian"))
        val challenge=nonce();val raw=remote.order(s,challenge,false)
        // Verify before saving foreign capability data. Restore cannot replace another purchase.
        val (_,proof)=ProOrderReceipt.response(raw,s.id,challenge,publicKey);require(proof.channel==s.channel && proof.productID==s.productID)
        val old=sessions().firstOrNull {it.id==s.id}
        accept(raw,old ?: s,challenge)
        check(prefs.edit().putString("purchase_identity",s.token).commit())
        true
        }==true
        // A recovered pending purchase may have settled while this app was
        // absent. Verify it automatically, even if new checkout is closed.
        if(restored)refreshInBackground(force=true)
        return restored
    }
}
