package com.andrerinas.openheadunit.utils

import android.content.Context
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyString
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock

class SystemBarColorPolicyTest {

    private val light = 0xFFEEEEEE.toInt()
    private val dark = 0xFF111111.toInt()

    @Test
    fun lightThemeUsesTheLightColor() {
        assertEquals(light, SystemBarColorPolicy.resolve(isNight = false, light = light, night = dark))
    }

    @Test
    fun darkThemeUsesTheDarkColor() {
        assertEquals(dark, SystemBarColorPolicy.resolve(isNight = true, light = light, night = dark))
    }

    @Test
    fun darkThemeFollowsTheLightColorUntilItIsSet() {
        assertEquals(light, SystemBarColorPolicy.resolve(isNight = true, light = light, night = null))
    }

    @Test
    fun darkColorSetToNoneIsAChoiceAndStaysNone() {
        assertEquals(0, SystemBarColorPolicy.resolve(isNight = true, light = light, night = 0))
    }

    @Test
    fun lightThemeIgnoresTheDarkColor() {
        assertEquals(0, SystemBarColorPolicy.resolve(isNight = false, light = 0, night = dark))
    }

    private fun settingsWith(lightColor: Int, nightColor: Int?): Settings {
        val context = mock(Context::class.java)
        val prefs = mock(SharedPreferences::class.java)
        `when`(context.getSharedPreferences(anyString(), anyInt())).thenReturn(prefs)
        `when`(prefs.getInt(eq("system-bar-color"), eq(0))).thenReturn(lightColor)
        `when`(prefs.contains("system-bar-color-night")).thenReturn(nightColor != null)
        if (nightColor != null) `when`(prefs.getInt(eq("system-bar-color-night"), eq(0))).thenReturn(nightColor)
        return Settings(context)
    }

    @Test
    fun settingsOfAnInstallThatNeverSetTheDarkColorKeepTheirLook() {
        val settings = settingsWith(light, null)
        assertEquals(light, settings.systemBarColorFor(isNight = false))
        assertEquals(light, settings.systemBarColorFor(isNight = true))
        assertEquals(light, settings.systemBarColorNight)
    }

    @Test
    fun settingsGiveEachThemeItsOwnColor() {
        val settings = settingsWith(light, dark)
        assertEquals(light, settings.systemBarColorFor(isNight = false))
        assertEquals(dark, settings.systemBarColorFor(isNight = true))
    }
}
