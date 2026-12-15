package com.andrerinas.openheadunit.main

/** When the plain service start may wait for the home screen's first frame. */
internal object ServiceStartPolicy {
    /** The start still happens with no frame: screen off, or a window that never draws. */
    const val FALLBACK_MS = 3000L

    /** An automatic launch is there to connect, so only a launch by hand draws first. */
    fun waitsForFirstFrame(launchSource: String?, serviceRunning: Boolean): Boolean =
        launchSource == null && !serviceRunning

    /** A service that an action intent created first has run its own start checks. */
    fun sendsDeferredStart(serviceRunning: Boolean): Boolean = !serviceRunning
}
