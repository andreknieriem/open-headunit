package com.andrerinas.openheadunit.device

import android.content.Context
import android.content.SharedPreferences
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.TsMainUiAudioChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class DeviceProfilesTest {
    @Test
    fun `workarounds default to disabled and unknown model runs nothing`() {
        val store = mutableMapOf<String, Any>()
        val settings = settings(store)
        assertEquals("none", DeviceProfiles.selected(settings).id)
        assertTrue(DeviceProfiles.enabledHacks(mock(), settings).isEmpty())
        settings.modelKey = "adayo_haval"
        assertTrue(DeviceProfiles.enabledHacks(mock(), settings).isEmpty())
        settings.modelKey = "unknown-model"
        assertTrue(DeviceProfiles.enabledHacks(mock(), settings).isEmpty())
    }

    @Test
    fun `legacy Adayo preferences remain readable and independently switchable`() {
        val store = mutableMapOf<String, Any>(
            "device-specific-head-unit-model" to "adayo_haval",
            "device-specific-pause-projection-on-reverse" to true
        )
        val settings = settings(store)
        val profile = DeviceProfiles.selected(settings)
        val hack = profile.hacks.single()
        assertEquals("adayo_haval", profile.id)
        assertTrue(settings.isEnabled(hack))
        assertEquals(DeviceHackScope.PROJECTION_SESSION, DeviceProfiles.enabledHacks(mock(), settings).single().scope)
        assertEquals(listOf(hack.id), DeviceProfiles.enabledHacks(mock(), settings).map { it.id })
        settings.modelKey = "none"
        assertTrue(DeviceProfiles.enabledHacks(mock(), settings).isEmpty())
        settings.modelKey = "adayo_haval"
        assertTrue(settings.isEnabled(hack))
        settings.setEnabled(hack, false)
        assertFalse(store["device-specific-pause-projection-on-reverse"] as Boolean)
        assertTrue(DeviceProfiles.enabledHacks(mock(), settings).isEmpty())
    }

    @Test
    fun `Lynk and Co wifi fix is off by default and does not wait for a projection`() {
        val store = mutableMapOf<String, Any>()
        val settings = settings(store)
        settings.modelKey = "lynk_co"
        val profile = DeviceProfiles.selected(settings)
        assertEquals("lynk_co", profile.id)
        assertTrue(DeviceProfiles.enabledHacks(mock(), settings).isEmpty())

        val hack = profile.hacks.single()
        assertEquals("lynk_co.wifi_ipcp_service", hack.id)
        assertTrue(hack.isAvailable(mock()))
        settings.setEnabled(hack, true)
        val spec = DeviceProfiles.enabledHacks(mock(), settings).single()
        assertEquals(DeviceHackScope.SERVICE, spec.scope)
        assertTrue(store["device-specific-lynk-co-wifi-ipcp"] as Boolean)
    }

    // #1379: the request moves some units off car Bluetooth, so it needs the profile and its switch.
    @Test
    fun `Tengshi speaker request is off by default and follows its switch before any projection`() {
        val store = mutableMapOf<String, Any>()
        val settings = settings(store)
        settings.modelKey = "tengshi_mainui"
        assertTrue(DeviceProfiles.enabledHacks(mock(), settings).isEmpty())
        assertFalse(TsMainUiAudioChannel.handbackEnabled)

        settings.setEnabled(DeviceProfiles.selected(settings).hacks.single { it.id == TengshiAudioHandbackHack.ID }, true)
        val manager = DeviceHackManager(mock())
        try {
            manager.reconcile(DeviceProfiles.enabledHacks(mock(), settings), projectionActive = false)
            assertTrue(TsMainUiAudioChannel.handbackEnabled)
            settings.modelKey = "none"
            manager.reconcile(DeviceProfiles.enabledHacks(mock(), settings), projectionActive = false)
            assertFalse(TsMainUiAudioChannel.handbackEnabled)
        } finally {
            manager.stop()
        }
    }

    @Test
    fun `Tengshi reverse hold is off by default and runs at service scope`() {
        val store = mutableMapOf<String, Any>()
        val settings = settings(store)
        settings.modelKey = "tengshi_mainui"
        val hack = DeviceProfiles.selected(settings).hacks.single { it.id == TengshiReverseCameraHack.ID }
        assertTrue(DeviceProfiles.enabledHacks(mock(), settings).isEmpty())
        settings.setEnabled(hack, true)
        assertEquals(DeviceHackScope.SERVICE, DeviceProfiles.enabledHacks(mock(), settings).single().scope)
        assertTrue(store["device-specific-tengshi-pause-projection-on-reverse"] as Boolean)
    }

    @Test
    fun `Tengshi hold counts only while its model is selected`() {
        val store = mutableMapOf<String, Any>(
            "device-specific-head-unit-model" to "tengshi_mainui",
            "device-specific-tengshi-pause-projection-on-reverse" to true
        )
        val settings = settings(store)
        assertTrue(DeviceProfiles.isHackOn(settings, TengshiReverseCameraHack.ID))
        settings.modelKey = "none"
        assertFalse(DeviceProfiles.isHackOn(settings, TengshiReverseCameraHack.ID))
        settings.modelKey = "adayo_haval"
        assertFalse(DeviceProfiles.isHackOn(settings, TengshiReverseCameraHack.ID))
    }

    @Test
    fun `HCN model is not offered off HCN firmware but stays listed while selected`() {
        val settings = settings(mutableMapOf())
        val others = DeviceProfiles.all.map { it.id } - "hcn"
        assertEquals(others, DeviceProfiles.offered(mock(), settings).map { it.id })
        settings.modelKey = "hcn"
        assertEquals(others + "hcn", DeviceProfiles.offered(mock(), settings).map { it.id })
    }

    @Test
    fun `HCN keep-alive follows the device owner state and not a preference`() {
        val settings = settings(mutableMapOf("device-specific-hcn-keep-alive" to true))
        settings.modelKey = "hcn"
        val hack = DeviceProfiles.selected(settings).hacks.single { it.id == "hcn.keep_alive" }
        assertEquals(DeviceHackScope.SERVICE, hack.scope)
        assertFalse(DeviceProfiles.isEnabled(mock(), settings, hack))
        assertTrue(DeviceProfiles.enabledHacks(mock(), settings).isEmpty())
    }

    @Test
    fun `an external switch reports a change once, never a plain resume`() {
        val watch = ExternalSwitchWatch()
        assertFalse(watch.changed("a", false))
        assertFalse(watch.changed("a", false))
        assertTrue(watch.changed("a", true))
        assertFalse(watch.changed("a", true))
        assertFalse(watch.changed("b", true))
        assertTrue(watch.changed("a", false))
    }

    @Test
    fun `a keep-alive change applies the audio settings like the duck switch`() {
        val (keepAlive, duck) = DeviceProfiles.all.single { it.id == "hcn" }.hacks
        assertSame(duck.onChanged, keepAlive.onChanged)
        val source = java.io.File("src/main/java/com/andrerinas/openheadunit/main/DeviceSpecificSettingsFragment.kt").readText()
        assertTrue(source.contains("externalSwitches.changed(hack.id, on)) hack.onChanged(requireContext())"))
    }

    @Test
    fun `external state wins over the preference in both directions`() {
        val settings = settings(mutableMapOf())
        val on = hackWith(externalState = { true })
        val off = hackWith(externalState = { false })
        val plain = hackWith(externalState = null)
        assertTrue(DeviceProfiles.isEnabled(mock(), settings, on))
        assertFalse(DeviceProfiles.isEnabled(mock(), settings, plain))
        settings.setEnabled(plain, true)
        assertTrue(DeviceProfiles.isEnabled(mock(), settings, plain))
        settings.setEnabled(off, true)
        assertFalse(DeviceProfiles.isEnabled(mock(), settings, off))
    }

    private fun hackWith(externalState: ((Context) -> Boolean)?) = DeviceHackDefinition(
        id = "t", titleResId = 0, descriptionResId = 0, preferenceKey = "t-pref",
        checkingResId = 0, unavailableResId = 0, isAvailable = { true },
        scope = DeviceHackScope.SERVICE, externalState = externalState,
        create = { _, _ -> throw UnsupportedOperationException() }
    )

    @Test
    fun `prompt ducking is on only while the HCN model is selected`() {
        val store = mutableMapOf<String, Any>("duck-for-prompts" to true)
        val context = context(store)
        for (model in DeviceProfiles.all.map { it.id }) {
            store["device-specific-head-unit-model"] = model
            assertEquals(model, model == "hcn", HcnKeepAlive.duckForPrompts(context))
        }
        store["duck-for-prompts"] = false
        assertFalse(HcnKeepAlive.duckForPrompts(context))
    }

    @Test
    fun `registry has unique stable model hack and preference identifiers`() {
        val profiles = DeviceProfiles.all
        assertEquals(profiles.size, profiles.map { it.id }.distinct().size)
        val hacks = profiles.flatMap { it.hacks }
        assertEquals(hacks.size, hacks.map { it.id }.distinct().size)
        assertEquals(hacks.size, hacks.map { it.preferenceKey }.distinct().size)
    }

    private fun settings(store: MutableMap<String, Any>) = DeviceSpecificHeadUnitSettings(context(store))

    private fun context(store: MutableMap<String, Any>): Context {
        val preferences = mock<SharedPreferences>()
        val editor = mock<SharedPreferences.Editor>()
        whenever(preferences.getString(any(), anyOrNull())).thenAnswer {
            store[it.arguments[0]] as String? ?: it.arguments[1]
        }
        whenever(preferences.getBoolean(any(), any())).thenAnswer {
            store[it.arguments[0]] as Boolean? ?: it.arguments[1]
        }
        whenever(preferences.edit()).thenReturn(editor)
        whenever(editor.putString(any(), any())).thenAnswer {
            store[it.arguments[0] as String] = it.arguments[1] as String
            editor
        }
        whenever(editor.putBoolean(any(), any())).thenAnswer {
            store[it.arguments[0] as String] = it.arguments[1] as Boolean
            editor
        }
        val context = mock<Context>()
        whenever(context.getSharedPreferences(Settings.PREFS_NAME, Context.MODE_PRIVATE))
            .thenReturn(preferences)
        return context
    }
}
