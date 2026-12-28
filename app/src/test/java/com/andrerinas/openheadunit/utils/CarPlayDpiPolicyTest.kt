package com.andrerinas.openheadunit.utils

import com.andrerinas.openheadunit.utils.SystemOptimizer.DisplaySizePreset
import com.andrerinas.openheadunit.utils.Settings.FullscreenMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayDpiPolicyTest {

    @Test
    fun `recommendedDpi computes crisp 2x DPI for typical panels and caps at 200`() {
        // 800x480 on 7.5": diag 933 / 7.5 = 124.4 -> 125
        assertEquals(125, CarPlayDpiPolicy.recommendedDpi(800, 480, DisplaySizePreset.SMALL_7_8))
        // 1280x720 on 10": diag 1469 / 10 = 146.9 -> 145
        assertEquals(145, CarPlayDpiPolicy.recommendedDpi(1280, 720, DisplaySizePreset.STANDARD_9_10))
        // 1280x720 on 7.5": diag 1469 / 7.5 = 195.8 -> 195
        assertEquals(195, CarPlayDpiPolicy.recommendedDpi(1280, 720, DisplaySizePreset.SMALL_7_8))
        // 1280x720 on 12.5": diag 1469 / 12.5 = 117.5 -> clamped to 120
        assertEquals(120, CarPlayDpiPolicy.recommendedDpi(1280, 720, DisplaySizePreset.LARGE_11_PLUS))
        // 1920x1200 on 10" (Kindle Fire HD 10): diag 2264 / 10 = 226 -> capped at 200 to avoid oversized 3x
        assertEquals(200, CarPlayDpiPolicy.recommendedDpi(1920, 1200, DisplaySizePreset.STANDARD_9_10))
        // 1920x1200 on 12.5": diag 2264 / 12.5 = 181 -> 180
        assertEquals(180, CarPlayDpiPolicy.recommendedDpi(1920, 1200, DisplaySizePreset.LARGE_11_PLUS))
    }

    @Test
    fun `sizeSteps produce ordered Small, Medium, Large steps rounded to 5`() {
        val kindle = CarPlayDpiPolicy.sizeSteps(200)
        assertEquals(160, kindle.small)
        assertEquals(200, kindle.medium)
        assertEquals(250, kindle.large)

        val hd = CarPlayDpiPolicy.sizeSteps(145)
        assertTrue(hd.small < hd.medium)
        assertTrue(hd.medium < hd.large)
        assertEquals(0, hd.small % CarPlayDpiPolicy.SLIDER_STEP)
        assertEquals(0, hd.medium % CarPlayDpiPolicy.SLIDER_STEP)
        assertEquals(0, hd.large % CarPlayDpiPolicy.SLIDER_STEP)
    }

    @Test
    fun `effectiveDpi prefers explicit override, then preset recommendation, then system density`() {
        // Explicit manual override wins
        assertEquals(160, CarPlayDpiPolicy.effectiveDpi(160, 1920, 1200, 320, DisplaySizePreset.STANDARD_9_10))
        // Clamped manual override
        assertEquals(CarPlayDpiPolicy.MIN_DPI, CarPlayDpiPolicy.effectiveDpi(40, 1920, 1200, 320, DisplaySizePreset.STANDARD_9_10))
        assertEquals(CarPlayDpiPolicy.MAX_DPI, CarPlayDpiPolicy.effectiveDpi(999, 1920, 1200, 320, DisplaySizePreset.STANDARD_9_10))
        // Auto (0) with preset uses recommendedDpi
        assertEquals(200, CarPlayDpiPolicy.effectiveDpi(0, 1920, 1200, 320, DisplaySizePreset.STANDARD_9_10))
        // Auto (0) without preset falls back to systemDensityDpi
        assertEquals(240, CarPlayDpiPolicy.effectiveDpi(0, 1920, 1200, 240, null))
    }

    @Test
    fun `clampInput maps non-positive to 0 and clamps positive values`() {
        assertEquals(0, CarPlayDpiPolicy.clampInput(0))
        assertEquals(0, CarPlayDpiPolicy.clampInput(-10))
        assertEquals(CarPlayDpiPolicy.MIN_DPI, CarPlayDpiPolicy.clampInput(50))
        assertEquals(175, CarPlayDpiPolicy.clampInput(175))
        assertEquals(CarPlayDpiPolicy.MAX_DPI, CarPlayDpiPolicy.clampInput(600))
    }

    @Test
    fun `displaySize asks for the real size only in the immersive modes`() {
        val real = 1920 to 720
        val reported = 1920 to 640
        assertEquals(real, CarPlayDpiPolicy.displaySize(FullscreenMode.IMMERSIVE, real, reported))
        assertEquals(real, CarPlayDpiPolicy.displaySize(FullscreenMode.IMMERSIVE_WITH_NOTCH, real, reported))
        assertEquals(reported, CarPlayDpiPolicy.displaySize(FullscreenMode.STATUS_ONLY, real, reported))
        assertEquals(reported, CarPlayDpiPolicy.displaySize(FullscreenMode.NONE, real, reported))
    }

    @Test
    fun `displaySize orients dimensions for portrait and landscape settings`() {
        val landscape = 1024 to 600
        val portrait = 600 to 1024
        assertEquals(portrait, CarPlayDpiPolicy.displaySize(FullscreenMode.IMMERSIVE, landscape, landscape, Settings.ScreenOrientation.PORTRAIT))
        assertEquals(portrait, CarPlayDpiPolicy.displaySize(FullscreenMode.IMMERSIVE, landscape, landscape, Settings.ScreenOrientation.PORTRAIT_REVERSE))
        assertEquals(landscape, CarPlayDpiPolicy.displaySize(FullscreenMode.IMMERSIVE, portrait, portrait, Settings.ScreenOrientation.LANDSCAPE))
        assertEquals(landscape, CarPlayDpiPolicy.displaySize(FullscreenMode.IMMERSIVE, portrait, portrait, Settings.ScreenOrientation.LANDSCAPE_REVERSE))
        assertEquals(landscape, CarPlayDpiPolicy.displaySize(FullscreenMode.IMMERSIVE, landscape, landscape, Settings.ScreenOrientation.SYSTEM))
        assertEquals(portrait, CarPlayDpiPolicy.displaySize(FullscreenMode.IMMERSIVE, portrait, portrait, Settings.ScreenOrientation.AUTO))
    }

    @Test
    fun `physicalMm turns pixels and dpi into rounded millimetres within 1 to 1000`() {
        assertEquals(406, CarPlayDpiPolicy.physicalMm(1920, 120))
        assertEquals(152, CarPlayDpiPolicy.physicalMm(720, 120))
        assertEquals(1, CarPlayDpiPolicy.physicalMm(2, 480))
        assertEquals(1000, CarPlayDpiPolicy.physicalMm(4000, 80))
    }
}
