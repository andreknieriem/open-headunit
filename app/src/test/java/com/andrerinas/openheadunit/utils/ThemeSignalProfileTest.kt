package com.andrerinas.openheadunit.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ThemeSignalProfileTest {

    @Test
    fun baicBj30MapsItsLauncherSkinValues() {
        val profile = ThemeSignalProfile.BAIC_BJ30
        assertEquals("key_c52x_skin", profile.key)
        assertEquals(true, profile.resolve(12))
        assertEquals(false, profile.resolve(11))
    }

    @Test
    fun missingOrUnknownValueIsNeitherThemeSoTheCallerCanFallBack() {
        val profile = ThemeSignalProfile.BAIC_BJ30
        assertNull(profile.resolve(null))
        assertNull(profile.resolve(13))
        assertNull(profile.resolve(0))
    }

    @Test
    fun customProfileCanMapSeveralValuesPerTheme() {
        val profile = ThemeSignalProfile(
            id = ThemeSignalProfile.CUSTOM_ID,
            key = "some_key",
            namespace = ThemeSignalProfile.Namespace.GLOBAL,
            darkValues = setOf(1, 2),
            lightValues = setOf(0)
        )
        assertEquals(true, profile.resolve(2))
        assertEquals(false, profile.resolve(0))
        assertNull(profile.resolve(3))
    }

    @Test
    fun presetLookupFindsBj30AndRejectsCustomAndUnknownIds() {
        assertSame(ThemeSignalProfile.BAIC_BJ30, ThemeSignalProfile.preset(ThemeSignalProfile.BAIC_BJ30_ID))
        assertNull(ThemeSignalProfile.preset(ThemeSignalProfile.CUSTOM_ID))
        assertNull(ThemeSignalProfile.preset("nope"))
        assertNull(ThemeSignalProfile.preset(null))
    }

    @Test
    fun namespaceFallsBackToSystemForAnUnknownStoredValue() {
        assertEquals(ThemeSignalProfile.Namespace.SYSTEM, ThemeSignalProfile.Namespace.fromInt(99))
        assertEquals(ThemeSignalProfile.Namespace.SECURE, ThemeSignalProfile.Namespace.fromInt(2))
    }
}
