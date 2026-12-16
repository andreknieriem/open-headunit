package com.andrerinas.openheadunit.connection.carplaynative

import android.app.Application
import com.andrerinas.openheadunit.connection.carplaynative.airplay.InfoPlist
import com.andrerinas.openheadunit.utils.Settings
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

// The connect path must send the DPI the settings screen shows for the same display and stored preset.
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CarPlayNativeOptionsScreenSizeTest {

    private val product = CarPlayNativeProduct("Open Headunit", "OpenHeadunit1,1", "Open Headunit", "4.2.0", "1.0")

    private fun mainWidthMm(width: Int, height: Int, density: Int, storedPreset: String?): Long? {
        RuntimeEnvironment.setQualifiers("w${width * 160 / density}dp-h${height * 160 / density}dp-${density}dpi")
        val context = RuntimeEnvironment.getApplication()
        val settings = Settings(context)
        settings.hideExitButton = true
        settings.carPlayDpi = 0
        if (storedPreset != null) settings.displaySizePreset = storedPreset
        val options = CarPlayNativeWiring.optionsFor(context, settings)
        return CarPlayNativeInfo.config(product, "AA:BB:CC:DD:EE:FF", width, height, density, options).main.widthPhysicalMm
    }

    @Test
    fun `no stored preset sends the DPI recommended for the estimated preset`() {
        val expected = InfoPlist.mmAtDpi(
            CarPlayNativeInfo.config(product, "AA", 2400, 1080, 440, CarPlayNativeOptions()).main.widthPixels, 200.0
        )
        assertEquals(expected, mainWidthMm(2400, 1080, 440, null))
    }

    @Test
    fun `a stored preset wins over the estimate`() {
        val px = CarPlayNativeInfo.config(product, "AA", 1280, 720, 320, CarPlayNativeOptions()).main.widthPixels
        assertEquals(InfoPlist.mmAtDpi(px, 145.0), mainWidthMm(1280, 720, 320, "STANDARD_9_10"))
        assertEquals(InfoPlist.mmAtDpi(px, 195.0), mainWidthMm(1280, 720, 320, "SMALL_7_8"))
    }
}
