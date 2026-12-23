package com.andrerinas.openheadunit.aap

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenlessSessionPolicyTest {

    @Test
    fun `only a no_ui session that raised nothing starts without the screen`() {
        assertTrue(ScreenlessSessionPolicy.startsWithoutScreen(askedWithoutScreen = true, raiseAttempted = false))
        assertFalse(ScreenlessSessionPolicy.startsWithoutScreen(askedWithoutScreen = true, raiseAttempted = true))
        assertFalse(ScreenlessSessionPolicy.startsWithoutScreen(askedWithoutScreen = false, raiseAttempted = false))
        assertFalse(ScreenlessSessionPolicy.startsWithoutScreen(askedWithoutScreen = false, raiseAttempted = true))
    }

    @Test
    fun `the phone's projection request is not followed in a screenless session`() {
        assertTrue(ScreenlessSessionPolicy.followsProjectionRequest(screenless = false, transportStarted = true))
        assertFalse(ScreenlessSessionPolicy.followsProjectionRequest(screenless = true, transportStarted = true))
        assertFalse(ScreenlessSessionPolicy.followsProjectionRequest(screenless = false, transportStarted = false))
        assertFalse(ScreenlessSessionPolicy.followsProjectionRequest(
            screenless = false, transportStarted = true, projectionForeground = true
        ))
    }
}
