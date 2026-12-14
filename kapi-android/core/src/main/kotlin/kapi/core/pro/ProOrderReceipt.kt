package kapi.core.pro

import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import kotlinx.serialization.json.*

data class ProOrderReceiptInfo(
    val id:String,val state:String,val revision:Long,val nonce:String,val channel:String,val checkoutHash:String,
    val productID:String=ProPolicy.PRODUCT_ID,val amountMinor:Long=ProPolicy.PRICE_MINOR,
    val permanent:Boolean=true,val validUntil:Long=0,val scope:String="",val entitlementRevision:Long=0,val issuedAt:Long=0
) {
    val paid get()=state=="PAID"
}
data class ProPurchaseAccess(val permanent:Boolean,val validUntil:Long) {
    fun active(now:Long)=permanent||validUntil>now
}
/** Only issuer-signed, challenge-bound snapshots grant rights. GZO1 is legacy only. */
object ProOrderReceipt {
    private val states=setOf("CREATED","EXPIRED","PAID","CLOSED","REFUNDED")
    private val hex32=Regex("[a-f0-9]{32}")
    private fun JsonObject.text(key:String)=get(key)?.jsonPrimitive?.takeIf {it.isString}?.content ?: error("购买凭据字段无效")
    private fun JsonObject.number(key:String)=get(key)?.jsonPrimitive?.takeIf {!it.isString}?.longOrNull ?: error("购买凭据数值无效")
    fun offer(id:String):ProPolicy.Offer? = if(id==ProPolicy.PRODUCT_ID) ProPolicy.Offer(id,"旧版永久 Pro",ProPolicy.PRICE_MINOR,0,true,ProPolicy.PRICE_LABEL) else ProPolicy.offers.firstOrNull {it.id==id}
    fun verify(proof:String,id:String,nonce:String?=null,publicKey:String=ProLicense.PUBLIC_KEY):ProOrderReceiptInfo {
        require(hex32.matches(id) && proof.length in 64..16000)
        val parts=proof.split('.');require(parts.size==3 && parts[0] in setOf("GZO1","GZO2"))
        val bytes=Base64.getUrlDecoder().decode(parts[1]);require(bytes.size<=8000)
        val key=KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(publicKey)))
        require(Signature.getInstance("SHA256withECDSA").run {initVerify(key);update(bytes);verify(Base64.getUrlDecoder().decode(parts[2]))}) {"购买凭据未通过签名核验"}
        val obj=Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
        val product=obj.text("product_id");val known=requireNotNull(offer(product))
        require(obj.text("id")==id && obj.text("currency")=="CNY" && obj.number("amount_minor")==known.amountMinor && obj.text("platform")=="android")
        val permanent=obj["permanent"]?.jsonPrimitive?.let {require(!it.isString);it.booleanOrNull} ?: error("权益类型无效")
        var until=0L;var scope="";var entitlementRevision=0L;var issuedAt=0L
        if(parts[0]=="GZO1") {require(product==ProPolicy.PRODUCT_ID && permanent)} else {
            require(product!=ProPolicy.PRODUCT_ID)
            until=obj.number("valid_until");scope=obj.text("scope");entitlementRevision=obj.number("entitlement_revision");issuedAt=obj.number("issued_at")
            require(scope.matches(Regex("[a-f0-9]{64}")) && entitlementRevision>=1 && issuedAt>=1577836800 && issuedAt<=100000000000L)
            require(until>=0 && (if(permanent) until==0L else until<=issuedAt+316224000000L))
        }
        val challenge=obj.text("nonce");require(hex32.matches(challenge) && (nonce==null || challenge==nonce)) {"购买状态已过期，请重新核对"}
        val state=obj.text("state");val revision=obj.number("revision");val channel=obj.text("channel");val hash=obj.text("checkout_sha256")
        require(state in states && revision>=1 && channel in setOf("alipay","wechat","afdian") && hash.matches(Regex("[a-f0-9]{64}")))
        return ProOrderReceiptInfo(id,state,revision,challenge,channel,hash,product,known.amountMinor,permanent,until,scope,entitlementRevision,issuedAt)
    }
    fun response(response:String,id:String,nonce:String,publicKey:String=ProLicense.PUBLIC_KEY):Pair<String,ProOrderReceiptInfo> {
        require(response.length<=32768 && hex32.matches(nonce))
        val obj=Json.parseToJsonElement(response).jsonObject;val proof=obj.text("entitlement_proof");val info=verify(proof,id,nonce,publicKey)
        require(obj.text("id")==id && obj.text("state")==info.state && obj.text("channel")==info.channel && obj.text("platform")=="android")
        require(obj.text("product_id")==info.productID && obj.text("currency")=="CNY" && obj.number("amount_minor")==info.amountMinor)
        val checkout=obj["checkout"]?.jsonObject ?: error("购买信息不完整")
        val actual=MessageDigest.getInstance("SHA-256").digest((checkout.text("kind")+"\n"+checkout.text("value")).toByteArray()).joinToString(""){"%02x".format(it)}
        require(actual==info.checkoutHash) {"购买信息与签名不符"}
        return proof to info
    }
    fun access(receipts:List<ProOrderReceiptInfo>):ProPurchaseAccess {
        val groups=receipts.filter {it.scope.isNotEmpty()}.groupBy {it.scope}.values.map {it.maxBy {p->p.entitlementRevision}}
        if(receipts.any {it.scope.isEmpty()&&it.paid} || groups.any {it.permanent}) return ProPurchaseAccess(true,0)
        return ProPurchaseAccess(false,groups.maxOfOrNull {it.validUntil} ?: 0)
    }
    fun accepts(existing:List<ProOrderReceiptInfo>,incoming:ProOrderReceiptInfo):Boolean {
        val same=existing.firstOrNull {it.id==incoming.id}
        if(same!=null && (incoming.revision<same.revision || incoming.revision==same.revision&&incoming.state!=same.state || same.state=="REFUNDED"&&incoming.state!="REFUNDED" || same.productID!=incoming.productID || same.scope!=incoming.scope)) return false
        return incoming.scope.isEmpty() || existing.filter {it.scope==incoming.scope}.all {
            incoming.entitlementRevision>it.entitlementRevision || incoming.entitlementRevision==it.entitlementRevision&&incoming.permanent==it.permanent&&incoming.validUntil==it.validUntil
        }
    }
}
