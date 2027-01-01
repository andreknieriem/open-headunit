package com.andrerinas.openheadunit.utils

import com.andrerinas.openheadunit.utils.HotspotDispatchPolicy.Method
import com.andrerinas.openheadunit.utils.HotspotDispatchPolicy.StartAbility
import com.andrerinas.openheadunit.utils.HotspotDispatchPolicy.StartPlan
import com.andrerinas.openheadunit.utils.HotspotDispatchPolicy.UpVerdict
import java.lang.reflect.InvocationTargetException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotDispatchPolicyTest {

    @Test
    fun `Android 11 and above with WRITE_SETTINGS tries TetheringManager then ConnectivityManager then LegacyWifiManager`() {
        val methods = HotspotDispatchPolicy.candidateMethods(sdkInt = 30, hasWriteSettings = true)
        assertEquals(
            listOf(Method.TETHERING_MANAGER, Method.CONNECTIVITY_MANAGER, Method.LEGACY_WIFI_MANAGER),
            methods
        )
    }

    @Test
    fun `Android 11 and above without WRITE_SETTINGS can only try official TetheringManager`() {
        val methods = HotspotDispatchPolicy.candidateMethods(sdkInt = 30, hasWriteSettings = false)
        assertEquals(
            listOf(Method.TETHERING_MANAGER),
            methods
        )
    }

    @Test
    fun `Android 10 and below with WRITE_SETTINGS falls back through ConnectivityManager and LegacyWifiManager`() {
        val methods = HotspotDispatchPolicy.candidateMethods(sdkInt = 29, hasWriteSettings = true)
        assertEquals(
            listOf(Method.CONNECTIVITY_MANAGER, Method.LEGACY_WIFI_MANAGER),
            methods
        )
    }

    @Test
    fun `Android 10 and below without WRITE_SETTINGS has no candidate start methods`() {
        val methods = HotspotDispatchPolicy.candidateMethods(sdkInt = 29, hasWriteSettings = false)
        assertTrue(methods.isEmpty())
    }

    @Test
    fun `shouldStopAfterAttempt stops fallback chain when an attempt succeeds to prevent duplicate calls`() {
        assertTrue(
            "Successful dispatch should immediately stop the fallback chain to prevent duplicate startTethering calls",
            HotspotDispatchPolicy.shouldStopAfterAttempt(attemptSucceeded = true)
        )
        assertFalse(
            "Failed dispatch should allow the fallback chain to continue to the next method",
            HotspotDispatchPolicy.shouldStopAfterAttempt(attemptSucceeded = false)
        )
    }

    @Test
    fun `the probe applies only on Android 7, where ConnectivityManager is the start route`() {
        assertFalse(HotspotDispatchPolicy.probeApplies(23, true))
        assertTrue(HotspotDispatchPolicy.probeApplies(24, true))
        assertTrue(HotspotDispatchPolicy.probeApplies(25, true))
        assertFalse(HotspotDispatchPolicy.probeApplies(26, true))
        assertFalse(HotspotDispatchPolicy.probeApplies(34, true))
        assertFalse(HotspotDispatchPolicy.probeApplies(25, false))
    }

    @Test
    fun `a SecurityException, bare or wrapped, means cannot`() {
        assertEquals(StartAbility.CANNOT, HotspotDispatchPolicy.startAbility(SecurityException("query user")))
        assertEquals(
            StartAbility.CANNOT,
            HotspotDispatchPolicy.startAbility(InvocationTargetException(SecurityException("query user")))
        )
    }

    @Test
    fun `any other result or error is not known`() {
        assertEquals(StartAbility.NOT_KNOWN, HotspotDispatchPolicy.startAbility(null))
        assertEquals(StartAbility.NOT_KNOWN, HotspotDispatchPolicy.startAbility(NoSuchMethodException()))
        assertEquals(
            StartAbility.NOT_KNOWN,
            HotspotDispatchPolicy.startAbility(InvocationTargetException(IllegalStateException()))
        )
    }

    @Test
    fun `a unit that cannot start keeps a good access point and refuses after a block`() {
        assertEquals(StartPlan.ALREADY_UP, HotspotDispatchPolicy.beforeStart(StartAbility.CANNOT, false, true, true))
        assertEquals(StartPlan.ALREADY_UP, HotspotDispatchPolicy.beforeStart(StartAbility.CANNOT, true, true, null))
        assertEquals(StartPlan.TRY, HotspotDispatchPolicy.beforeStart(StartAbility.CANNOT, false, false, null))
        assertEquals(StartPlan.REFUSE, HotspotDispatchPolicy.beforeStart(StartAbility.CANNOT, true, false, null))
        assertEquals(StartPlan.REFUSE, HotspotDispatchPolicy.beforeStart(StartAbility.CANNOT, true, true, false))
    }

    @Test
    fun `a unit not known to refuse always tries, whatever was blocked before`() {
        assertEquals(StartPlan.TRY, HotspotDispatchPolicy.beforeStart(StartAbility.NOT_KNOWN, true, true, true))
        assertEquals(StartPlan.TRY, HotspotDispatchPolicy.beforeStart(StartAbility.NOT_KNOWN, true, false, null))
    }

    @Test
    fun `a unit not known to refuse accepts any access point that is up, as before`() {
        for (addressed in listOf(true, false, null)) {
            for (stillUp in listOf(true, false)) {
                assertEquals(UpVerdict.ACCEPT, HotspotDispatchPolicy.afterUp(StartAbility.NOT_KNOWN, addressed, stillUp))
            }
        }
    }

    @Test
    fun `a unit that cannot start needs an address, and unreadable interfaces are not a failure`() {
        assertEquals(UpVerdict.ACCEPT, HotspotDispatchPolicy.afterUp(StartAbility.CANNOT, true, true))
        assertEquals(UpVerdict.ACCEPT, HotspotDispatchPolicy.afterUp(StartAbility.CANNOT, null, true))
        assertEquals(UpVerdict.SWITCH_OFF_AND_BLOCK, HotspotDispatchPolicy.afterUp(StartAbility.CANNOT, false, true))
    }

    @Test
    fun `an access point that fell while its address was awaited is a plain failure, not a block`() {
        assertEquals(UpVerdict.FAIL, HotspotDispatchPolicy.afterUp(StartAbility.CANNOT, false, false))
    }
}
