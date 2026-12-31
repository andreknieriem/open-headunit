package com.andrerinas.openheadunit.main

import android.content.Context
import android.content.SharedPreferences
import com.andrerinas.openheadunit.connection.wifi.direct.StoredP2pIdentity
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeDriverSelectionPolicy
import com.andrerinas.openheadunit.utils.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class SettingsPendingCopyTest {
    private fun newSettings(store: HashMap<String, Any?> = HashMap()): Settings {
        val editor = mock<SharedPreferences.Editor>()
        val prefs = mock<SharedPreferences>()
        whenever(prefs.edit()).thenReturn(editor)
        whenever(prefs.getString(any(), anyOrNull())).thenAnswer { (store[it.arguments[0]] as String?) ?: it.arguments[1] }
        whenever(prefs.getInt(any(), any())).thenAnswer { (store[it.arguments[0]] as Int?) ?: it.arguments[1] }
        whenever(prefs.getBoolean(any(), any())).thenAnswer { (store[it.arguments[0]] as Boolean?) ?: it.arguments[1] }
        whenever(prefs.getLong(any(), any())).thenAnswer { (store[it.arguments[0]] as Long?) ?: it.arguments[1] }
        whenever(prefs.getFloat(any(), any())).thenAnswer { (store[it.arguments[0]] as Float?) ?: it.arguments[1] }
        @Suppress("UNCHECKED_CAST")
        whenever(prefs.getStringSet(any(), anyOrNull())).thenAnswer { (store[it.arguments[0]] as Set<String>?) ?: it.arguments[1] }
        whenever(prefs.contains(any())).thenAnswer { store.containsKey(it.arguments[0]) }
        whenever(editor.putString(any(), anyOrNull())).thenAnswer { store[it.arguments[0] as String] = it.arguments[1]; editor }
        whenever(editor.putInt(any(), any())).thenAnswer { store[it.arguments[0] as String] = it.arguments[1]; editor }
        whenever(editor.putBoolean(any(), any())).thenAnswer { store[it.arguments[0] as String] = it.arguments[1]; editor }
        whenever(editor.putLong(any(), any())).thenAnswer { store[it.arguments[0] as String] = it.arguments[1]; editor }
        whenever(editor.putFloat(any(), any())).thenAnswer { store[it.arguments[0] as String] = it.arguments[1]; editor }
        whenever(editor.putStringSet(any(), anyOrNull())).thenAnswer { store[it.arguments[0] as String] = it.arguments[1]; editor }
        val context = mock<Context>()
        whenever(context.getSharedPreferences(any(), any())).thenReturn(prefs)
        return Settings(context)
    }

    private fun writeBackupKeys(settings: Settings, suffix: String) {
        settings.micInputSource = 5
        settings.staticBSSID = "aa:bb:cc:dd:ee:$suffix"
        settings.staticP2pBSSID = "11:22:33:44:55:$suffix"
        settings.nativeDriverSelectionMode = NativeDriverSelectionPolicy.Mode.values().first { it != NativeDriverSelectionPolicy.Mode.AUTO }
        settings.nativeDriverSelectionTimeoutSec = NativeDriverSelectionPolicy.DEFAULT_TIMEOUT_SEC + 5
        settings.nativePhonesList = listOf("00:11:22:33:44:$suffix", "00:11:22:33:44:ff")
    }

    private fun fields() = SettingsPendingCopy::class.java.declaredFields
        .filter { !it.isSynthetic && !java.lang.reflect.Modifier.isStatic(it.modifiers) }
        .onEach { it.isAccessible = true }

    @Test fun `a copy loaded from settings shows no change`() {
        val settings = newSettings()
        writeBackupKeys(settings, "01")
        val copy = SettingsPendingCopy()
        copy.loadFrom(settings)
        assertFalse(copy.differsFrom(settings))
        assertFalse(settings.exitStopsEverything)
        assertEquals(false, copy.exitStopsEverything)
        assertEquals(5, copy.micInputSource)
        assertEquals("aa:bb:cc:dd:ee:01", copy.staticBSSID)
        assertEquals("11:22:33:44:55:01", copy.staticP2pBSSID)
        assertEquals(settings.nativeDriverSelectionMode, copy.nativeDriverSelectionMode)
        assertEquals(settings.nativeDriverSelectionTimeoutSec, copy.nativeDriverSelectionTimeout)
        assertEquals(listOf("00:11:22:33:44:01", "00:11:22:33:44:FF"), copy.nativePhonesList)
    }

    @Test fun `a fresh copy reads the system hotspot setting as unchanged`() {
        val settings = newSettings()
        val copy = SettingsPendingCopy()
        copy.loadFrom(settings)
        assertEquals(false, copy.useSystemHotspot)
        assertFalse(copy.differsFrom(settings))
    }

    @Test fun `flipping only the system hotspot setting changes only that field`() {
        val settings = newSettings()
        settings.hotspotSsid = "MyHotspot"
        settings.hotspotPassword = "hunter2hunter2"
        settings.hotspotInterface = "wlan2"
        settings.autoEnableHotspot = true
        val copy = SettingsPendingCopy()
        copy.loadFrom(settings)
        copy.useSystemHotspot = true
        assertTrue(copy.differsFrom(settings))
        // The save line writes a field only when it differs, so these four stay as they were.
        assertEquals(settings.hotspotSsid, copy.hotspotSsid)
        assertEquals(settings.hotspotPassword, copy.hotspotPassword)
        assertEquals(settings.hotspotInterface, copy.hotspotInterface)
        assertEquals(settings.autoEnableHotspot, copy.autoEnableHotspot)
        copy.useSystemHotspot = false
        assertFalse(copy.differsFrom(settings))
    }

    @Test fun `the hotspot Wi-Fi off switch is off by default and a save writes it only when changed`() {
        val store = HashMap<String, Any?>()
        val settings = newSettings(store)
        val copy = SettingsPendingCopy()
        copy.loadFrom(settings)
        assertFalse(settings.hotspotWifiOff)
        assertEquals(false, copy.hotspotWifiOff)
        assertFalse(copy.differsFrom(settings))
        assertFalse(copy.saveHotspotWifiOffTo(settings))
        assertFalse(store.containsKey("hotspot-wifi-off"))
        copy.hotspotWifiOff = true
        assertTrue(copy.differsFrom(settings))
        assertTrue(copy.saveHotspotWifiOffTo(settings))
        assertEquals(true, store["hotspot-wifi-off"])
    }

    @Test fun `loading fills every field`() {
        val copy = SettingsPendingCopy()
        copy.loadFrom(newSettings())
        for (f in fields()) {
            // Null here means the app draws the pair, so it is a valid loaded value.
            if (f.name == "wifiDirectGroupIdentity") continue
            assertNotNull("${f.name} was not loaded", f.get(copy))
        }
    }

    @Test fun `every field takes part in the comparison`() {
        val settings = newSettings()
        for (f in fields()) {
            val copy = SettingsPendingCopy()
            copy.loadFrom(settings)
            val now = f.get(copy)
            val changed: Any = when {
                now is Boolean -> !now
                now is Int -> now + 1
                now is String -> now + "x"
                now is Set<*> -> now + "x"
                now is List<*> -> now + "x"
                now is Enum<*> -> now.javaClass.enumConstants!!.first { it != now }
                f.type == StoredP2pIdentity::class.java ->
                    if (now == null) StoredP2pIdentity("a", "b") else StoredP2pIdentity("changed", "changed")
                else -> { fail("${f.name} has an unhandled type ${f.type}"); return }
            }
            f.set(copy, changed)
            assertTrue("${f.name} is not compared", copy.differsFrom(settings))
        }
    }

    @Test fun `a reload after a direct write matches the new values`() {
        val settings = newSettings()
        val copy = SettingsPendingCopy()
        copy.loadFrom(settings)
        writeBackupKeys(settings, "02")
        assertTrue(copy.differsFrom(settings))
        copy.loadFrom(settings)
        assertFalse(copy.differsFrom(settings))
    }

    @Test fun `a reordered Phones list is a change, and the same list is none`() {
        val settings = newSettings()
        settings.nativePhonesList = listOf("00:11:22:33:44:01", "00:11:22:33:44:02")
        val copy = SettingsPendingCopy()
        copy.loadFrom(settings)
        assertFalse(copy.differsFrom(settings))
        copy.nativePhonesList = listOf("00:11:22:33:44:02", "00:11:22:33:44:01")
        assertTrue(copy.differsFrom(settings))
        copy.nativePhonesList = listOf("00:11:22:33:44:01", "00:11:22:33:44:02")
        assertFalse(copy.differsFrom(settings))
    }

    @Test fun `the Only these phones switch is copied and compared`() {
        val settings = newSettings()
        val copy = SettingsPendingCopy()
        copy.loadFrom(settings)
        assertEquals(false, copy.nativeOnlyListedPhones)
        copy.nativeOnlyListedPhones = true
        assertTrue(copy.differsFrom(settings))
    }

    @Test fun `the tab choice is not part of the copy`() {
        assertFalse(fields().any { it.name == "advancedSettings" })
    }

    @Test fun `the CarPlay box switch is off by default and a save writes it only when changed`() {
        val settings = newSettings()
        assertFalse(settings.carPlayBoxEnabled)
        val copy = SettingsPendingCopy()
        copy.loadFrom(settings)
        assertFalse(copy.differsFrom(settings))
        copy.carPlayBoxEnabled = true
        assertTrue(copy.differsFrom(settings))
        copy.carPlayBoxEnabled?.let { if (it != settings.carPlayBoxEnabled) settings.carPlayBoxEnabled = it }
        assertTrue(settings.carPlayBoxEnabled)
        copy.loadFrom(settings)
        assertFalse(copy.differsFrom(settings))
    }

    @Test fun `the native CarPlay switch is off by default and a save writes it only when changed`() {
        val store = HashMap<String, Any?>()
        val settings = newSettings(store)
        assertFalse(settings.carPlayNativeEnabled)
        val copy = SettingsPendingCopy()
        copy.loadFrom(settings)
        assertFalse(copy.differsFrom(settings))
        // The Save the screen runs: an unchanged switch writes no key, so the default stays live.
        copy.saveCarPlayNativeTo(settings)
        assertFalse(store.containsKey("carplay-native-enabled"))
        copy.carPlayNativeEnabled = true
        assertTrue(copy.differsFrom(settings))
        copy.saveCarPlayNativeTo(settings)
        assertEquals(true, store["carplay-native-enabled"])
        copy.loadFrom(settings)
        assertFalse(copy.differsFrom(settings))
    }

    @Test fun `the CarPlay link stays WiFi Direct until changed, and a change is reported for a restart`() {
        val store = HashMap<String, Any?>()
        val settings = newSettings(store)
        assertEquals(com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLink.WIFI_DIRECT, settings.carPlayWirelessLink)
        val copy = SettingsPendingCopy()
        copy.loadFrom(settings)
        assertFalse(copy.saveCarPlayNativeTo(settings))
        assertFalse(store.containsKey("carplay-wireless-link"))
        assertFalse(store.containsKey("carplay-network-password"))
        copy.carPlayWirelessLink = com.andrerinas.openheadunit.connection.carplaynative.wireless.CarPlayWirelessLink.NAMED_NETWORK
        copy.carPlayNetworkPassword = "secret12"
        assertTrue(copy.differsFrom(settings))
        assertTrue(copy.saveCarPlayNativeTo(settings))
        assertEquals(1, store["carplay-wireless-link"])
        assertEquals("secret12", store["carplay-network-password"])
        assertFalse(store.containsKey("carplay-network-ssid"))
    }
}
