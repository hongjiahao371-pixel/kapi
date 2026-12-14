package kapi.core.pro

import org.junit.Assert.*
import org.junit.Test

class ProPolicyTest {
    @Test fun threeTierPricesAreClosedAndDoNotChangeLegacyReceipts() {
        assertEquals(listOf(690L,6900L,9900L),ProPolicy.offers.map {it.amountMinor})
        assertEquals(listOf(31,365,0),ProPolicy.offers.map {it.durationDays})
        assertEquals(listOf(false,false,true),ProPolicy.offers.map {it.permanent})
        assertTrue(ProPolicy.offers.none {it.id==ProPolicy.PRODUCT_ID})
        assertFalse(ProPolicy.PRICING_CHECKOUT_READY)
        assertEquals(2990L,ProPolicy.PRICE_MINOR)
        assertEquals(1,ProPolicy.VERSION)
    }
    @Test fun freeDataSafetyAndRecognitionRemainAvailable() {
        for(feature in ProPolicy.free.keys) assertTrue(feature,ProPolicy.allows(feature,false))
        assertFalse(ProPolicy.PAYMENTS_ENABLED)
    }
    @Test fun premiumAndUnknownFeaturesFailClosed() {
        for(feature in ProPolicy.premium.keys) {
            assertFalse(feature,ProPolicy.allows(feature,false))
            assertTrue(feature,ProPolicy.allows(feature,true))
            assertTrue(runCatching {ProPolicy.require(feature,false)}.isFailure)
        }
        assertFalse(ProPolicy.allows("unknown",true))
    }
}
