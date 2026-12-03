package com.andrerinas.openheadunit.utils

/**
 * Step indices and visibility rules for the setup wizard (`OnboardingActivity`).
 * Pure Kotlin so step ordering and platform/connection skipping can be unit-tested without Android.
 */
object OnboardingStepPolicy {
    const val STEP_WELCOME = 0
    const val STEP_SAFETY = 1
    const val STEP_PLATFORM = 2
    const val STEP_CONNECTION = 3
    const val STEP_CARPLAY = 4
    const val STEP_VIDEO = 5
    const val STEP_DISPLAY = 6
    const val STEP_DPI = 7
    const val STEP_APPEARANCE = 8
    const val STEP_AUDIO = 9
    const val STEP_AUTOMATION = 10
    const val STEP_LAUNCHER = 11
    const val STEP_GPS = 12
    const val STEP_VEHICLE = 13
    const val STEP_PERMISSIONS = 14
    const val STEP_READY = 15
    const val STEP_COUNT = 16

    fun isHidden(
        step: Int,
        showsAndroidAuto: Boolean,
        showsCarPlay: Boolean,
        showsExternalGps: Boolean,
    ): Boolean = when (step) {
        STEP_CARPLAY -> !showsCarPlay
        STEP_DPI, STEP_VEHICLE -> !showsAndroidAuto
        STEP_GPS -> !showsExternalGps
        else -> false
    }

    fun visibleSteps(
        showsAndroidAuto: Boolean,
        showsCarPlay: Boolean,
        showsExternalGps: Boolean,
    ): List<Int> = (0 until STEP_COUNT).filter {
        !isHidden(it, showsAndroidAuto, showsCarPlay, showsExternalGps)
    }
}
