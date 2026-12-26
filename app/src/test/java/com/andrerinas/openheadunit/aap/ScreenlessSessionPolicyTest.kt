package com.andrerinas.openheadunit.aap

import com.andrerinas.openheadunit.aap.ScreenlessSessionPolicy.ProjectionRequestAction
import org.junit.Assert.assertEquals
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
        assertEquals(
            ProjectionRequestAction.RAISE,
            ScreenlessSessionPolicy.projectionRequestAction(
                screenless = false, transportStarted = true,
            ),
        )
        assertEquals(
            ProjectionRequestAction.IGNORE,
            ScreenlessSessionPolicy.projectionRequestAction(
                screenless = true, transportStarted = true,
            ),
        )
        assertEquals(
            ProjectionRequestAction.IGNORE,
            ScreenlessSessionPolicy.projectionRequestAction(
                screenless = false, transportStarted = false,
            ),
        )
    }

    @Test
    fun `foreground projection request retakes video focus instead of raising`() {
        assertEquals(
            ProjectionRequestAction.RETAKE_VIDEO_FOCUS,
            ScreenlessSessionPolicy.projectionRequestAction(
                screenless = false, transportStarted = true, projectionForeground = true,
            ),
        )
        assertEquals(
            ProjectionRequestAction.IGNORE,
            ScreenlessSessionPolicy.projectionRequestAction(
                screenless = true, transportStarted = true, projectionForeground = true,
            ),
        )
        assertEquals(
            ProjectionRequestAction.IGNORE,
            ScreenlessSessionPolicy.projectionRequestAction(
                screenless = false, transportStarted = false, projectionForeground = true,
            ),
        )
    }
}
