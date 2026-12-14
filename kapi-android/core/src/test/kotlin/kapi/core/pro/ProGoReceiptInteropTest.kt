package kapi.core.pro

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ProGoReceiptInteropTest {
    @Test fun realGoIssuerSnapshotsVerifyOnAndroidAndRefundWinsAcrossOrders() {
        val text=checkNotNull(javaClass.getResourceAsStream("/term-go-vectors.json")).bufferedReader().use {it.readText()}
        val fixture=Json.parseToJsonElement(text).jsonObject;assertTrue(fixture.getValue("synthetic").jsonPrimitive.boolean)
        val pub=fixture.getValue("public_key").jsonPrimitive.content
        val verified=linkedMapOf<String,ProOrderReceiptInfo>()
        for(v in fixture.getValue("vectors").jsonArray.map {it.jsonObject}) {
            val name=v.getValue("name").jsonPrimitive.content;val id=v.getValue("id").jsonPrimitive.content;val nonce=v.getValue("nonce").jsonPrimitive.content
            val (_,info)=ProOrderReceipt.response(v.getValue("response").jsonPrimitive.content,id,nonce,pub)
            assertEquals(name,v.getValue("permanent").jsonPrimitive.boolean,info.permanent)
            assertEquals(name,v.getValue("valid_until").jsonPrimitive.long,info.validUntil)
            verified[name]=info
        }
        val paid=verified.getValue("monthly_paid");val renewal=verified.getValue("yearly_renewed");val refund=verified.getValue("all_refunded")
        assertTrue(ProOrderReceipt.accepts(listOf(paid),renewal))
        assertEquals(renewal.validUntil,ProOrderReceipt.access(listOf(paid,renewal)).validUntil)
        assertTrue(ProOrderReceipt.accepts(listOf(paid,renewal),refund))
        assertFalse(ProOrderReceipt.accepts(listOf(refund),paid))
        assertFalse(ProOrderReceipt.access(listOf(paid,renewal,refund)).active(refund.issuedAt))
        assertTrue(ProOrderReceipt.access(listOf(verified.getValue("lifetime_paid"))).permanent)
    }
}
