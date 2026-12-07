package com.andrerinas.openheadunit.connection.self

import com.andrerinas.openheadunit.connection.self.SelfLaunchRoutePolicy.AaRoleReads
import com.andrerinas.openheadunit.utils.ConnectionIssue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfLaunchRoutePolicyTest {

    @Test
    fun `17_4 and later take the head unit server route`() {
        for (v in listOf("17.4.0", "17.8.163804-release", "18.0", "17.10.1")) {
            assertEquals(v, SelfLaunchPath.HEADUNIT_SERVER, SelfLaunchRoutePolicy.pathFor(aaInstalled = true, aaVersionName = v))
        }
    }

    @Test
    fun `below 17_4 takes the legacy route`() {
        for (v in listOf("17.3.662864", "16.9.1")) {
            assertEquals(v, SelfLaunchPath.LEGACY, SelfLaunchRoutePolicy.pathFor(aaInstalled = true, aaVersionName = v))
        }
    }

    @Test
    fun `a version we cannot read keeps the route that has the VPN`() {
        for (v in listOf(null, "", "abc")) {
            assertEquals(v, SelfLaunchPath.LEGACY, SelfLaunchRoutePolicy.pathFor(aaInstalled = true, aaVersionName = v))
        }
    }

    @Test
    fun `no Android Auto gives no route whatever the version`() {
        for (v in listOf("18.0", "17.3.1", "", null)) {
            assertNull(v, SelfLaunchRoutePolicy.pathFor(aaInstalled = false, aaVersionName = v))
        }
    }

    @Test
    fun `no Android Auto never needs a VPN`() {
        assertFalse(SelfLaunchRoutePolicy.needsDummyVpn(null, offline = true, vpnAvailable = true))
    }

    @Test
    fun `only an offline legacy start with a VPN needs one`() {
        assertTrue(SelfLaunchRoutePolicy.needsDummyVpn(SelfLaunchPath.LEGACY, offline = true, vpnAvailable = true))
        assertFalse(SelfLaunchRoutePolicy.needsDummyVpn(SelfLaunchPath.HEADUNIT_SERVER, offline = true, vpnAvailable = true))
        assertFalse(SelfLaunchRoutePolicy.needsDummyVpn(SelfLaunchPath.LEGACY, offline = false, vpnAvailable = true))
        assertFalse(SelfLaunchRoutePolicy.needsDummyVpn(SelfLaunchPath.LEGACY, offline = true, vpnAvailable = false))
    }

    @Test
    fun `an online start never needs a VPN`() {
        for (path in SelfLaunchPath.entries) {
            assertFalse(SelfLaunchRoutePolicy.needsDummyVpn(path, offline = false, vpnAvailable = true))
        }
    }

    private val granted = AaRoleReads(profileGranted = true, selfManagedGranted = true, aaUpdateTime = 100L)
    private val bothDenied = AaRoleReads(false, false, 100L)
    private val role = ConnectionIssue.AA_LACKS_PROJECTION_ROLE
    private val deaf = ConnectionIssue.HEADUNIT_SERVER_NOT_ANSWERING

    @Test
    fun `below API 33 Android Auto never lacks the projection role`() {
        for (sdk in listOf(16, 21, 32)) {
            assertFalse(sdk.toString(), SelfLaunchRoutePolicy.lacksProjectionRole(sdk, bothDenied))
        }
    }

    @Test
    fun `both permissions granted is not a missing role`() {
        for (sdk in listOf(33, 34, 36)) {
            assertFalse(sdk.toString(), SelfLaunchRoutePolicy.lacksProjectionRole(sdk, granted))
        }
    }

    @Test
    fun `either permission denied is a missing role from API 33`() {
        for (sdk in listOf(33, 36)) {
            for (reads in listOf(AaRoleReads(true, false, 1L), AaRoleReads(false, true, 1L), bothDenied)) {
                assertTrue("$sdk $reads", SelfLaunchRoutePolicy.lacksProjectionRole(sdk, reads))
            }
        }
    }

    @Test
    fun `no reads give no role verdict`() {
        assertFalse(SelfLaunchRoutePolicy.lacksProjectionRole(36, null))
    }

    @Test
    fun `a session formed under the same install and API counts`() {
        assertTrue(SelfLaunchRoutePolicy.formedBefore(granted, 34, 100L, 34))
    }

    @Test
    fun `an Android Auto update or a new API level forgets the session`() {
        assertFalse(SelfLaunchRoutePolicy.formedBefore(granted, 34, 99L, 34))
        assertFalse(SelfLaunchRoutePolicy.formedBefore(granted, 35, 100L, 34))
    }

    @Test
    fun `nothing stored means no session before`() {
        assertFalse(SelfLaunchRoutePolicy.formedBefore(AaRoleReads(true, true, 0L), 34, 0L, 34))
        assertFalse(SelfLaunchRoutePolicy.formedBefore(null, 34, 100L, 34))
    }

    @Test
    fun `a first Self Mode server failure names the role, silent or not`() {
        for (silent in listOf(true, false)) {
            assertEquals(role, SelfLaunchRoutePolicy.failureRecord("127.0.0.1:5277", true, silent, true, false))
        }
    }

    @Test
    fun `a unit that formed a session keeps the deaf-server record`() {
        assertEquals(deaf, SelfLaunchRoutePolicy.failureRecord("127.0.0.1:5277", true, true, true, true))
        assertNull(SelfLaunchRoutePolicy.failureRecord("127.0.0.1:5277", true, false, true, true))
    }

    @Test
    fun `with the role in place the Self Mode server keeps today's records`() {
        assertEquals(deaf, SelfLaunchRoutePolicy.failureRecord("127.0.0.1:5277", true, true, false, false))
        assertNull(SelfLaunchRoutePolicy.failureRecord("127.0.0.1:5277", true, false, false, false))
    }

    @Test
    fun `a remote phone on 5277 keeps today's record whatever the reads`() {
        assertEquals(deaf, SelfLaunchRoutePolicy.failureRecord("192.168.43.1:5277", false, true, true, false))
        assertNull(SelfLaunchRoutePolicy.failureRecord("192.168.43.1:5277", false, false, true, false))
    }

    @Test
    fun `only the 5277 endpoint raises anything`() {
        for (endpoint in listOf("127.0.0.1:5288", "127.0.0.1:41234", null)) {
            for (silent in listOf(true, false)) {
                assertNull("$endpoint $silent", SelfLaunchRoutePolicy.failureRecord(endpoint, true, silent, true, false))
            }
        }
    }
}
