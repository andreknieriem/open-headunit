package com.andrerinas.openheadunit.decoder.audio

/** Back off only when AudioTrack accepts no PCM and its playback head gives a known reserve.
 * The hint never permits a write: the next call still checks admission. Sleep one mixer
 * cycle, the time the refused block needs to play out, but at most a quarter of the queued
 * reserve and at least 1 ms. Unknown heads keep 1 ms retries. */
internal class AudioTrackWritePacer {
    var delayMs = 1L
        private set

    fun full(queuedFrames: Long) {
        delayMs = (queuedFrames / (48 * 4)).coerceIn(1L, MAX_DELAY_MS)
    }

    fun reset() {
        delayMs = 1
    }

    companion object {
        /** One 10 ms mixer cycle. */
        const val MAX_DELAY_MS = 10L
    }
}
