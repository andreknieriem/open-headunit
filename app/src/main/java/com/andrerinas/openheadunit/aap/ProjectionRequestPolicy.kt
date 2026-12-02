package com.andrerinas.openheadunit.aap

internal object ProjectionRequestPolicy {
    const val EXTRA_VIDEO_SETUP = "com.andrerinas.openheadunit.extra.VIDEO_SETUP"

    // A resumed projection already has a window. An application-context launch can open a
    // second one on the default display when the first is hosted on another display.
    fun shouldLaunch(transportStarted: Boolean, fromVideoSetup: Boolean, projectionResumed: Boolean, hostBound: Boolean): Boolean =
        transportStarted && (!fromVideoSetup || needsAutomaticWindow(projectionResumed, hostBound))

    fun needsAutomaticWindow(projectionResumed: Boolean, hostBound: Boolean): Boolean =
        !projectionResumed && !hostBound
}
