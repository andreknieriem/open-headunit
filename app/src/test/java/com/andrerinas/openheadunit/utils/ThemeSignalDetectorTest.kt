package com.andrerinas.openheadunit.utils

import com.andrerinas.openheadunit.utils.ThemeSignalDetector.Entry
import com.andrerinas.openheadunit.utils.ThemeSignalProfile.Namespace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeSignalDetectorTest {

    private fun sys(key: String) = Entry(Namespace.SYSTEM, key)

    @Test
    fun diffKeepsOnlyChangedKeysAndDropsNoise() {
        val before = mapOf(sys("key_c52x_skin") to 12, sys("screen_brightness") to 178, sys("same") to 1)
        val after = mapOf(sys("key_c52x_skin") to 11, sys("screen_brightness") to 102, sys("same") to 1)
        val changes = ThemeSignalDetector.diff(before, after)
        assertEquals(1, changes.size)
        assertEquals("key_c52x_skin", changes[0].entry.key)
        assertEquals(12, changes[0].before)
        assertEquals(11, changes[0].after)
    }

    @Test
    fun diffIgnoresKeysThatAppearedOrVanished() {
        val changes = ThemeSignalDetector.diff(mapOf(sys("gone") to 1), mapOf(sys("new") to 2))
        assertTrue(changes.isEmpty())
    }

    @Test
    fun sameKeyInAnotherTableIsADifferentEntry() {
        val before = mapOf(Entry(Namespace.GLOBAL, "k") to 0)
        val after = mapOf(Entry(Namespace.SYSTEM, "k") to 1)
        assertTrue(ThemeSignalDetector.diff(before, after).isEmpty())
    }

    @Test
    fun noiseFilterIsCaseInsensitiveAndKeepsThemeKeys() {
        assertTrue(ThemeSignalDetector.isNoise("Screen_Brightness_Float"))
        assertTrue(ThemeSignalDetector.isNoise("auto_time"))
        assertFalse(ThemeSignalDetector.isNoise("key_c52x_skin"))
        assertFalse(ThemeSignalDetector.isNoise("car_mode"))
    }
}
