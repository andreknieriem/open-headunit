package com.andrerinas.openheadunit.utils

import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxMessages
import com.andrerinas.openheadunit.utils.SystemOptimizer.DisplaySizePreset
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Separate density (DPI) policy for Apple CarPlay (both Native CarPlay and USB CarPlay Box).
 *
 * iOS CarPlay derives its UI scale factor (@1x / @2x / @3x) and icon density from the ratio of
 * pixel size to physical size (`widthPhysicalMm = widthPx * 25.4 / dpi`). Higher DPI makes icons
 * and text larger; lower DPI makes them smaller so more fits on screen.
 *
 * Pure Kotlin so it can be unit-tested without an Android Context.
 */
object CarPlayDpiPolicy {

    const val MIN_DPI = 80
    const val MAX_DPI = 480
    const val SLIDER_MIN = 100
    const val SLIDER_MAX = 320
    const val SLIDER_STEP = 5

    /**
     * Automatic recommendation stays in the crisp @1x/@2x sweet spot (120–200 DPI).
     * Above ~220 DPI iOS CarPlay switches to oversized @3x scaling on 9–10" FHD/2K tablets.
     */
    const val AUTO_MIN_RECOMMENDED = 120
    const val AUTO_MAX_RECOMMENDED = 200

    private const val SMALL_FACTOR = 0.80
    private const val LARGE_FACTOR = 1.25

    data class SizeSteps(
        val small: Int,
        val medium: Int,
        val large: Int,
    )

    /**
     * Recommended CarPlay DPI for a display of [displayWidth]×[displayHeight] pixels and physical
     * [preset]. Computed from the actual CarPlay canvas (`CarPlayBoxMessages.openSize`) and capped
     * to [AUTO_MIN_RECOMMENDED]..[AUTO_MAX_RECOMMENDED], rounded to multiples of [SLIDER_STEP].
     */
    fun recommendedDpi(
        displayWidth: Int,
        displayHeight: Int,
        preset: DisplaySizePreset,
    ): Int {
        val (cw, ch) = CarPlayBoxMessages.openSize(displayWidth, displayHeight)
        val diagonalPx = sqrt((cw.toDouble() * cw) + (ch.toDouble() * ch))
        val physicalPpi = diagonalPx / preset.diagonalInch.toDouble()
        return roundToStep(physicalPpi)
            .coerceIn(AUTO_MIN_RECOMMENDED, AUTO_MAX_RECOMMENDED)
    }

    /** Quick-pick Small / Medium / Large steps around [recommended], each rounded to [SLIDER_STEP]. */
    fun sizeSteps(recommended: Int): SizeSteps {
        val med = roundToStep(recommended.toDouble()).coerceIn(SLIDER_MIN, SLIDER_MAX)
        val small = roundToStep(med * SMALL_FACTOR).coerceIn(SLIDER_MIN, med)
        val large = roundToStep(med * LARGE_FACTOR).coerceIn(med, SLIDER_MAX)
        return SizeSteps(small = small, medium = med, large = large)
    }

    /**
     * The DPI sent to CarPlay on connect:
     * - Manual ([storedCarPlayDpi] > 0): clamped to [MIN_DPI]..[MAX_DPI].
     * - Automatic (0) with a known [preset]: [recommendedDpi].
     * - Automatic (0) without a [preset]: [systemDensityDpi] (backwards-compatible fallback).
     */
    fun effectiveDpi(
        storedCarPlayDpi: Int,
        displayWidth: Int,
        displayHeight: Int,
        systemDensityDpi: Int,
        preset: DisplaySizePreset?,
    ): Int {
        if (storedCarPlayDpi > 0) return storedCarPlayDpi.coerceIn(MIN_DPI, MAX_DPI)
        if (preset != null) return recommendedDpi(displayWidth, displayHeight, preset)
        return systemDensityDpi.coerceAtLeast(1)
    }

    /**
     * The size CarPlay is asked for. The immersive modes draw under the navigation bar, so they take the
     * [real] panel size; the others stay inside the [reported] size, which leaves the bar out.
     */
    fun displaySize(
        mode: Settings.FullscreenMode,
        real: Pair<Int, Int>,
        reported: Pair<Int, Int>,
        orientation: Settings.ScreenOrientation = Settings.ScreenOrientation.SYSTEM,
    ): Pair<Int, Int> {
        val (w, h) = when (mode) {
            Settings.FullscreenMode.IMMERSIVE, Settings.FullscreenMode.IMMERSIVE_WITH_NOTCH -> real
            Settings.FullscreenMode.STATUS_ONLY, Settings.FullscreenMode.NONE -> reported
        }
        return when (orientation) {
            Settings.ScreenOrientation.PORTRAIT,
            Settings.ScreenOrientation.PORTRAIT_REVERSE -> minOf(w, h) to maxOf(w, h)
            Settings.ScreenOrientation.LANDSCAPE,
            Settings.ScreenOrientation.LANDSCAPE_REVERSE -> maxOf(w, h) to minOf(w, h)
            Settings.ScreenOrientation.SYSTEM,
            Settings.ScreenOrientation.AUTO -> w to h
        }
    }

    /** Physical size in mm that makes [px] pixels at [dpi] the density the user chose; the box accepts 1..1000. */
    fun physicalMm(px: Int, dpi: Int): Int =
        (px * 25.4 / dpi.coerceAtLeast(1)).roundToInt().coerceIn(1, 1000)

    /** Clamps user-typed input; 0 or negative means Automatic. */
    fun clampInput(dpi: Int): Int = if (dpi <= 0) 0 else dpi.coerceIn(MIN_DPI, MAX_DPI)

    private fun roundToStep(value: Double): Int =
        (value / SLIDER_STEP).roundToInt() * SLIDER_STEP
}
