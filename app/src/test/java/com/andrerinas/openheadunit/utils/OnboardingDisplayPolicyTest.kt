package com.andrerinas.openheadunit.utils

import com.andrerinas.openheadunit.utils.SystemOptimizer.DisplaySizePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.andrerinas.openheadunit.utils.OnboardingDisplayPolicy.OrientationChoice
import com.andrerinas.openheadunit.utils.Settings.ScreenOrientation

class OnboardingDisplayPolicyTest {

    @Test
    fun `every size from 7_5 inch up gives its own DPI on a 720p panel`() {
        val dpis = DisplaySizePreset.values().filter { it != DisplaySizePreset.PHONE_4_6 }.map {
            OnboardingDisplayPolicy.recommendedDpi(it, 1280, 720, portrait = false)
        }
        assertEquals(listOf(240, 180, 144), dpis)
    }

    @Test
    fun `the 6 inch size at 800x480 gives 150`() {
        assertEquals(150, OnboardingDisplayPolicy.recommendedDpi(DisplaySizePreset.PHONE_4_6, 800, 480, false))
    }

    @Test
    fun `the landscape table is pinned`() {
        val sizes = listOf(800 to 480, 1280 to 720, 1920 to 1080)
        val expected = listOf(
            listOf(150, 150, 113, 110),
            listOf(240, 240, 180, 144),
            listOf(240, 240, 240, 216)
        )
        sizes.forEachIndexed { i, (w, h) ->
            val got = DisplaySizePreset.values().map { OnboardingDisplayPolicy.recommendedDpi(it, w, h, false) }
            assertEquals("$w", expected[i], got)
        }
    }

    @Test
    fun `every landscape answer keeps the dp canvas at or above 748x450`() {
        val sizes = listOf(800 to 480, 1280 to 720, 1920 to 1080, 2560 to 1440, 3840 to 2160)
        for ((w, h) in sizes) for (p in DisplaySizePreset.values()) {
            val dpi = OnboardingDisplayPolicy.recommendedDpi(p, w, h, false)
            assertTrue("$p $w -> $dpi", w * 160 / dpi >= 748 && h * 160 / dpi >= 450)
        }
    }

    @Test
    fun `the 6 inch and 7_5 inch sizes share the 853 dp canvas`() {
        for (w in intArrayOf(800, 1280, 1920)) {
            assertEquals(
                OnboardingDisplayPolicy.recommendedDpi(DisplaySizePreset.PHONE_4_6, w, w * 3 / 5, false),
                OnboardingDisplayPolicy.recommendedDpi(DisplaySizePreset.SMALL_7_8, w, w * 3 / 5, false)
            )
        }
    }

    @Test
    fun `portrait keeps the physical formula`() {
        assertEquals(190, OnboardingDisplayPolicy.recommendedDpi(DisplaySizePreset.SMALL_7_8, 720, 1280, true))
    }

    @Test
    fun `a larger screen gets a lower DPI`() {
        val small = OnboardingDisplayPolicy.recommendedDpi(DisplaySizePreset.SMALL_7_8, 1280, 720, false)
        val standard = OnboardingDisplayPolicy.recommendedDpi(DisplaySizePreset.STANDARD_9_10, 1280, 720, false)
        assertTrue(small > standard)
    }

    @Test
    fun `DPI stays inside the caps and the floor`() {
        assertEquals(240, OnboardingDisplayPolicy.recommendedDpi(DisplaySizePreset.PHONE_4_6, 1920, 1080, false))
        assertEquals(190, OnboardingDisplayPolicy.recommendedDpi(DisplaySizePreset.PHONE_4_6, 1920, 1080, true))
        assertEquals(110, OnboardingDisplayPolicy.recommendedDpi(DisplaySizePreset.LARGE_11_PLUS, 800, 480, false))
    }

    @Test
    fun `a stored size wins over the estimate`() {
        assertEquals(
            DisplaySizePreset.STANDARD_9_10,
            OnboardingDisplayPolicy.initialPreset("STANDARD_9_10", DisplaySizePreset.PHONE_4_6)
        )
    }

    @Test
    fun `no stored size or an unknown one falls back to the estimate`() {
        assertEquals(DisplaySizePreset.SMALL_7_8, OnboardingDisplayPolicy.initialPreset(null, DisplaySizePreset.SMALL_7_8))
        assertEquals(DisplaySizePreset.SMALL_7_8, OnboardingDisplayPolicy.initialPreset("BOGUS", DisplaySizePreset.SMALL_7_8))
    }

