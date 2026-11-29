package com.foxhole.guard.router

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterManagementAccessTest {
    @Test fun pairedOfflineRouterCanAddAnotherOnWifiAndHidesAddOnMobile() {
        val router = RouterSavedSummary("home", 1, null, "192.168.1.1")
        val state =
            RouterControlState(
                stage = RouterControlStage.OFFLINE,
                entryAccess = RouterManagementAccess.UNAVAILABLE,
                savedRouters = listOf(router),
                selectedRouterId = router.id
            )
        assertTrue(state.showAddRouter(onMobile = false))
        assertTrue(state.canAddRouter)
        assertFalse(state.showAddRouter(onMobile = true))
        assertFalse(state.copy(entryAccess = RouterManagementAccess.MOBILE).showAddRouter(onMobile = false))
        assertFalse(state.copy(stage = RouterControlStage.CONNECTING).canAddRouter)
    }

    @Test fun cellularMessageRequiresCellularAndNoUsableRemoteRoute() {
        assertEquals(RouterManagementAccess.MOBILE, routerManagementAccess(false, false, false, false, cellular = true))
        assertEquals(RouterManagementAccess.UNAVAILABLE, routerManagementAccess(false, false, false, false))
        assertEquals(RouterManagementAccess.MOBILE, routerManagementAccess(true, false, false, false, cellular = true))
        assertEquals(RouterManagementAccess.REMOTE, routerManagementAccess(false, false, true, true, cellular = true))
    }

    @Test fun cellularWithoutPairedRemoteVpnDoesNotDiscover() {
        assertEquals(RouterManagementAccess.UNAVAILABLE, routerManagementAccess(false, false, false, false))
        val access = routerManagementAccess(false, false, true, false)
        assertEquals(RouterManagementAccess.VPN_ACTIVE, access)
        assertFalse(access.canDiscover)
    }

    @Test fun anotherWifiWithoutPairedRemoteVpnDoesNotDiscover() {
        assertEquals(RouterManagementAccess.UNAVAILABLE, routerManagementAccess(true, false, false, false))
        val access = routerManagementAccess(true, false, true, false)
        assertEquals(RouterManagementAccess.VPN_ACTIVE, access)
        assertFalse(access.canDiscover)
    }

    @Test fun authenticatedHomeWifiTakesPriorityWhileVpnIsActive() {
        assertEquals(RouterManagementAccess.LOCAL, routerManagementAccess(true, true, false, false))
        assertEquals(RouterManagementAccess.LOCAL, routerManagementAccess(true, true, true, false))
        assertEquals(RouterManagementAccess.LOCAL, routerManagementAccess(true, true, true, true))
    }

    @Test fun pairedRemoteVpnWorksOnCellularAndAnotherWifi() {
        assertEquals(RouterManagementAccess.REMOTE, routerManagementAccess(false, false, true, true))
        assertEquals(RouterManagementAccess.REMOTE, routerManagementAccess(true, false, true, true))
    }

    @Test fun accessHintsDoNotExposeWifiNames() {
        val hash = routerWifiIdentityHash(ByteArray(32) { 1 }, null, "Private home")!!
        assertTrue(hash.matches(Regex("[a-f0-9]{64}")))
        assertFalse(hash.contains("Private"))
        assertNotEquals(hash, routerWifiIdentityHash(ByteArray(32) { 2 }, null, "Private home"))
    }

    @Test fun renamedWifiRetainsBssidHint() {
        val credential = ByteArray(32) { 3 }
        assertEquals(
            routerWifiIdentityHash(credential, "10:20:30:40:50:60", "Old name"),
            routerWifiIdentityHash(credential, "10:20:30:40:50:60", "New name")
        )
    }

    @Test fun redactedWifiIdentityStaysUnknown() {
        assertNull(routerWifiIdentityHash(ByteArray(32), "02:00:00:00:00:00", "<unknown ssid>"))
        assertNull(routerWifiIdentityHash(ByteArray(32), null, null))
    }
}
