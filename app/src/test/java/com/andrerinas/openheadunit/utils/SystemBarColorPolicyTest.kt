package com.andrerinas.openheadunit.utils

import android.content.Context
import android.content.SharedPreferences
import com.andrerinas.openheadunit.utils.SystemBarColorPolicy.Mode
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
    fun defaultModePaintsNothingInEitherTheme() {
        assertEquals(0, SystemBarColorPolicy.resolve(Mode.DEFAULT, isNight = false, light = light, night = dark))
        assertEquals(0, SystemBarColorPolicy.resolve(Mode.DEFAULT, isNight = true, light = light, night = dark))
    }

    @Test
    fun singleModePaintsTheOneColorInEveryTheme() {
        assertEquals(light, SystemBarColorPolicy.resolve(Mode.SINGLE, isNight = false, light = light, night = dark))
        assertEquals(light, SystemBarColorPolicy.resolve(Mode.SINGLE, isNight = true, light = light, night = dark))
    }

    @Test
    fun perThemeModeUsesEachThemesOwnColor() {
        assertEquals(light, SystemBarColorPolicy.resolve(Mode.PER_THEME, isNight = false, light = light, night = dark))
        assertEquals(dark, SystemBarColorPolicy.resolve(Mode.PER_THEME, isNight = true, light = light, night = dark))
    }

    @Test
    fun perThemeDarkThemeFollowsTheLightColorUntilItIsSet() {
        assertEquals(light, SystemBarColorPolicy.resolve(Mode.PER_THEME, isNight = true, light = light, night = null))
    }

    @Test
    fun perThemeDarkColorSetToNoneIsAChoiceAndStaysNone() {
        assertEquals(0, SystemBarColorPolicy.resolve(Mode.PER_THEME, isNight = true, light = light, night = 0))
    }

    @Test
    fun savedModeWinsOverTheColors() {
        assertEquals(Mode.DEFAULT, SystemBarColorPolicy.mode(Mode.DEFAULT.value, light, nightSet = true))
        assertEquals(Mode.SINGLE, SystemBarColorPolicy.mode(Mode.SINGLE.value, 0, nightSet = false))
    }

    @Test
    fun installFromBeforeTheModesKeepsItsLook() {
        assertEquals(Mode.DEFAULT, SystemBarColorPolicy.mode(null, 0, nightSet = false))
        assertEquals(Mode.SINGLE, SystemBarColorPolicy.mode(null, light, nightSet = false))
        assertEquals(Mode.PER_THEME, SystemBarColorPolicy.mode(null, light, nightSet = true))
    }

    @Test
    fun unknownSavedModeFallsBackToTheColors() {
        assertEquals(Mode.SINGLE, SystemBarColorPolicy.mode(99, light, nightSet = false))
    }

    private fun settingsWith(lightColor: Int, nightColor: Int?, mode: Mode?): Settings {
        val context = mock(Context::class.java)
        val prefs = mock(SharedPreferences::class.java)
        `when`(context.getSharedPreferences(anyString(), anyInt())).thenReturn(prefs)
        `when`(prefs.getInt(eq("system-bar-color"), eq(0))).thenReturn(lightColor)
        `when`(prefs.contains("system-bar-color-night")).thenReturn(nightColor != null)
        if (nightColor != null) `when`(prefs.getInt(eq("system-bar-color-night"), eq(0))).thenReturn(nightColor)
        `when`(prefs.contains("system-bar-color-mode")).thenReturn(mode != null)
        if (mode != null) `when`(prefs.getInt(eq("system-bar-color-mode"), eq(0))).thenReturn(mode.value)
        return Settings(context)
    }

    @Test
    fun settingsOfAnInstallThatPickedOneColorBeforeTheModesPaintItEverywhere() {
        val settings = settingsWith(light, null, null)
        assertEquals(Mode.SINGLE, settings.systemBarColorMode)
        assertEquals(light, settings.systemBarColorFor(isNight = false))
        assertEquals(light, settings.systemBarColorFor(isNight = true))
    }

    @Test
    fun settingsInPerThemeModeGiveEachThemeItsOwnColor() {
        val settings = settingsWith(light, dark, Mode.PER_THEME)
        assertEquals(light, settings.systemBarColorFor(isNight = false))
        assertEquals(dark, settings.systemBarColorFor(isNight = true))
    }

    @Test
    fun settingsInDefaultModePaintNothingButKeepTheColorsForLater() {
        val settings = settingsWith(light, dark, Mode.DEFAULT)
        assertEquals(0, settings.systemBarColorFor(isNight = false))
        assertEquals(0, settings.systemBarColorFor(isNight = true))
        assertEquals(light, settings.systemBarColor)
        assertEquals(dark, settings.systemBarColorNight)
    }

    @Test
    fun darkColorOfSettingsFollowsTheLightOneUntilSet() {
        assertEquals(light, settingsWith(light, null, Mode.PER_THEME).systemBarColorNight)
    }
}
