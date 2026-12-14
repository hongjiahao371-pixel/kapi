package kapi.ledger.auto

import org.junit.Assert.*
import org.junit.Test

class ReceiptLiveCompatibilityTest {
    @Test fun subBrandsTakePriorityOverSharedManufacturers() {
        assertEquals(ReceiptPhoneFamily.REALME, ReceiptPhoneFamily.detect("OPPO", "realme"))
        assertEquals(ReceiptPhoneFamily.ONEPLUS, ReceiptPhoneFamily.detect("OPPO", "OnePlus"))
        assertEquals(ReceiptPhoneFamily.XIAOMI, ReceiptPhoneFamily.detect("Xiaomi", "POCO"))
        assertEquals(ReceiptPhoneFamily.VIVO, ReceiptPhoneFamily.detect("vivo", "iQOO"))
        assertEquals(ReceiptPhoneFamily.HONOR, ReceiptPhoneFamily.detect("HONOR", "HONOR"))
        assertEquals(ReceiptPhoneFamily.OTHER, ReceiptPhoneFamily.detect("unknown", "unknown"))
    }
    @Test fun aBrandOrApprovedSceneAloneDoesNotUnlockVendorProtocol() {
        for (family in ReceiptPhoneFamily.entries) {
            assertFalse(ReceiptVendorApproval(false, "app", "scene", "scene").configured(family))
            assertFalse(ReceiptVendorApproval(true).configured(family))
        }
        assertFalse(ReceiptVendorApproval(true, "app").configured(ReceiptPhoneFamily.XIAOMI))
        assertTrue(ReceiptVendorApproval(true, "app", "approved_scene").configured(ReceiptPhoneFamily.XIAOMI))
        assertTrue(ReceiptVendorApproval(true, vivoScene="approved_scene").configured(ReceiptPhoneFamily.VIVO))
        assertFalse(ReceiptVendorApproval(true, "app", "scene", "scene").configured(ReceiptPhoneFamily.SAMSUNG))
    }
    @Test fun disabledNotificationsAndSystemPromotionAreDifferentStates() {
        val state=ReceiptLiveCapability(ReceiptPhoneFamily.SAMSUNG, false, true, true, false)
        assertTrue(state.explanation().startsWith("通知未开启"))
        assertTrue(state.copy(notificationsEnabled=true, promotionAllowed=false).explanation().startsWith("系统实况未开启"))
        assertTrue(state.copy(notificationsEnabled=true).explanation().startsWith("系统实况已开启"))
        assertFalse(state.copy(notificationsEnabled=true).explanation().contains("流体云"))
        assertTrue(state.copy(notificationsEnabled=true).explanation().contains("由手机和场景要求决定"))
    }
    @Test fun oldVendorRomsExplainApprovalAndKeepReviewAvailable() {
        for (family in listOf(ReceiptPhoneFamily.XIAOMI,ReceiptPhoneFamily.VIVO,ReceiptPhoneFamily.HONOR,ReceiptPhoneFamily.HUAWEI)) {
            val state=ReceiptLiveCapability(family,true,false,false,false)
            assertTrue(state.explanation().contains("厂商开放"))
            assertTrue(state.explanation().contains("正常核对"))
            assertTrue(state.copy(vendorConfigured=true).explanation().contains("仍需"))
        }
    }
}
