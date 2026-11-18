package com.andrerinas.openheadunit.aap

/**
 * Whether a phone's VideoFocusRequest for PROJECTED on the main display is answered with a gain.
 *
 * Android Auto sends this request when it wants the picture back, for example right after the
 * handshake and when a navigation app resumes a route. It was never answered: the phone only got
 * the unsolicited gains the projection screen sends on its own schedule. A phone left waiting can
 * restart its projection (reported with Google Maps resuming a route while a second display was
 * announced), and answering costs one small message.
 *
 * The gain goes out only when the picture can be shown: the projection screen is in front and the
 * decoder has a valid surface. Otherwise nothing is sent, as before, and the projection screen
 * sends its own gain when its surface arrives. A projection paused by the device (reverse camera)
 * stays paused: that gate lives where focus is sent.
 */
object MainVideoFocusRequestPolicy {
    fun shouldGrant(projectionInFront: Boolean, decoderHasSurface: Boolean): Boolean =
        projectionInFront && decoderHasSurface
}
