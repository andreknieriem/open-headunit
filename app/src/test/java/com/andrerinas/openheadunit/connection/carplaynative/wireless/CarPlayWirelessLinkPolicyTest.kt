package com.andrerinas.openheadunit.connection.carplaynative.wireless

import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.Interface
import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.Pick
import com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLinkPolicy.Refusal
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

    @Test
    fun `the named link never asks the WiFi Direct resolver, and WiFi Direct never asks the named one`() {
        val named = CarPlayWirelessLinkPolicy.networkFor(CarPlayWirelessLink.NAMED_NETWORK, { error("WiFi Direct resolver") }) { "named" }
        assertEquals("named", named)
        val direct = CarPlayWirelessLinkPolicy.networkFor(CarPlayWirelessLink.WIFI_DIRECT, { "p2p" }) { error("named resolver") }
        assertEquals("p2p", direct)
    }

    @Test
    fun `EXISTING_WIFI allows open shared LAN networks and rejects iPhone hotspot`() {
        val open = use(CarPlayWirelessLinkPolicy.pick("CafeWifi", "", "CafeWifi", "192.168.1.50", listOf(wlan), allowOpen = true))
        assertEquals("wlan0", open.interfaceName)
        assertEquals("192.168.1.50", open.ipv4)
        assertEquals("CafeWifi", open.ssid)
        assertEquals("", open.passphrase)
        assertTrue(open.station)

        val autoOpen = use(CarPlayWirelessLinkPolicy.pick("", "", "SharedLan", "192.168.1.50", listOf(wlan), allowOpen = true))
        assertEquals("SharedLan", autoOpen.ssid)
        assertEquals("", autoOpen.passphrase)

        val onIphone = Interface("wlan0", "172.20.10.3")
        assertEquals(Refusal.IPHONE_HOTSPOT, refusal(CarPlayWirelessLinkPolicy.pick("", "", "Ana's iPhone", "172.20.10.3", listOf(onIphone), allowOpen = true)))
    }

    @Test
    fun `an unknown stored id falls back to WiFi Direct`() {
        assertEquals(CarPlayWirelessLink.WIFI_DIRECT, CarPlayWirelessLink.byIdOrDefault(-1))
        assertEquals(CarPlayWirelessLink.NAMED_NETWORK, CarPlayWirelessLink.byIdOrDefault(1))
        assertEquals(CarPlayWirelessLink.EXISTING_WIFI, CarPlayWirelessLink.byIdOrDefault(2))
        assertTrue(CarPlayWirelessLinkPolicy.restartsOnWifiJoin(CarPlayWirelessLink.EXISTING_WIFI, connected = true, listening = false, stoppedByUser = false, carPlayWanted = true))
        assertEquals("named", CarPlayWirelessLinkPolicy.networkFor(CarPlayWirelessLink.EXISTING_WIFI, { error("WiFi Direct resolver") }) { "named" })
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
