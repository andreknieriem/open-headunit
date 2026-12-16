package com.andrerinas.openheadunit.utils

import android.app.Application
import android.content.Context
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.LocalHotspotPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeStrategy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class SettingsNativeTransportDefaultTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val raw get() = context.getSharedPreferences(Settings.PREFS_NAME, Context.MODE_PRIVATE)

    @Before
    fun clear() {
        raw.edit().clear().commit()
    }

    @Test
    fun `a board that WiFi Direct restarts starts on the hotspot, and nothing is written`() {
        ShadowBuild.setBoard("tb8163p3_bsp")
        assertEquals(NativeStrategy.HOTSPOT, Settings(context).nativeApStrategy)
        assertFalse(raw.contains("native-ap-transport"))
    }

    @Test
    fun `the user's own choice of WiFi Direct wins on that board`() {
        ShadowBuild.setBoard("tb8163p3_bsp")
        Settings(context).nativeApStrategy = NativeStrategy.WIFI_DIRECT
        assertEquals(NativeStrategy.WIFI_DIRECT, Settings(context).nativeApStrategy)
    }

    @Test
    fun `every other board keeps WiFi Direct, the same SoC included`() {
        for (board in listOf("Essgoop3_bsp", "unknown", "")) {
            ShadowBuild.setBoard(board)
            assertEquals(board, NativeStrategy.WIFI_DIRECT, Settings(context).nativeApStrategy)
        }
    }

    @Test
    fun `below Android 8 the hotspot needs typing, so the default does not move`() {
        assertEquals(NativeStrategy.WIFI_DIRECT, LocalHotspotPolicy.defaultTransport("tb8163p3_bsp", 25))
        assertEquals(NativeStrategy.HOTSPOT, LocalHotspotPolicy.defaultTransport("tb8163p3_bsp", 26))
    }
}
