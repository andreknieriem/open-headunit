package com.andrerinas.openheadunit.utils

/**
 * Pure decision logic for ambient light-sensor day/night switching.
 *
 * Combines three layers to prevent distracting flickering under clouds, trees, or streetlights:
 * 1. Exponential moving average (EMA) smoothing on raw sensor readings.
 * 2. Proportional hysteresis with a minimum floor (night below [thresholdLux], day at or above
 *    [thresholdLux] + margin) so both low thresholds (e.g. 20 Lux) and high thresholds
 *    (e.g. 1500 Lux) have a meaningful deadband.
 * 3. Configurable switching delay before committing a state change.
 */
object LightSensorNightPolicy {

    const val DEFAULT_HYSTERESIS_PERCENT = 20
    const val MIN_HYSTERESIS_PERCENT = 0
    const val MAX_HYSTERESIS_PERCENT = 100
    const val MIN_HYSTERESIS_LUX = 10f

    const val DEFAULT_DELAY_SEC = 5
    const val MIN_DELAY_SEC = 0
    const val MAX_DELAY_SEC = 30

    /** EMA smoothing factor applied to each new sensor sample after the first reading. */
    const val DEFAULT_SMOOTHING_ALPHA = 0.25f

    /**
     * Computes the day-return hysteresis margin in Lux above [thresholdLux].
     * Returns 0 when [hysteresisPercent] <= 0 so users can explicitly disable hysteresis.
     */
    fun hysteresisMarginLux(thresholdLux: Int, hysteresisPercent: Int): Float {
        val clampedPercent = hysteresisPercent.coerceIn(MIN_HYSTERESIS_PERCENT, MAX_HYSTERESIS_PERCENT)
        if (clampedPercent == 0) return 0f
        val proportional = thresholdLux.coerceAtLeast(0) * (clampedPercent / 100f)
        return maxOf(MIN_HYSTERESIS_LUX, proportional)
    }

    /**
     * Smooths a new raw light-sensor reading into [previousSmoothed] using an EMA filter.
     * On the first reading ([previousSmoothed] < 0f), returns [rawLux] directly.
     */
    fun smoothLux(
        previousSmoothed: Float,
        rawLux: Float,
        alpha: Float = DEFAULT_SMOOTHING_ALPHA,
    ): Float {
        val safeRaw = rawLux.coerceAtLeast(0f)
        if (previousSmoothed < 0f) return safeRaw
        val a = alpha.coerceIn(0f, 1f)
        return previousSmoothed + a * (safeRaw - previousSmoothed)
    }

    /**
     * Resolves whether night mode should be active for a smoothed ambient light reading.
     *
     * - If currently Day: switches to Night when [smoothedLux] < [thresholdLux].
     * - If currently Night: stays Night until [smoothedLux] >= [thresholdLux] + hysteresis margin.
     */
    fun resolveNight(
        smoothedLux: Float,
        currentlyNight: Boolean,
        thresholdLux: Int,
        hysteresisPercent: Int,
    ): Boolean {
        if (smoothedLux < 0f) return currentlyNight
        val safeThreshold = thresholdLux.coerceAtLeast(0).toFloat()
        return if (currentlyNight) {
            smoothedLux < (safeThreshold + hysteresisMarginLux(thresholdLux, hysteresisPercent))
        } else {
            smoothedLux < safeThreshold
        }
    }

    /** Converts a user-configured delay in seconds to a clamped debounce duration in milliseconds. */
    fun delayMs(delaySec: Int): Long =
        delaySec.coerceIn(MIN_DELAY_SEC, MAX_DELAY_SEC).toLong() * 1000L
}
