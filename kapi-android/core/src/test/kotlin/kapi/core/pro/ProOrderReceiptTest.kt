package kapi.core.pro

import java.security.*
import java.util.Base64
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ProOrderReceiptTest {
    private val pair=KeyPairGenerator.getInstance("EC").apply {initialize(256)}.generateKeyPair()
    private val pub=Base64.getEncoder().encodeToString(pair.public.encoded)
    private val id="a".repeat(32);private val nonce="b".repeat(32)
    private fun receipt(state:String="PAID",revision:Long=2,channel:String="wechat",price:Long=2990,challenge:String=nonce):String {
        val hash=MessageDigest.getInstance("SHA-256").digest("wechat_app\nfixture".toByteArray()).joinToString(""){"%02x".format(it)}
        val body=buildJsonObject {put("id",id);put("state",state);put("revision",revision);put("nonce",challenge);put("channel",channel);put("platform","android");put("product_id",ProPolicy.PRODUCT_ID);put("currency","CNY");put("amount_minor",price);put("permanent",true);put("checkout_sha256",hash)}.toString().toByteArray()
        val sig=Signature.getInstance("SHA256withECDSA").run {initSign(pair.private);update(body);sign()};val enc=Base64.getUrlEncoder().withoutPadding()
        return "GZO1."+enc.encodeToString(body)+"."+enc.encodeToString(sig)
    }
    private fun response(proof:String,state:String="PAID",value:String="fixture")=buildJsonObject {put("entitlement_proof",proof);put("id",id);put("state",state);put("channel","wechat");put("platform","android");put("product_id",ProPolicy.PRODUCT_ID);put("currency","CNY");put("amount_minor",2990);put("checkout",buildJsonObject {put("kind","wechat_app");put("value",value)})}.toString()
    @Test fun paidAndRefundedStatesNeedARealIssuerSignatureAndFreshChallenge() {
        assertTrue(ProOrderReceipt.response(response(receipt()),id,nonce,pub).second.paid)
        assertFalse(ProOrderReceipt.verify(receipt("REFUNDED",3),id,nonce,pub).paid)
        for(proof in listOf(receipt(challenge="c".repeat(32)),receipt(price=1),receipt(state="SUCCESS"),receipt(revision=0),receipt(channel="unknown"),"GZO1.invalid.invalid"))
            assertTrue(runCatching {ProOrderReceipt.response(response(proof),id,nonce,pub)}.isFailure)
        assertTrue(runCatching {ProOrderReceipt.response(response(receipt()),id,nonce)}.isFailure)
    }
    @Test fun afdianUsesTheSameSignedPriceAndNonceChecks(){
        assertEquals("afdian",ProOrderReceipt.verify(receipt(channel="afdian"),id,nonce,pub).channel)
    }
    @Test fun orderIdentityStateAndCheckoutCannotBeSwappedAfterSigning() {
        val proof=receipt()
        assertTrue(runCatching {ProOrderReceipt.response(response(proof),"c".repeat(32),nonce,pub)}.isFailure)
        assertTrue(runCatching {ProOrderReceipt.response(response(proof,"REFUNDED"),id,nonce,pub)}.isFailure)
        assertTrue(runCatching {ProOrderReceipt.response(response(proof,value="tampered"),id,nonce,pub)}.isFailure)
        assertEquals("PAID",ProOrderReceipt.verify(proof,id,publicKey=pub).state)
    }
}
