package com.andrerinas.openheadunit.decoder.audio

import android.media.AudioManager
import com.andrerinas.openheadunit.aap.protocol.Channel

/**
 * Whether to take system audio focus away from other players on the head unit, for both routes that
 * do it: [shouldAcquire] for the dynamic path, which holds focus while an AA audio channel plays,
 * and [shouldAcquirePermanent] for static mode, which holds it for the whole session.
 *
 * Taking focus exists so a *local* player — typically the car's FM radio — pauses while AA audio
 * plays and resumes when it stops. It backfires when the other player is the head unit's Bluetooth
 * A2DP sink: AOSP's `A2dpSinkStreamHandler` answers the focus loss with an AVRCP passthrough PAUSE
 * to the source device, and that source is the very phone feeding the AA stream. On the dynamic
 * path the phone pauses, Android Auto tears the audio sink down, we release focus, the phone
 * resumes, and the whole thing repeats every few seconds. Nothing in the focus API distinguishes
 * the two cases, so this decides it from context instead.
 *
 * The dynamic path decides it by trying. A connected A2DP link used to veto the grab outright, but
 * plenty of units have one connected and idle while AA audio arrives over USB, and a factory head
 * unit that routes its amplifier from audio focus then plays nothing at all. So [shouldAcquire]
 * takes focus and lets the self-defeating detector — the thing that observes the harm instead of
 * guessing at it — stop us after two cycles. The veto stays on the static path, which has no
 * detector.
 *
 * The two entry points are exact complements on the `staticAudioFocus` axis: whichever route is
 * live, the other declines, so they can never both hold focus. A test asserts it.
 *
 * Pure and unit-tested; the I/O and the runtime bookkeeping live in [AapAudio] and [com.andrerinas.openheadunit.aap.AapService].
 */
object PlaybackFocusPolicy {

    /** User override for the automatic behaviour. Stored as an ordinal in settings. */
    enum class Mode(val value: Int) {
        /** Take focus until we observe it silencing the phone we are projecting. */
        AUTO(0),

        /** Always take focus. For units where the automatic answer comes out wrong. */
        ALWAYS(1),

        /** Never take focus. */
        NEVER(2);

        companion object {
            private val map = values().associateBy(Mode::value)
            fun fromInt(value: Int): Mode = map[value] ?: AUTO
        }
    }

    /**
     * @param isAudioChannel   the channel is one of AUDIO / AUDIO1 / AUDIO2.
     * @param staticAudioFocus static mode holds focus permanently and manages it elsewhere, so the
     *                         dynamic path must keep its hands off entirely.
     * @param selfDefeatingLatched we already observed the phone cut its own audio right after we
     *                          took focus, more than once. This is the answer that decides AUTO.
     * @param isLoopbackSession Self Mode, which announces no media or speech sink, so the player we
     *                          would evict is the one on this device. The latch cannot learn this
     *                          one: it counts only the media channel, and that channel never opens
     *                          here. Outranks every mode, [Mode.ALWAYS] included.
     */
    fun shouldAcquire(
        mode: Mode,
        staticAudioFocus: Boolean,
        audioSinkEnabled: Boolean,
        isAudioChannel: Boolean,
        selfDefeatingLatched: Boolean,
        isLoopbackSession: Boolean
    ): Boolean {
        if (isLoopbackSession) return false
        // Pre-existing gates, unchanged: these decide whether the dynamic path runs at all.
        if (staticAudioFocus || !audioSinkEnabled || !isAudioChannel) return false

        return when (mode) {
            Mode.NEVER -> false
            Mode.ALWAYS -> true
            Mode.AUTO -> !selfDefeatingLatched
        }
    }

    /**
     * The static-mode counterpart of [shouldAcquire]: whether to take the permanent
     * `AUDIOFOCUS_GAIN` that static mode holds for a whole session, grabbed at connect time before
     * any audio exists.
     *
     * Same harm as the dynamic path — an A2DP sink answers our focus loss by pausing the phone we
     * project — but a permanent `AUDIOFOCUS_LOSS` is not a `LOSS_TRANSIENT`: the sink pauses once and
     * does not resume when we abandon focus, so the failure is a session that starts silent rather
     * than one that cycles.
     *
     * That is why this path still refuses on a connected Bluetooth media link where the dynamic path
     * now tries: there is nothing here for the latch to observe. It counts media channels closing
     * shortly after a grab, and static mode grabs once, outside any channel's lifetime. A unit whose
     * probe reads nothing therefore needs [Mode.NEVER] set by hand.
     */
    fun shouldAcquirePermanent(
        mode: Mode,
        staticAudioFocus: Boolean,
        audioSinkEnabled: Boolean,
        btMediaLinkActive: Boolean,
        isLoopbackSession: Boolean
    ): Boolean {
        // Self Mode: a session-long GAIN is a permanent LOSS for the player on this device, which
        // pauses once and never resumes. See shouldAcquire.
        if (isLoopbackSession) return false
        // Pre-existing gates, unchanged: the permanent grab belongs to static mode alone.
        if (!staticAudioFocus || !audioSinkEnabled) return false

        return when (mode) {
            Mode.NEVER -> false
            Mode.ALWAYS -> true
            Mode.AUTO -> !btMediaLinkActive
        }
    }

    /**
     * Static focus never tells the phone that another app took over, so AA plays on and HCN firmware
     * closes that app. With keep-alive active the session runs dynamic focus whatever [setting] says.
     */
    fun sessionStaticFocus(setting: Boolean, keepAlive: Boolean): Boolean = setting && !keepAlive

