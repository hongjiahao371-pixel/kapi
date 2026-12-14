package kapi.core.pro

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.security.*
import java.util.Base64

class ProTermReceiptTest {
    private val pair=KeyPairGenerator.getInstance("EC").apply {initialize(256)}.generateKeyPair()
    private val pub=Base64.getEncoder().encodeToString(pair.public.encoded)
    private val id="a".repeat(32);private val nonce="b".repeat(32);private val scope="c".repeat(64)
    private fun signed(product:String=ProPolicy.offers[0].id,amount:Long=690,revision:Long=2,until:Long=1800000000,permanent:Boolean=false,order:String=id,grantRevision:Long=2,protocol:String="GZO2"):String {
        val bytes=buildJsonObject {put("id",order);put("state","PAID");put("revision",revision);put("nonce",nonce);put("channel","afdian");put("platform","android");put("product_id",product);put("currency","CNY");put("amount_minor",amount);put("permanent",permanent);put("checkout_sha256","d".repeat(64));put("scope",scope);put("issued_at",1790000000);put("valid_until",until);put("entitlement_revision",grantRevision)}.toString().toByteArray()
        val sig=Signature.getInstance("SHA256withECDSA").run {initSign(pair.private);update(bytes);sign()};val b=Base64.getUrlEncoder().withoutPadding()
        return protocol+"."+b.encodeToString(bytes)+"."+b.encodeToString(sig)
    }
    @Test fun signedTermExpiresAndCannotBeReinterpretedAsPermanentLegacy() {
        val p=ProOrderReceipt.verify(signed(),id,nonce,pub)
        assertFalse(p.permanent);assertTrue(ProOrderReceipt.access(listOf(p)).active(1799999999));assertFalse(ProOrderReceipt.access(listOf(p)).active(1800000000))
        assertTrue(runCatching{ProOrderReceipt.verify(signed(amount=9900),id,nonce,pub)}.isFailure)
        assertTrue(runCatching{ProOrderReceipt.verify(signed(protocol="GZO1"),id,nonce,pub)}.isFailure)
        assertTrue(runCatching{ProOrderReceipt.verify(signed(permanent=true),id,nonce,pub)}.isFailure)
    }
    @Test fun latestIdentitySnapshotOverridesAllOldOrdersWithoutAddingDays() {
        val first=ProOrderReceipt.verify(signed(),id,nonce,pub)
        val other="e".repeat(32)
        val renewed=ProOrderReceipt.verify(signed(order=other,grantRevision=4,until=1803000000),other,nonce,pub)
        assertTrue(ProOrderReceipt.accepts(listOf(first),renewed))
        assertEquals(1803000000,ProOrderReceipt.access(listOf(first,renewed,renewed)).validUntil)
        assertFalse(ProOrderReceipt.accepts(listOf(renewed),first))
        val refunded=ProOrderReceipt.verify(signed(order=other,revision=3,grantRevision=5,until=0),other,nonce,pub)
        assertEquals(0,ProOrderReceipt.access(listOf(first,renewed,refunded)).validUntil)
        assertFalse(ProOrderReceipt.accepts(listOf(refunded),renewed))
    }
}
