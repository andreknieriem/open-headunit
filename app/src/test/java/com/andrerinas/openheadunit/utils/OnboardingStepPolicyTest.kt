package com.andrerinas.openheadunit.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingStepPolicyTest {

    @Test
    fun `Android Auto only hides CarPlay step and keeps AA steps`() {
        val visible = OnboardingStepPolicy.visibleSteps(
            showsAndroidAuto = true,
            showsCarPlay = false,
            showsExternalGps = true,
        )
        assertFalse(OnboardingStepPolicy.STEP_CARPLAY in visible)
        assertTrue(OnboardingStepPolicy.STEP_PLATFORM in visible)
        assertTrue(OnboardingStepPolicy.STEP_DPI in visible)
        assertTrue(OnboardingStepPolicy.STEP_GPS in visible)
        assertTrue(OnboardingStepPolicy.STEP_VEHICLE in visible)
    }

    @Test
    fun `CarPlay only shows CarPlay step and skips AA DPI, GPS, and Vehicle steps`() {
        val visible = OnboardingStepPolicy.visibleSteps(
            showsAndroidAuto = false,
            showsCarPlay = true,
            showsExternalGps = false,
        )
        assertTrue(OnboardingStepPolicy.STEP_PLATFORM in visible)
        assertTrue(OnboardingStepPolicy.STEP_CONNECTION in visible)
        assertTrue(OnboardingStepPolicy.STEP_CARPLAY in visible)
        assertTrue(OnboardingStepPolicy.STEP_VIDEO in visible)
        assertTrue(OnboardingStepPolicy.STEP_DISPLAY in visible)
        assertFalse(OnboardingStepPolicy.STEP_DPI in visible)
        assertFalse(OnboardingStepPolicy.STEP_GPS in visible)
        assertFalse(OnboardingStepPolicy.STEP_VEHICLE in visible)
    }

    @Test
    fun `Both platforms show CarPlay and AA steps`() {
        val visible = OnboardingStepPolicy.visibleSteps(
            showsAndroidAuto = true,
            showsCarPlay = true,
            showsExternalGps = true,
        )
        assertTrue(OnboardingStepPolicy.STEP_CARPLAY in visible)
        assertTrue(OnboardingStepPolicy.STEP_DPI in visible)
        assertTrue(OnboardingStepPolicy.STEP_GPS in visible)
        assertTrue(OnboardingStepPolicy.STEP_VEHICLE in visible)
    }
}