    /**
     * The gain sent to the system. HCN firmware lists an app that asks for permanent GAIN and later
     * force stops other players for it, so with keep-alive active ask transient.
     */
    fun protocolSystemGain(focusRequest: Int, keepAlive: Boolean): Int =
        if (keepAlive && focusRequest == AudioManager.AUDIOFOCUS_GAIN) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        else focusRequest

    /**
     * The gain for the dynamic playback request. A navigation prompt alone may ask other apps to
     * play quietly when [duckForPrompts] is on; anything else, media or none, stops them.
     */
    fun playbackGain(duckForPrompts: Boolean, activeChannels: Set<Int>): Int =
        if (duckForPrompts && activeChannels.size == 1 && Channel.ID_AU1 in activeChannels)
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT

    /**
     * Whether an audio channel that stopped this soon after we took focus should count towards the
     * latch. Measured on the reporting unit, the phone paused within 60-660 ms of the grant and
     * Android Auto dropped the sink 3.4-4.1 s later; a track a listener actually chose to stop
     * lasts far longer than the window.
     *
     * Only the media channel qualifies — speech and system-sound channels are short by nature, so
     * counting them would latch on a single navigation prompt.
     */
    fun countsAsSelfDefeating(isMediaChannel: Boolean, msSinceAcquire: Long): Boolean =
        isMediaChannel && msSinceAcquire in 0L until SELF_DEFEATING_WINDOW_MS

    /** Consecutive self-defeating stops before we stop taking focus. Remembered across sessions, so
     *  a unit that behaves this way pays for the trial once rather than at every connect. */
    const val SELF_DEFEATING_LIMIT = 2

    const val SELF_DEFEATING_WINDOW_MS = 5_000L

    const val DRAIN_POLL_MS = 50L
    const val OPEN_INPUT_POLL_MS = 500L

    /**
     * Grace window after regaining playback focus from a transient interruption (for example, a
     * phone call or ringtone). Android Auto on the phone takes ~2-3 seconds after hangup to send a
     * new Media Start; holding system focus across that gap prevents the car's audio router (such
     * as the native FM radio) from dropping to idle and bleeding through before media resumes. If
     * nothing resumes within this window, focus is cleanly abandoned.
     */
    const val POST_TRANSIENT_GAIN_HOLD_MS = 4_000L

    /**
     * Time limit before re-probing playback focus while transiently suspended on a media stream
     * that never stops. Guards units (e.g. API 22 head units in issue #1099) that deliver
     * `AUDIOFOCUS_LOSS_TRANSIENT` without ever delivering `AUDIOFOCUS_GAIN`: if Android grants
     * focus again, suspension ends; if a real call still holds exclusive focus, the denial keeps
     * audio muted until the next retry or `AUDIOFOCUS_GAIN`.
     */
    const val TRANSIENT_SUSPEND_RETRY_MS = 15_000L

    /** Whether a transient playback focus loss should suspend media output. */
    fun shouldSuspendForTransientLoss(
        staticAudioFocus: Boolean,
        holdingPlaybackFocus: Boolean,
        causedByOwnProtocolRequest: Boolean,
    ): Boolean = !staticAudioFocus && holdingPlaybackFocus && !causedByOwnProtocolRequest

    /**
     * Only media packets are dropped while suspended; guidance and assistant prompts pass through.
     */
    fun shouldDropPacketWhileSuspended(
        isMediaChannel: Boolean,
        staticAudioFocus: Boolean,
        transientlySuspended: Boolean,
    ): Boolean = isMediaChannel && !staticAudioFocus && transientlySuspended

    /** A drain poll can release only an owner whose input closed or that lost its channel.
     * While every leased input is open, a slow poll is only a safety net. 0 means no poll. */
    internal fun drainPollDelayMs(leased: Map<Int, PlaybackFocusLease.Activity>,
                                  mayDrain: (Int, Any) -> Boolean): Long = when {
        leased.isEmpty() -> 0L
        leased.any { (channel, activity) -> mayDrain(channel, activity.owner) } -> DRAIN_POLL_MS
        else -> OPEN_INPUT_POLL_MS
    }

    /**
     * Whether a system audio-focus callback means another media source (for example the car's
     * native FM radio) took permanent focus and we should forward an unsolicited `STATE_LOSS` to
     * the phone.
     *
     * Only permanent `AUDIOFOCUS_LOSS` (-1) qualifies: transient losses (-2, -3) pause or duck
     * briefly without tearing down AA media. Static mode, Self Mode, disabled sinks, and callbacks
     * for focus we no longer hold (including self-eviction when the protocol path takes permanent
     * `GAIN`) are ignored.
     */
    fun shouldNotifyFocusLoss(
        focusChange: Int,
        staticAudioFocus: Boolean,
        audioSinkEnabled: Boolean,
        isLoopbackSession: Boolean,
        heldFocus: Boolean
    ): Boolean =
        focusChange == SYSTEM_AUDIOFOCUS_LOSS &&
            !staticAudioFocus &&
            audioSinkEnabled &&
            !isLoopbackSession &&
            heldFocus

    /** Mirrors [android.media.AudioManager.AUDIOFOCUS_LOSS] without an Android import. */
    private const val SYSTEM_AUDIOFOCUS_LOSS = -1
}
