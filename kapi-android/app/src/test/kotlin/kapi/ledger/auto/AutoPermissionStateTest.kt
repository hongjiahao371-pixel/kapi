package kapi.ledger.auto

import org.junit.Assert.*
import org.junit.Test

class AutoPermissionStateTest {
    private fun state(connected: Boolean = false, secure: Boolean? = false,
                      manager: Boolean? = false, master: Boolean? = true,
                      other: Boolean = false) = AutoPermissionState(connected, secure, manager, master, other)

    @Test fun grantedPermissionAloneDoesNotMeanServiceIsRunning() {
        val s = state(secure = true)
        assertTrue(s.accessibilityGranted)
        assertFalse(s.accessibilityLive)
        assertEquals(AutoPermissionState.Status.DISCONNECTED, s.status)
        assertTrue(s.explain().contains("已开启授权"))
    }
    @Test fun realBindingWinsOverStaleMasterAndEmptyLists() {
        val s = state(connected = true, master = false)
        assertTrue(s.accessibilityGranted)
        assertTrue(s.anythingWorks)
        assertEquals("已连接", s.label)
    }
    @Test fun realBindingWinsOverDeniedOrMissingQueries() {
        val s = state(connected = true, master = null, secure = null, manager = null)
        assertTrue(s.accessibilityLive)
        assertEquals(AutoPermissionState.Status.CONNECTED, s.status)
    }
    @Test fun frameworkSelectionRescuesSecureQueryFalseNegative() {
        val s = state(manager = true, master = false)
        assertTrue(s.accessibilityGranted)
        assertFalse(s.accessibilityLive)
        assertEquals(AutoPermissionState.Status.DISCONNECTED, s.status)
    }
    @Test fun missingMasterDoesNotEraseExactServiceSelection() {
        val s = state(secure = true, master = null)
        assertTrue(s.accessibilityGranted)
        assertEquals(AutoPermissionState.Status.DISCONNECTED, s.status)
    }
    @Test fun staleSelectedListWithMasterOffIsPausedNotRunningOrUnauthorised() {
        val s = state(secure = true, master = false)
        assertTrue(s.accessibilityGranted)
        assertFalse(s.anythingWorks)
        assertEquals(AutoPermissionState.Status.SYSTEM_PAUSED, s.status)
    }
    @Test fun anotherServiceIsNotOurPermissionEvenWhenMasterIsOn() {
        val s = state()
        assertFalse(s.accessibilityGranted)
        assertEquals(AutoPermissionState.Status.NOT_GRANTED, s.status)
    }
    @Test fun failedQueriesAreNotReportedAsOff() {
        for (s in listOf(state(secure = null), state(manager = null), state(secure = null, manager = null))) {
            assertFalse(s.accessibilityLive)
            assertEquals(AutoPermissionState.Status.UNKNOWN, s.status)
            assertFalse(s.explain().contains("尚未检测"))
        }
    }
    @Test fun onePositiveSelectionSurvivesOtherQueryFailure() {
        for (s in listOf(state(secure = true, manager = null), state(secure = null, manager = true))) {
            assertTrue(s.accessibilityGranted)
            assertEquals(AutoPermissionState.Status.DISCONNECTED, s.status)
        }
    }
    @Test fun anotherInstallationNeverGrantsThisInstallation() {
        val s = state(other = true)
        assertFalse(s.accessibilityGranted)
        assertFalse(s.anythingWorks)
        assertTrue(s.explain().contains("另一个归账"))
    }
    @Test fun disconnectedCallbackClearsLiveStatusWithoutRevokingPermission() {
        val s = state(connected = true, secure = true).copy(accessibilityConnected = false)
        assertTrue(s.accessibilityGranted)
        assertFalse(s.accessibilityLive)
        assertEquals(AutoPermissionState.Status.DISCONNECTED, s.status)
    }
    @Test fun ordinaryGrantConnectRevokeCycle() {
        assertEquals(AutoPermissionState.Status.NOT_GRANTED, state().status)
        assertEquals(AutoPermissionState.Status.DISCONNECTED, state(secure = true).status)
        assertEquals(AutoPermissionState.Status.CONNECTED, state(true, true, true).status)
        assertEquals(AutoPermissionState.Status.NOT_GRANTED, state(master = false).status)
    }
}
