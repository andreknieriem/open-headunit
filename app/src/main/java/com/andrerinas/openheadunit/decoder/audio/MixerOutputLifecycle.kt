package com.andrerinas.openheadunit.decoder.audio

/** Output-thread state: warm only after a playback request, and drain before parking. */
internal class MixerOutputLifecycle(private val keepOutputActive: Boolean) {
    enum class Action { WAIT, START, WRITE, PAUSE }
    enum class Reclaim { SKIP, PLAY, PLAY_THEN_PAUSE }
    private var started = false
    private var idleSinceMs = -1L

    /** Replayed audio on a new device starts a fresh drain deadline, even in a silent cycle. */
    fun outputProgress(nowMs: Long) { idleSinceMs = nowMs }

    /** Immediately parks an active output when buffered PCM is discarded across a transient interruption. */
    fun pauseNow(): Boolean {
        if (!started) return false
        started = false
        idleSinceMs = -1L
        return true
    }

    /** Read-only: the reclaim step must not move the lifecycle. */
    fun mediaKeyReclaim(audioTrackOpen: Boolean, terminal: Boolean): Reclaim = when {
        !audioTrackOpen || terminal -> Reclaim.SKIP
        started -> Reclaim.PLAY
        else -> Reclaim.PLAY_THEN_PAUSE
    }

    fun update(nowMs: Long, idle: Boolean, warming: Boolean, receivedAudio: Boolean,
               drainMs: Long, consumed: Boolean = true): Action {
        if (!started) {
            idleSinceMs = -1L
            if (idle && !warming) return Action.WAIT
            started = true
            return Action.START
        }
        if (idle && !warming && (!keepOutputActive || !receivedAudio)) {
            if (idleSinceMs < 0) idleSinceMs = nowMs
            if (consumed && nowMs - idleSinceMs >= drainMs) {
                started = false
                idleSinceMs = -1L
                return Action.PAUSE
            }
        } else idleSinceMs = -1L
        return Action.WRITE
    }
}
