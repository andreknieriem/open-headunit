package com.andrerinas.openheadunit.connection.carplaynative.wireless

import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.Interface
import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.Pick
import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.Refusal
import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.StartTrigger
import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayWirelessLinkPolicyTest {

    private val wlan = Interface("wlan0", "192.168.1.50")
    private val ap = Interface("ap0", "192.168.43.1")
    private val rmnet = Interface("rmnet0", "10.20.30.40")

    private fun use(pick: Pick) = pick as Pick.Use
    private fun refusal(pick: Pick) = (pick as Pick.Refuse).refusal

    @Test
    fun `no password is refused, because iOS fails on an open network`() {
        assertEquals(Refusal.NO_PASSWORD, refusal(CarPlayWirelessLinkPolicy.pick("Home", "", "Home", "192.168.1.50", listOf(wlan))))
    }

    @Test
    fun `a blank name takes the joined network on the station interface`() {
        val pick = use(CarPlayWirelessLinkPolicy.pick("", "secret12", "Home", "192.168.1.50", listOf(wlan)))
        assertEquals("wlan0", pick.interfaceName)
        assertEquals("192.168.1.50", pick.ipv4)
        assertEquals("Home", pick.ssid)
        assertEquals("secret12", pick.passphrase)
        assertTrue(pick.station)
        assertEquals(Refusal.NO_SSID, refusal(CarPlayWirelessLinkPolicy.pick("", "secret12", null, "192.168.1.50", listOf(wlan))))
    }

    @Test
    fun `with station and hotspot both up the SSID decides the interface`() {
        assertEquals("wlan0", use(CarPlayWirelessLinkPolicy.pick("Home", "secret12", "Home", "192.168.1.50", listOf(ap, wlan))).interfaceName)
        val hotspot = use(CarPlayWirelessLinkPolicy.pick("CarHotspot", "secret12", "Home", "192.168.1.50", listOf(ap, wlan)))
        assertEquals("ap0", hotspot.interfaceName)
        assertEquals("192.168.43.1", hotspot.ipv4)
        assertFalse(hotspot.station)
    }

    @Test
    fun `an unknown joined SSID trusts the user's name on the station`() {
        assertEquals("wlan0", use(CarPlayWirelessLinkPolicy.pick("Home", "secret12", null, "192.168.1.50", listOf(wlan))).interfaceName)
    }

    @Test
    fun `an older unit's hotspot on wlan1 is the hotspot, not the station`() {
        val wlan1 = Interface("wlan1", "192.168.43.1")
        val alone = use(CarPlayWirelessLinkPolicy.pick("AndroidAP", "secret12", null, null, listOf(wlan1)))
        assertEquals("wlan1", alone.interfaceName)
        assertFalse(alone.station)
        val beside = use(CarPlayWirelessLinkPolicy.pick("AndroidAP", "secret12", "Home", "192.168.1.50", listOf(wlan, wlan1)))
        assertEquals("wlan1", beside.interfaceName)
        assertFalse(beside.station)
        assertEquals("wlan0", use(CarPlayWirelessLinkPolicy.pick("Home", "secret12", "Home", "192.168.1.50", listOf(wlan1, wlan))).interfaceName)
    }

    @Test
    fun `Android's station address int reads as dotted text, and 0 as none`() {
        assertEquals("192.168.1.50", CarPlayWirelessLinkPolicy.ipv4Text(0x3201a8c0))
        assertNull(CarPlayWirelessLinkPolicy.ipv4Text(0))
    }

    @Test
    fun `a name that matches nothing is refused`() {
        assertEquals(Refusal.NOT_ON_NETWORK, refusal(CarPlayWirelessLinkPolicy.pick("Office", "secret12", "Home", "192.168.1.50", listOf(wlan))))
    }

    @Test
    fun `a mobile or wired address never goes out`() {
        assertEquals(Refusal.NO_ADDRESS, refusal(CarPlayWirelessLinkPolicy.pick("Home", "secret12", null, null, listOf(rmnet))))
        assertEquals(Refusal.NO_ADDRESS, refusal(CarPlayWirelessLinkPolicy.pick("", "secret12", "Home", null, listOf(rmnet))))
    }

    @Test
    fun `the iPhone's own hotspot is refused with a reason`() {
        val onIphone = Interface("wlan0", "172.20.10.3")
        assertEquals(Refusal.IPHONE_HOTSPOT, refusal(CarPlayWirelessLinkPolicy.pick("", "secret12", "Ana's iPhone", "172.20.10.3", listOf(onIphone))))
        assertFalse(CarPlayWirelessLinkPolicy.isIphoneHotspot("172.20.10.16"))
        assertFalse(CarPlayWirelessLinkPolicy.isIphoneHotspot("172.20.100.3"))
    }

    @Test
    fun `Android's unknown SSID reads as none`() {
        assertNull(CarPlayWirelessLinkPolicy.stationSsid("<unknown ssid>"))
        assertNull(CarPlayWirelessLinkPolicy.stationSsid("\"\""))
        assertEquals("Home", CarPlayWirelessLinkPolicy.stationSsid("\"Home\""))
    }

    @Test
    fun `only the named link restarts on a WiFi join, and only when it is not listening`() {
        assertTrue(CarPlayWirelessLinkPolicy.restartsOnWifiJoin(CarPlayWirelessLink.NAMED_NETWORK, connected = true, listening = false, stoppedByUser = false, carPlayWanted = true))
        assertFalse(CarPlayWirelessLinkPolicy.restartsOnWifiJoin(CarPlayWirelessLink.WIFI_DIRECT, connected = true, listening = false, stoppedByUser = false, carPlayWanted = true))
        assertFalse(CarPlayWirelessLinkPolicy.restartsOnWifiJoin(CarPlayWirelessLink.NAMED_NETWORK, connected = true, listening = true, stoppedByUser = false, carPlayWanted = true))
        assertFalse(CarPlayWirelessLinkPolicy.restartsOnWifiJoin(CarPlayWirelessLink.NAMED_NETWORK, connected = false, listening = false, stoppedByUser = false, carPlayWanted = true))
        assertFalse(CarPlayWirelessLinkPolicy.restartsOnWifiJoin(CarPlayWirelessLink.NAMED_NETWORK, connected = true, listening = false, stoppedByUser = false, carPlayWanted = false))
    }

    @Test
    fun `a listener the user closed is not brought back by a WiFi join`() {
        assertFalse(CarPlayWirelessLinkPolicy.restartsOnWifiJoin(CarPlayWirelessLink.NAMED_NETWORK, connected = true, listening = false, stoppedByUser = true, carPlayWanted = true))
    }

    private fun step(
        trigger: StartTrigger, wanted: Boolean = true, listening: Boolean = false, live: Boolean = false,
        stoppedByUser: Boolean = false, androidAutoBusy: Boolean = false,
        linkChanged: Boolean = false, signerStale: Boolean = false,
    ) = CarPlayWirelessLinkPolicy.step(
        trigger, wanted, listening, live, stoppedByUser, androidAutoBusy, linkChanged, signerStale,
    )

    @Test
    fun `wireless CarPlay starts only when wanted and not already running`() {
        for (trigger in StartTrigger.values()) {
            assertEquals(Step.START, step(trigger))
            assertEquals(Step.CLOSE, step(trigger, wanted = false))
            // start() on a running manager nudges a reconnect.
            assertEquals(Step.NOTHING, step(trigger, listening = true))
            assertEquals(Step.NOTHING, step(trigger, live = true))
        }
    }

    @Test
    fun `CarPlay that is not wanted closes, whatever the listener does`() {
        for (trigger in StartTrigger.values()) {
            assertEquals(Step.CLOSE, step(trigger, wanted = false, listening = true))
            assertEquals(Step.CLOSE, step(trigger, wanted = false, listening = true, live = true))
            assertEquals(Step.CLOSE, step(trigger, wanted = false, androidAutoBusy = true, linkChanged = true))
        }
    }

    @Test
    fun `a user stop holds against a search and yields to the user`() {
        assertEquals(Step.NOTHING, step(StartTrigger.SEARCH, stoppedByUser = true))
        assertEquals(Step.START, step(StartTrigger.USER, stoppedByUser = true))
    }

    @Test
    fun `a late start under Android Auto is owed, not dropped`() {
        assertEquals(Step.OWE, step(StartTrigger.SEARCH, androidAutoBusy = true))
        assertEquals(Step.OWE, step(StartTrigger.USER, androidAutoBusy = true))
        // The launch start runs beside the Android Auto bring-up, as before.
        assertEquals(Step.START, step(StartTrigger.LAUNCH, androidAutoBusy = true))
    }

    @Test
    fun `a new signer restarts an idle listener and leaves a live session`() {
        assertEquals(Step.RESTART, step(StartTrigger.USER, listening = true, signerStale = true))
        assertEquals(Step.NOTHING, step(StartTrigger.USER, listening = true, live = true, signerStale = true))
        // Owed before any close: the old listener stays until Android Auto ends.
        assertEquals(Step.OWE, step(StartTrigger.USER, listening = true, signerStale = true, androidAutoBusy = true))
        assertEquals(Step.START, step(StartTrigger.USER, signerStale = true))
    }

    @Test
    fun `a changed link restarts a running listener, live or not`() {
        assertEquals(Step.RESTART, step(StartTrigger.USER, listening = true, linkChanged = true))
        assertEquals(Step.RESTART, step(StartTrigger.USER, listening = true, live = true, linkChanged = true))
        assertEquals(Step.RESTART, step(StartTrigger.USER, listening = true, linkChanged = true, androidAutoBusy = true))
        assertEquals(Step.START, step(StartTrigger.USER, linkChanged = true))
    }

    @Test
    fun `a late start holds for the driver prompt only while the prompt is still to come`() {
        fun holds(asksAlways: Boolean, trigger: StartTrigger, checked: Boolean) =
            CarPlayWirelessLinkPolicy.holdsForPrompt(asksAlways, trigger, checked, noPromptCame = false)
        for (trigger in listOf(StartTrigger.SEARCH, StartTrigger.USER)) {
            assertTrue(holds(true, trigger, false))
            assertFalse(holds(true, trigger, true))
        }
        // At launch the home can ask before the service is up, so the launch start holds as before.
        assertTrue(holds(true, StartTrigger.LAUNCH, true))
        assertFalse(holds(false, StartTrigger.LAUNCH, false))
    }

    @Test
    fun `no start holds for a driver prompt after a check that asked nothing`() {
        for (trigger in StartTrigger.values()) {
            assertFalse(CarPlayWirelessLinkPolicy.holdsForPrompt(true, trigger, true, noPromptCame = true))
        }
    }

    @Test
    fun `a failed start gets one more try, and only one`() {
        assertTrue(CarPlayWirelessLinkPolicy.triesStartAgain(started = false, secondTry = false, stoppedByUser = false))
        assertFalse(CarPlayWirelessLinkPolicy.triesStartAgain(started = false, secondTry = true, stoppedByUser = false))
        assertFalse(CarPlayWirelessLinkPolicy.triesStartAgain(started = true, secondTry = false, stoppedByUser = false))
        // A user stop overtakes a start, which then reports a failure.
        assertFalse(CarPlayWirelessLinkPolicy.triesStartAgain(started = false, secondTry = false, stoppedByUser = true))
    }

    @Test
    fun `the named link never asks the WiFi Direct resolver, and WiFi Direct never asks the named one`() {
        val named = CarPlayWirelessLinkPolicy.networkFor(CarPlayWirelessLink.NAMED_NETWORK, { error("WiFi Direct resolver") }) { "named" }
        assertEquals("named", named)
        val direct = CarPlayWirelessLinkPolicy.networkFor(CarPlayWirelessLink.WIFI_DIRECT, { "p2p" }) { error("named resolver") }
        assertEquals("p2p", direct)
    }

    @Test
    fun `an unknown stored id falls back to WiFi Direct`() {
        assertEquals(CarPlayWirelessLink.WIFI_DIRECT, CarPlayWirelessLink.byIdOrDefault(-1))
        assertEquals(CarPlayWirelessLink.NAMED_NETWORK, CarPlayWirelessLink.byIdOrDefault(1))
    }

    @Test
    fun `WiFi Direct picks only a p2p interface with both SSID and passphrase`() {
        val p2p = Interface("p2p0", "192.168.49.1")
        val pick = CarPlayWirelessLinkPolicy.pickWifiDirect("DIRECT-R8-OpenHU", "secret123", listOf(wlan, p2p))
        assertEquals("p2p0", pick?.interfaceName)
        assertEquals("192.168.49.1", pick?.ipv4)
        assertEquals("DIRECT-R8-OpenHU", pick?.ssid)
        assertEquals("secret123", pick?.passphrase)
        assertFalse(pick?.station ?: true)

        // Never fall back to the station Wi-Fi (wlan0) when p2p is absent or credentials are missing.
        assertNull(CarPlayWirelessLinkPolicy.pickWifiDirect("DIRECT-R8-OpenHU", "secret123", listOf(wlan)))
        assertNull(CarPlayWirelessLinkPolicy.pickWifiDirect("DIRECT-R8-OpenHU", "", listOf(wlan, p2p)))
        assertNull(CarPlayWirelessLinkPolicy.pickWifiDirect("DIRECT-R8-OpenHU", null, listOf(wlan, p2p)))
        assertNull(CarPlayWirelessLinkPolicy.pickWifiDirect("", "secret123", listOf(wlan, p2p)))
    }

    @Test
    fun `CarPlay waits for Native AA WiFi Direct only when Native AA owns the P2P group`() {
        assertTrue(CarPlayWirelessLinkPolicy.shouldWaitForNativeWifiDirect(true, true, true, true))
        assertFalse(CarPlayWirelessLinkPolicy.shouldWaitForNativeWifiDirect(false, true, true, true))
        assertFalse(CarPlayWirelessLinkPolicy.shouldWaitForNativeWifiDirect(true, false, true, true))
        assertFalse(CarPlayWirelessLinkPolicy.shouldWaitForNativeWifiDirect(true, true, false, true))
        assertFalse(CarPlayWirelessLinkPolicy.shouldWaitForNativeWifiDirect(true, true, true, false))
    }

    @Test
    fun `CarPlay removes the P2P group on stop only when it created it and Native AA is not sharing it`() {
        assertTrue(CarPlayWirelessLinkPolicy.shouldRemoveP2pGroupOnStop(ownsP2pGroup = true, nativeWifiDirectActive = false))
        assertFalse(CarPlayWirelessLinkPolicy.shouldRemoveP2pGroupOnStop(ownsP2pGroup = false, nativeWifiDirectActive = false))
        assertFalse(CarPlayWirelessLinkPolicy.shouldRemoveP2pGroupOnStop(ownsP2pGroup = true, nativeWifiDirectActive = true))
        assertFalse(CarPlayWirelessLinkPolicy.shouldRemoveP2pGroupOnStop(ownsP2pGroup = false, nativeWifiDirectActive = true))
    }
}
