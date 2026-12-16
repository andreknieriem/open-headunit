package com.andrerinas.openheadunit.connection.bluetooth.hzbhd

import com.andrerinas.openheadunit.connection.bluetooth.hzbhd.HzbhdBtServicePolicy.DeviceAction
import com.andrerinas.openheadunit.connection.bluetooth.hzbhd.HzbhdBtServicePolicy.Failure
import com.andrerinas.openheadunit.connection.bluetooth.hzbhd.HzbhdBtServicePolicy.Marker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HzbhdBtServicePolicyTest {

    private val phone = "AA:BB:CC:DD:EE:01"
    private val iae = "java.lang.IllegalArgumentException"
    private val enumMessage = "No enum constant com.hzbhd.X.DeviceAction.${HzbhdBtServicePolicy.PROBE_ACTION}"

    // probeVerdict

    @Test
    fun `probe passes on the exact enum refusal for the probe name`() {
        assertTrue(HzbhdBtServicePolicy.probeVerdict(iae, enumMessage).pass)
    }

    @Test
    fun `probe fails on another exception class`() {
        assertFalse(HzbhdBtServicePolicy.probeVerdict("java.lang.SecurityException", enumMessage).pass)
    }

    @Test
    fun `probe fails on a message without No enum constant`() {
        assertFalse(HzbhdBtServicePolicy.probeVerdict(iae, "bad value ${HzbhdBtServicePolicy.PROBE_ACTION}").pass)
    }

    @Test
    fun `probe fails on an enum refusal for another name`() {
        assertFalse(HzbhdBtServicePolicy.probeVerdict(iae, "No enum constant com.hzbhd.X.DeviceAction.CALL").pass)
    }

    @Test
    fun `probe fails when nothing was thrown`() {
        val verdict = HzbhdBtServicePolicy.probeVerdict(null, null)
        assertFalse(verdict.pass)
        assertTrue(verdict.reason.isNotBlank())
    }

    @Test
    fun `probe fails on a null message and on a remote crash`() {
        assertFalse(HzbhdBtServicePolicy.probeVerdict(iae, null).pass)
        assertFalse(HzbhdBtServicePolicy.probeVerdict("android.os.DeadObjectException", null).pass)
    }

    @Test
    fun `the probe name is no action we send`() {
        assertFalse(HzbhdBtServicePolicy.PROBE_ACTION in HzbhdBtServicePolicy.ALLOWED_ACTIONS)
    }

    @Test
    fun `a real action refused as unknown is told apart from other failures`() {
        assertTrue(HzbhdBtServicePolicy.isUnknownAction(iae, "No enum constant X.DISABLE_HFP"))
        assertFalse(HzbhdBtServicePolicy.isUnknownAction(iae, "other"))
        assertFalse(HzbhdBtServicePolicy.isUnknownAction("java.lang.IllegalStateException", "No enum constant X"))
        assertFalse(HzbhdBtServicePolicy.isUnknownAction(null, null))
    }

    // addresses

    @Test
    fun `normalizeAddress upper cases`() {
        assertEquals("AA:BB:CC:DD:EE:01", HzbhdBtServicePolicy.normalizeAddress("aa:bb:cc:dd:ee:01"))
    }

    @Test
    fun `normalizeAddress rejects a bad string`() {
        assertNull(HzbhdBtServicePolicy.normalizeAddress("not an address"))
        assertNull(HzbhdBtServicePolicy.normalizeAddress(""))
        assertNull(HzbhdBtServicePolicy.normalizeAddress(null))
    }

    @Test
    fun `mask keeps only the last two octets`() {
        assertEquals("**:**:**:**:EE:01", HzbhdBtServicePolicy.mask(phone))
        assertEquals("none", HzbhdBtServicePolicy.mask(""))
        assertEquals("none", HzbhdBtServicePolicy.mask(null))
    }

    // action lists

    private fun names(actions: List<DeviceAction>) = actions.map { it.name to it.address }

    @Test
    fun `beginActions covers the four combinations in order`() {
        assertEquals(emptyList<Pair<String, String>>(), names(HzbhdBtServicePolicy.beginActions(false, false, phone)))
        assertEquals(listOf("SET_AA_DEVICE" to phone), names(HzbhdBtServicePolicy.beginActions(true, false, phone)))
        assertEquals(
            listOf("DISABLE_HFP" to phone, "DISCONN_HFP" to phone),
            names(HzbhdBtServicePolicy.beginActions(false, true, phone))
        )
        assertEquals(
            listOf("SET_AA_DEVICE" to phone, "DISABLE_HFP" to phone, "DISCONN_HFP" to phone),
            names(HzbhdBtServicePolicy.beginActions(true, true, phone))
        )
    }

    @Test
    fun `endActions covers the four combinations in reverse`() {
        assertEquals(emptyList<Pair<String, String>>(), names(HzbhdBtServicePolicy.endActions(false, false, phone)))
        assertEquals(listOf("CLEAR_AA_DEVICE" to phone), names(HzbhdBtServicePolicy.endActions(true, false, phone)))
        assertEquals(
            listOf("ENABLE_HFP" to phone, "CONN_HFP" to phone),
            names(HzbhdBtServicePolicy.endActions(false, true, phone))
        )
        assertEquals(
            listOf("ENABLE_HFP" to phone, "CONN_HFP" to phone, "CLEAR_AA_DEVICE" to phone),
            names(HzbhdBtServicePolicy.endActions(true, true, phone))
        )
    }

    @Test
    fun `every action either list builds may be sent`() {
        for (raise in listOf(false, true)) for (keep in listOf(false, true)) {
            (HzbhdBtServicePolicy.beginActions(raise, keep, phone) + HzbhdBtServicePolicy.endActions(raise, keep, phone))
                .forEach { assertTrue(it.name, HzbhdBtServicePolicy.mayTransmit(it)) }
        }
    }

    @Test
    fun `mayTransmit refuses other actions and bad addresses`() {
        assertFalse(HzbhdBtServicePolicy.mayTransmit(DeviceAction("CALL", phone)))
        assertFalse(HzbhdBtServicePolicy.mayTransmit(DeviceAction("PAIR", phone)))
        assertFalse(HzbhdBtServicePolicy.mayTransmit(DeviceAction("UNPAIR", phone)))
        assertFalse(HzbhdBtServicePolicy.mayTransmit(DeviceAction(HzbhdBtServicePolicy.PROBE_ACTION, "")))
        assertFalse(HzbhdBtServicePolicy.mayTransmit(DeviceAction("ENABLE_HFP", "")))
        assertFalse(HzbhdBtServicePolicy.mayTransmit(DeviceAction("ENABLE_HFP", "aa:bb:cc:dd:ee:01")))
        assertFalse(HzbhdBtServicePolicy.mayTransmit(DeviceAction("SET_AA_DEVICE", "")))
        assertFalse(HzbhdBtServicePolicy.mayTransmit(DeviceAction("CLEAR_AA_DEVICE", "")))
        assertTrue(HzbhdBtServicePolicy.mayTransmit(DeviceAction("CLEAR_AA_DEVICE", phone)))
    }

    // marker and stale repair

    @Test
    fun `marker survives a round trip and a bad string reads as none`() {
        val marker = Marker(phone, bubble = true, hfp = false)
        assertEquals(marker, HzbhdBtServicePolicy.parseMarker(HzbhdBtServicePolicy.formatMarker(marker)))
        assertNull(HzbhdBtServicePolicy.parseMarker(null))
        assertNull(HzbhdBtServicePolicy.parseMarker("garbage"))
        assertNull(HzbhdBtServicePolicy.parseMarker("bad|1|1|s"))
        assertNull(HzbhdBtServicePolicy.parseMarker("$phone|1|1"))
        val owned = Marker(phone, bubble = true, hfp = true, session = "abc")
        assertEquals(owned, HzbhdBtServicePolicy.parseMarker(HzbhdBtServicePolicy.formatMarker(owned)))
    }

    @Test
    fun `a session clears only its own marker and repair treats other ids as stale`() {
        val stored = Marker(phone, bubble = true, hfp = false, session = "new")
        assertTrue(HzbhdBtServicePolicy.mayClear(stored, "new"))
        assertFalse(HzbhdBtServicePolicy.mayClear(stored, "old"))
        assertFalse(HzbhdBtServicePolicy.mayClear(null, "new"))
        assertTrue(HzbhdBtServicePolicy.isStale(stored, null))
        assertTrue(HzbhdBtServicePolicy.isStale(stored, "old"))
        assertFalse(HzbhdBtServicePolicy.isStale(stored, "new"))
    }

    @Test
    fun `repair keeps the marker on a failure that can pass and clears on a permanent one`() {
        assertTrue(HzbhdBtServicePolicy.clearAfterRepair(null))
        assertTrue(HzbhdBtServicePolicy.clearAfterRepair(Failure.DESCRIPTOR_MISMATCH))
        assertTrue(HzbhdBtServicePolicy.clearAfterRepair(Failure.PROBE_FAILED))
        assertTrue(HzbhdBtServicePolicy.clearAfterRepair(Failure.UNSUPPORTED))
        assertFalse(HzbhdBtServicePolicy.clearAfterRepair(Failure.NO_SERVICE))
        assertFalse(HzbhdBtServicePolicy.clearAfterRepair(Failure.ACTION_FAILED))
    }

    @Test
    fun `only a missing phone or Bluetooth is tried again at session start`() {
        assertTrue(HzbhdBtServicePolicy.retryBegin(Failure.NO_TARGET))
        assertTrue(HzbhdBtServicePolicy.retryBegin(Failure.REFUSED))
        assertFalse(HzbhdBtServicePolicy.retryBegin(Failure.NO_SERVICE))
        assertFalse(HzbhdBtServicePolicy.retryBegin(Failure.PROBE_FAILED))
        assertFalse(HzbhdBtServicePolicy.retryBegin(null))
    }

    @Test
    fun `describeDescriptor names a descriptor, a null answer and a failed read`() {
        assertEquals("com.x.IFoo", HzbhdBtServicePolicy.describeDescriptor("com.x.IFoo", null))
        assertEquals("none", HzbhdBtServicePolicy.describeDescriptor(null, null))
        assertEquals("no answer (DeadObjectException)", HzbhdBtServicePolicy.describeDescriptor(null, "DeadObjectException"))
    }

    @Test
    fun `describeDescriptor cuts a long descriptor`() {
        assertEquals(120, HzbhdBtServicePolicy.describeDescriptor("a".repeat(300), null).length)
    }

    @Test
    fun `the verdict lists the routes read on any failure`() {
        val routes = listOf("bindService" to "com.x.IFoo", "ServiceManager hzbhd_BtService" to "none")
        val list = " (bindService=com.x.IFoo, ServiceManager hzbhd_BtService=none)"
        assertEquals("hzbhd not used: the service has another interface$list",
            HzbhdBtServicePolicy.verdict(Failure.DESCRIPTOR_MISMATCH, routes, false))
        assertEquals("hzbhd not used: no phone to act on$list",
            HzbhdBtServicePolicy.verdict(Failure.NO_TARGET, routes, false))
        assertEquals("hzbhd not used: no hzbhd Bluetooth service answered",
            HzbhdBtServicePolicy.verdict(Failure.NO_SERVICE, emptyList(), false))
        assertEquals(list, HzbhdBtServicePolicy.routesText(routes))
        assertEquals("", HzbhdBtServicePolicy.routesText(emptyList()))
    }

    @Test
    fun `the verdict for success and for the silent hold`() {
        assertEquals("hzbhd in use", HzbhdBtServicePolicy.verdict(null, listOf("a" to "b"), false))
        assertEquals("hzbhd not used: no hzbhd Bluetooth service answered, silent hold on",
            HzbhdBtServicePolicy.verdict(Failure.NO_SERVICE, emptyList(), true))
    }

    @Test
    fun `settingsText names both settings`() {
        assertEquals("stay in Android Auto during calls on, keep calls on the phone on", HzbhdBtServicePolicy.settingsText(true, true))
        assertEquals("stay in Android Auto during calls on, keep calls on the phone off", HzbhdBtServicePolicy.settingsText(true, false))
        assertEquals("stay in Android Auto during calls off, keep calls on the phone on", HzbhdBtServicePolicy.settingsText(false, true))
        assertEquals("stay in Android Auto during calls off, keep calls on the phone off", HzbhdBtServicePolicy.settingsText(false, false))
    }

    @Test
    fun `markerFor reads which actions were sent`() {
        val sent = HzbhdBtServicePolicy.beginActions(true, true, phone)
        assertEquals(Marker(phone, bubble = true, hfp = true), HzbhdBtServicePolicy.markerFor(phone, sent))
        assertEquals(Marker(phone, bubble = true, hfp = false), HzbhdBtServicePolicy.markerFor(phone, sent.take(1)))
        assertNull(HzbhdBtServicePolicy.markerFor(phone, emptyList()))
    }

    @Test
    fun `staleRepair sends ENABLE_HFP and clears the bubble, never CONN_HFP`() {
        assertEquals(
            listOf("ENABLE_HFP" to phone, "CLEAR_AA_DEVICE" to phone),
            names(HzbhdBtServicePolicy.staleRepair(Marker(phone, bubble = true, hfp = true)))
        )
        assertEquals(
            listOf("ENABLE_HFP" to phone),
            names(HzbhdBtServicePolicy.staleRepair(Marker(phone, bubble = false, hfp = true)))
        )
        assertEquals(
            listOf("CLEAR_AA_DEVICE" to phone),
            names(HzbhdBtServicePolicy.staleRepair(Marker(phone, bubble = true, hfp = false)))
        )
        assertTrue(HzbhdBtServicePolicy.staleRepair(Marker(phone, bubble = false, hfp = false)).isEmpty())
    }

    // route

    @Test
    fun `vendor success means no hold`() {
        assertFalse(HzbhdBtServicePolicy.startHold(keepCalls = true, failure = null))
    }

    @Test
    fun `each failure kind means the hold when keep calls is on`() {
        for (failure in Failure.values()) {
            assertTrue(failure.name, HzbhdBtServicePolicy.startHold(keepCalls = true, failure = failure))
        }
    }

    @Test
    fun `raise alone never starts the hold`() {
        for (failure in Failure.values()) {
            assertFalse(failure.name, HzbhdBtServicePolicy.startHold(keepCalls = false, failure = failure))
        }
        assertFalse(HzbhdBtServicePolicy.startHold(keepCalls = false, failure = null))
    }

    @Test
    fun `hands-free is undone mid-session only when it ran and the setting went off`() {
        assertTrue(HzbhdBtServicePolicy.undoHfpNow(hfpRan = true, keepCalls = false))
        assertFalse(HzbhdBtServicePolicy.undoHfpNow(hfpRan = true, keepCalls = true))
        assertFalse(HzbhdBtServicePolicy.undoHfpNow(hfpRan = false, keepCalls = false))
    }

    @Test
    fun `the known names and constants are the ones the plan names`() {
        assertEquals("com.hzbhd.proxy.bluetooth.aidl.IBtManager", HzbhdBtServicePolicy.DESCRIPTOR)
        assertEquals(4, HzbhdBtServicePolicy.TRANSACTION_SEND_DEVICE_ACTION)
        assertNotNull(HzbhdBtServicePolicy.SERVICE_NAMES.firstOrNull { it == "hzbhd_BtService" })
        assertEquals(
            setOf("SET_AA_DEVICE", "CLEAR_AA_DEVICE", "DISABLE_HFP", "DISCONN_HFP", "ENABLE_HFP", "CONN_HFP"),
            HzbhdBtServicePolicy.ALLOWED_ACTIONS
        )
    }

    // IBtService, the newer interface: numbered actions on transaction 8

    @Test
    fun `each descriptor picks its dialect and an unknown one picks none`() {
        assertEquals(HzbhdBtServicePolicy.Dialect.NAMES, HzbhdBtServicePolicy.dialectOf("com.hzbhd.proxy.bluetooth.aidl.IBtManager"))
        assertEquals(HzbhdBtServicePolicy.Dialect.NUMBERS, HzbhdBtServicePolicy.dialectOf("com.hzbhd.proxy.bluetooth.aidl.IBtService"))
        assertNull(HzbhdBtServicePolicy.dialectOf("com.hzbhd.proxy.bluetooth.aidl.IBtOther"))
        assertNull(HzbhdBtServicePolicy.dialectOf(null))
    }

    @Test
    fun `the old interface still clears the Android Auto phone with an empty address`() {
        assertEquals(DeviceAction("SET_AA_DEVICE", ""), HzbhdBtServicePolicy.named(DeviceAction("CLEAR_AA_DEVICE", phone)))
        assertEquals(DeviceAction("SET_AA_DEVICE", phone), HzbhdBtServicePolicy.named(DeviceAction("SET_AA_DEVICE", phone)))
        assertEquals(DeviceAction("DISABLE_HFP", phone), HzbhdBtServicePolicy.named(DeviceAction("DISABLE_HFP", phone)))
    }

    @Test
    fun `the new interface sends only the bubble flag, as its DEVICE_ACTION number and an argument`() {
        // useAndroidAutoHfp is 9 in BtConstants.DEVICE_ACTION of the 2024-07 B200 service.
        assertEquals(9 to 1, HzbhdBtServicePolicy.numbered(DeviceAction("SET_AA_DEVICE", phone)))
        assertEquals(9 to 0, HzbhdBtServicePolicy.numbered(DeviceAction("CLEAR_AA_DEVICE", phone)))
        // Only the bubble flag can be read back, so hands-free actions never go out on unproven numbers.
        for (name in listOf("DISABLE_HFP", "ENABLE_HFP", "DISCONN_HFP", "CONN_HFP", "CALL")) {
            assertNull(name, HzbhdBtServicePolicy.numbered(DeviceAction(name, phone)))
        }
        assertEquals(8, HzbhdBtServicePolicy.TRANSACTION_V2_SEND_DEVICE_ACTION)
    }

    @Test
    fun `on the new interface keep calls adds no vendor action and the silent hold keeps calls`() {
        val numbers = HzbhdBtServicePolicy.Dialect.NUMBERS
        assertEquals(listOf("SET_AA_DEVICE" to phone), names(HzbhdBtServicePolicy.beginActions(true, true, phone, numbers)))
        assertTrue(HzbhdBtServicePolicy.beginActions(false, true, phone, numbers).isEmpty())
        assertTrue(HzbhdBtServicePolicy.startHold(keepCalls = true, failure = null, dialect = numbers))
        assertFalse(HzbhdBtServicePolicy.startHold(keepCalls = false, failure = null, dialect = numbers))
        assertFalse(HzbhdBtServicePolicy.startHold(keepCalls = true, failure = null, dialect = HzbhdBtServicePolicy.Dialect.NAMES))
    }

    @Test
    fun `the new interface passes the probe only when getBtAddress gives an address`() {
        assertTrue(HzbhdBtServicePolicy.addressProbeVerdict("00:00:46:BE:89:8D").pass)
        assertFalse(HzbhdBtServicePolicy.addressProbeVerdict(null).pass)
        assertFalse(HzbhdBtServicePolicy.addressProbeVerdict("").pass)
        assertFalse(HzbhdBtServicePolicy.addressProbeVerdict("[AA:BB]").pass)
    }

    @Test
    fun `the Android Auto flag is bit 13 of a known device's status`() {
        assertTrue(HzbhdBtServicePolicy.aaFlagSet(1 shl 13))
        assertTrue(HzbhdBtServicePolicy.aaFlagSet((1 shl 13) or 0x41))
        assertFalse(HzbhdBtServicePolicy.aaFlagSet(0x41))
        // An unknown device answers -1, every bit set: that is no proof the flag took.
        assertFalse(HzbhdBtServicePolicy.aaFlagSet(-1))
    }
}
