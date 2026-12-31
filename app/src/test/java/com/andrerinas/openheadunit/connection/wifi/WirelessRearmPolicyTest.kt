package com.andrerinas.openheadunit.connection.wifi

import com.andrerinas.openheadunit.connection.wifi.modes.helper.HelperStrategy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeStrategy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessRearmPolicyTest {

    private fun config(
        mode: WifiLauncherMode = WifiLauncherMode.NATIVE,
        helper: HelperStrategy = HelperStrategy.NEARBY_DEVICES,
        native: NativeStrategy = NativeStrategy.WIFI_DIRECT,
        systemHotspot: Boolean = false,
        bluetoothService: String = "bluetooth_manager",
        wirelessSelected: Boolean = true,
        band: Int = 0,
        channel: Int = 0,
        zbtTransport: Boolean = false,
        blinkTransport: Boolean = false,
        zjSocketTransport: Boolean = false,
        sudingTransport: Boolean = false,
        ignoreExternalBt: Boolean = false,
        esp32Relay: Boolean = false,
        autoEnableHotspot: Boolean = false,
        insecureRfcomm: Boolean = false,
        hotspotWifiOff: Boolean = false,
    ) = WirelessRearmPolicy.Config(
        wifiConnectionMode = mode,
        helperConnectionStrategy = helper,
        nativeApStrategy = native,
        useSystemHotspot = systemHotspot,
        hotspotWifiOff = hotspotWifiOff,
        bluetoothManagerServiceName = bluetoothService,
        wirelessSelected = wirelessSelected,
        wifiDirectBand = band,
        fiveGhzChannel = channel,
        externalBtZbtTransport = zbtTransport,
        externalBtBlinkTransport = blinkTransport,
        externalBtZjSocketTransport = zjSocketTransport,
        externalBtSudingTransport = sudingTransport,
        nativeAaIgnoreExternalBt = ignoreExternalBt,
        esp32Relay = esp32Relay,
        autoEnableHotspot = autoEnableHotspot,
        insecureAaRfcommListener = insecureRfcomm,
    )

    @Test
    fun `an unchanged configuration re-arms nothing`() {
        assertFalse(WirelessRearmPolicy.requiresRearm(config(), config()))
    }

    @Test
    fun `changing automatic Bluetooth startup re-arms the wireless launcher`() {
        val before = config()
        assertTrue(WirelessRearmPolicy.requiresRearm(before, before.copy(nativeAaEnableBluetooth = true)))
    }

    @Test
    fun `the wireless mode re-arms`() {
        assertTrue(
            WirelessRearmPolicy.requiresRearm(config(), config(mode = WifiLauncherMode.HELPER))
        )
    }

    @Test
    fun `the helper strategy re-arms`() {
        assertTrue(
            WirelessRearmPolicy.requiresRearm(config(), config(helper = HelperStrategy.WIFI_DIRECT))
        )
    }

    /** The one that was missing: a saved hotspot left the launcher hosting a P2P group. */
    @Test
    fun `the native transport re-arms`() {
        assertTrue(
            WirelessRearmPolicy.requiresRearm(config(), config(native = NativeStrategy.HOTSPOT))
        )
    }

    /** The remedy the local hotspot's failure banner names has to reach the launcher by itself. */
    @Test
    fun `the system hotspot choice re-arms in both directions`() {
        val local = config(native = NativeStrategy.HOTSPOT)
        val system = config(native = NativeStrategy.HOTSPOT, systemHotspot = true)
        assertTrue(WirelessRearmPolicy.requiresRearm(local, system))
        assertTrue(WirelessRearmPolicy.requiresRearm(system, local))
        assertFalse(WirelessRearmPolicy.requiresRearm(system, config(native = NativeStrategy.HOTSPOT, systemHotspot = true)))
    }

    @Test
    fun `the Wi-Fi off row alone re-arms in both directions`() {
        val on = config(native = NativeStrategy.HOTSPOT, hotspotWifiOff = true)
        val off = config(native = NativeStrategy.HOTSPOT)
        assertTrue(WirelessRearmPolicy.requiresRearm(off, on))
        assertTrue(WirelessRearmPolicy.requiresRearm(on, off))
    }

    @Test
    fun `the Bluetooth service name re-arms`() {
        assertTrue(
            WirelessRearmPolicy.requiresRearm(config(), config(bluetoothService = "syu_bt"))
        )
    }

    /** Unchecking WiFi in Connection mode has to reach the running stack, not wait for a restart. */
    @Test
    fun `dropping wireless from the chosen connection modes re-arms`() {
        assertTrue(
            WirelessRearmPolicy.requiresRearm(config(), config(wirelessSelected = false))
        )
    }

    /**
     * The six below were applied only as a side effect of the settings screen closing, which used
     * to re-arm unconditionally. Saving them now has to ask for the re-arm itself.
     */
    @Test
    fun `the WiFi Direct band re-arms`() {
        assertTrue(WirelessRearmPolicy.requiresRearm(config(), config(band = 2)))
    }

    @Test
    fun `the 5 GHz channel re-arms`() {
        assertTrue(WirelessRearmPolicy.requiresRearm(config(), config(channel = 149)))
    }

    @Test
    fun `the external Bluetooth module transport re-arms`() {
        assertTrue(WirelessRearmPolicy.requiresRearm(config(), config(zbtTransport = true)))
        assertTrue(WirelessRearmPolicy.requiresRearm(config(), config(sudingTransport = true)))
    }

    @Test
    fun `the ZJ socket transport re-arms`() {
        assertTrue(WirelessRearmPolicy.requiresRearm(config(), config(zjSocketTransport = true)))
    }

    @Test
    fun `the BLINK module transport re-arms`() {
        assertTrue(WirelessRearmPolicy.requiresRearm(config(), config(blinkTransport = true)))
    }

    @Test
    fun `ignoring the external Bluetooth module re-arms`() {
        assertTrue(WirelessRearmPolicy.requiresRearm(config(), config(ignoreExternalBt = true)))
    }

    @Test
    fun `the hotspot auto-enable re-arms`() {
        assertTrue(WirelessRearmPolicy.requiresRearm(config(), config(autoEnableHotspot = true)))
    }

    @Test
    fun `the insecure RFCOMM listener re-arms`() {
        assertTrue(WirelessRearmPolicy.requiresRearm(config(), config(insecureRfcomm = true)))
    }

    @Test
    fun `turning the ESP32 relay on or off re-arms`() {
        assertTrue(WirelessRearmPolicy.requiresRearm(config(), config(esp32Relay = true)))
    }
}
