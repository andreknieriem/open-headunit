package com.andrerinas.openheadunit.decoder.audio

/** Output-thread state: warm only after a playback request, and drain before parking. */
internal class MixerOutputLifecycle(private val keepOutputActive: Boolean) {
    enum class Action { WAIT, START, WRITE, PAUSE }
    enum class Reclaim(val log: String) {
        PLAY("play"), PLAY_THEN_PAUSE("play-then-pause"),
        SKIP_TERMINAL("skip reason=terminal"), SKIP_NO_OUTPUT("skip reason=no-output"),
        SKIP_NOT_AUDIOTRACK("skip reason=not-audiotrack")
    }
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
    fun mediaKeyReclaim(outputOpen: Boolean, audioTrack: Boolean, terminal: Boolean): Reclaim = when {
        terminal -> Reclaim.SKIP_TERMINAL
        !outputOpen -> Reclaim.SKIP_NO_OUTPUT
        !audioTrack -> Reclaim.SKIP_NOT_AUDIOTRACK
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

    companion object {
        /** True when a mixer asked to reclaim has no open output and may open an AudioTrack. */
        fun openForReclaim(asked: Boolean, outputOpen: Boolean, terminal: Boolean, aaudio: Boolean): Boolean =
            asked && !outputOpen && !terminal && !aaudio
    }
}
