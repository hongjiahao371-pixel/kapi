package kapi.core.pro

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class ProOrderActivationTest {
    private val id="a".repeat(32)
    private val key=KeyPairGenerator.getInstance("EC").apply {initialize(256)}.generateKeyPair()
    private val pub=Base64.getEncoder().encodeToString(key.public.encoded)
    private fun license(order:String=id):String {
        val body="""{"id":"order-$order","holder":"合成用户","product":"guizhang-pro","permanent":true}""".toByteArray()
        val signature=Signature.getInstance("SHA256withECDSA").run {initSign(key.private);update(body);sign()};val b64=Base64.getUrlEncoder().withoutPadding()
        return "GZ1."+b64.encodeToString(body)+"."+b64.encodeToString(signature)
    }
    private fun response(code:String=license()):String=buildJsonObject {put("id",id);put("product_id",ProPolicy.PRODUCT_ID);put("state","PAID");put("currency","CNY");put("amount_minor",2990);put("activation_code",code)}.toString()
    @Test fun exactPaidOrderAndSignedEntitlementAreBothRequired() {
        val code=license();assertEquals(code,ProOrderActivation.code(response(code),id,pub))
        assertTrue(runCatching {ProOrderActivation.code(response(code),id)}.isFailure)
        for(value in listOf(response().replace("PAID","CREATED"),response().replace("PAID","REFUNDED"),response().replace("2990","1"),response().replace("CNY","USD"),response().replace(ProPolicy.PRODUCT_ID,"other"),response(license("b".repeat(32))),response("paid=true")))
            assertTrue(value,runCatching {ProOrderActivation.code(value,id,pub)}.isFailure)
    }
    @Test fun catalogueChangesNeverChangeLegacyMigrationVersionOrFreeSafety() {
        assertEquals(1,ProPolicy.VERSION);assertEquals(2990L,ProPolicy.PRICE_MINOR);assertEquals(10,ProPolicy.premium.size)
        assertEquals(10,ProPolicy.featuresFor("android").size);assertEquals(3,ProPolicy.featuresFor("nas").size)
        assertTrue(ProPolicy.allows("data_access",false));assertTrue(ProPolicy.allows("backup",false));assertTrue(ProPolicy.allows("nas_sync",false));assertFalse(ProPolicy.PAYMENTS_ENABLED)
    }
}