    @Test
    fun `the estimate reads the panel's physical size`() {
        assertEquals(DisplaySizePreset.SMALL_7_8, OnboardingDisplayPolicy.estimatePreset(1024, 600, 160f, 160f, 160))
        assertEquals(DisplaySizePreset.STANDARD_9_10, OnboardingDisplayPolicy.estimatePreset(1280, 720, 160f, 160f, 160))
        assertNotEquals(DisplaySizePreset.STANDARD_9_10, OnboardingDisplayPolicy.estimatePreset(1280, 720, 320f, 320f, 320))
    }

    @Test
    fun `an unreadable xdpi falls back to the density`() {
        assertEquals(DisplaySizePreset.SMALL_7_8, OnboardingDisplayPolicy.estimatePreset(1024, 600, 0f, 0f, 160))
    }

    @Test
    fun `Automatic at connect equals the wizard's recommendation`() {
        for (preset in DisplaySizePreset.values()) {
            for ((w, h) in listOf(800 to 480, 1280 to 720, 1920 to 1080)) {
                assertEquals(
                    "$preset ${w}x$h",
                    OnboardingDisplayPolicy.recommendedDpi(preset, w, h, false),
                    AnnouncedDensityPolicy.decide(0, preset, w, h, autoLayout = null).announced
                )
            }
        }
    }

    @Test
    fun `a fresh install preselects landscape or portrait from the configuration`() {
        for (stored in ScreenOrientation.values()) {
            assertEquals(OrientationChoice.LANDSCAPE, OnboardingDisplayPolicy.initialOrientation(false, stored, false))
            assertEquals(OrientationChoice.PORTRAIT, OnboardingDisplayPolicy.initialOrientation(false, stored, true))
        }
    }

    @Test
    fun `an upgrader preselects the choice that matches the stored setting`() {
        val expected = mapOf(
            ScreenOrientation.SYSTEM to OrientationChoice.SYSTEM,
            ScreenOrientation.AUTO to OrientationChoice.SYSTEM,
            ScreenOrientation.LANDSCAPE to OrientationChoice.LANDSCAPE,
            ScreenOrientation.LANDSCAPE_REVERSE to OrientationChoice.LANDSCAPE,
            ScreenOrientation.PORTRAIT to OrientationChoice.PORTRAIT,
            ScreenOrientation.PORTRAIT_REVERSE to OrientationChoice.PORTRAIT,
        )
        for ((stored, choice) in expected) {
            assertEquals(stored.name, choice, OnboardingDisplayPolicy.initialOrientation(true, stored, false))
            assertEquals(stored.name, choice, OnboardingDisplayPolicy.initialOrientation(true, stored, true))
        }
    }

    @Test
    fun `a fresh install writes the plain setting for the choice`() {
        assertEquals(ScreenOrientation.SYSTEM, OnboardingDisplayPolicy.orientationToStore(OrientationChoice.SYSTEM, false, ScreenOrientation.LANDSCAPE))
        assertEquals(ScreenOrientation.LANDSCAPE, OnboardingDisplayPolicy.orientationToStore(OrientationChoice.LANDSCAPE, false, ScreenOrientation.AUTO))
        assertEquals(ScreenOrientation.PORTRAIT, OnboardingDisplayPolicy.orientationToStore(OrientationChoice.PORTRAIT, false, ScreenOrientation.PORTRAIT_REVERSE))
    }

    @Test
    fun `an upgrader keeps a stored setting that already matches the choice`() {
        for (stored in listOf(ScreenOrientation.SYSTEM, ScreenOrientation.AUTO, ScreenOrientation.LANDSCAPE_REVERSE, ScreenOrientation.PORTRAIT_REVERSE)) {
            val choice = OnboardingDisplayPolicy.initialOrientation(true, stored, false)
            assertEquals(stored, OnboardingDisplayPolicy.orientationToStore(choice, true, stored))
        }
    }

    @Test
    fun `an upgrader who changes the choice gets the plain setting`() {
        assertEquals(ScreenOrientation.PORTRAIT, OnboardingDisplayPolicy.orientationToStore(OrientationChoice.PORTRAIT, true, ScreenOrientation.AUTO))
        assertEquals(ScreenOrientation.SYSTEM, OnboardingDisplayPolicy.orientationToStore(OrientationChoice.SYSTEM, true, ScreenOrientation.LANDSCAPE_REVERSE))
        assertEquals(ScreenOrientation.LANDSCAPE, OnboardingDisplayPolicy.orientationToStore(OrientationChoice.LANDSCAPE, true, ScreenOrientation.SYSTEM))
    }
}
