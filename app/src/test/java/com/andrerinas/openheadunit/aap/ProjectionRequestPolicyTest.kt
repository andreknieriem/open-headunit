package com.andrerinas.openheadunit.aap

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectionRequestPolicyTest {
    @Test fun videoSetupKeepsAnAlreadyResumedProjectionInItsWindow() {
        assertFalse(ProjectionRequestPolicy.shouldLaunch(transportStarted = true, fromVideoSetup = true, projectionResumed = true, hostBound = false))
    }

    @Test fun videoSetupCanStillOpenAProjectionFromTheBackground() {
        assertTrue(ProjectionRequestPolicy.shouldLaunch(transportStarted = true, fromVideoSetup = true, projectionResumed = false, hostBound = false))
    }

    @Test fun reconnectWaitsForTheHostsReplacementWindow() {
        assertFalse(ProjectionRequestPolicy.needsAutomaticWindow(projectionResumed = false, hostBound = true))
        assertFalse(ProjectionRequestPolicy.shouldLaunch(transportStarted = true, fromVideoSetup = true, projectionResumed = false, hostBound = true))
    }

    @Test fun explicitRequestStillRaisesALiveProjection() {
        for (resumed in listOf(false, true)) {
            for (bound in listOf(false, true)) {
                assertTrue(ProjectionRequestPolicy.shouldLaunch(transportStarted = true, fromVideoSetup = false, projectionResumed = resumed, hostBound = bound))
            }
        }
    }

    @Test fun requestsWithoutAVideoTransportDoNotOpenAWindow() {
        for (automatic in listOf(false, true)) {
            for (resumed in listOf(false, true)) {
                assertFalse(ProjectionRequestPolicy.shouldLaunch(transportStarted = false, fromVideoSetup = automatic, projectionResumed = resumed, hostBound = false))
            }
        }
    }
}
