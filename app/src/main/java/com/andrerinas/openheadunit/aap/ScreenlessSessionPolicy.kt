package com.andrerinas.openheadunit.aap

/**
 * A session asked for with no_ui: it runs behind whatever is on screen until something raises the
 * projection. Audio, navigation data and a second display need no projection screen.
 */
object ScreenlessSessionPolicy {

    /**
     * The projection screen starts the message loop once its surface is ready. When the session was
     * asked for without the screen and no raise went out, nothing else would start it, and the
     * session would sit after the handshake until the phone gave up.
     */
    fun startsWithoutScreen(askedWithoutScreen: Boolean, raiseAttempted: Boolean): Boolean =
        askedWithoutScreen && !raiseAttempted

    /**
     * The phone's video setup asks for the projection screen on every connect. Following that in a
     * screenless session would raise it after all.
     */
    fun followsProjectionRequest(screenless: Boolean, transportStarted: Boolean): Boolean =
        !screenless && transportStarted
}
