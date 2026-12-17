package com.andrerinas.openheadunit.decoder.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioManager
import com.andrerinas.openheadunit.aap.protocol.Channel

/**
 * How Android Auto and CarPlay audio is described to the system: by legacy stream type, as this app
 * always has, or by [AudioAttributes] usage, the way apps built into a car do it.
 *
 * Android Automotive OS (AAOS) routes audio and arbitrates focus by usage. Its CarAudioService puts
 * each usage in a volume group and on an output bus, and decides from the usages involved whether a
 * new sound ducks, pauses or waits for the one playing. The stream mapping that works on an ordinary
 * Android head unit sends the guidance channel there as STREAM_VOICE_CALL, which is
 * USAGE_VOICE_COMMUNICATION: directions then use the phone-call volume, pause the music instead of
 * ducking it, and can be held off by the car's call rules. [carOutput] gives each channel the usage a
 * car-native app would use instead.
 *
 * [Mode.AUTO], the stored default, picks usages only on a device that declares
 * [FEATURE_AUTOMOTIVE]. Everywhere else, and always in [Mode.STREAMS], nothing changes: the stream
 * the user chose per channel in Audio Streams settings is played and focus is asked for exactly as
 * before. [streamUsage] and [streamContentType] are that existing focus mapping, moved here so the
 * Android Auto and CarPlay paths share it and a test can pin it.
 *
 * Pure and unit-tested. The constants below are compile-time ints, inlined into this class; they reach
 * the framework only behind the callers' SDK_INT checks, so InlinedApi is suppressed here.
 */
@SuppressLint("InlinedApi")
object AudioRoutingPolicy {

    /** User choice. Stored as an ordinal in settings. */
    enum class Mode(val value: Int) {
        /** Car usages on an Android Automotive OS car, Android streams everywhere else. */
        AUTO(0),

        /** Android streams everywhere: the per-channel stream choices apply, as they always have. */
        STREAMS(1),

        /** Car usages everywhere, for a head unit that routes by usage but is not detected. */
        CAR_USAGES(2);

        companion object {
            private val map = values().associateBy(Mode::value)
            fun fromInt(value: Int): Mode = map[value] ?: AUTO
        }
    }

    /** PackageManager.FEATURE_AUTOMOTIVE, which the SDK only names from API 23. */
    const val FEATURE_AUTOMOTIVE = "android.hardware.type.automotive"

    /**
     * Usages need AudioTrack.Builder, API 23. Older units keep streams whatever the choice; Android
     * Automotive itself starts at API 28.
     */
    const val MIN_SDK_CAR_USAGES = 23

    fun usesCarUsages(mode: Mode, isAutomotive: Boolean, sdkInt: Int): Boolean {
        if (sdkInt < MIN_SDK_CAR_USAGES) return false
        return when (mode) {
            Mode.AUTO -> isAutomotive
            Mode.STREAMS -> false
            Mode.CAR_USAGES -> true
        }
    }

    /**
     * The attributes of one output or focus request when car usages apply. [legacyStream] is the
     * stream the platform itself maps [usage] to (AudioAttributes.toLegacyStreamType); it is used
     * only where Android has no usage-based call: stream-based focus below API 26, the deprecated
     * AudioTrack constructor fallback, and the AAudio gate.
     */
    data class CarUsage(val usage: Int, val contentType: Int, val legacyStream: Int) {
        val isMedia: Boolean get() = usage == AudioAttributes.USAGE_MEDIA
    }

    private val MEDIA = CarUsage(
        AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_MUSIC, AudioManager.STREAM_MUSIC)
    private val NAVIGATION = CarUsage(
        AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, AudioAttributes.CONTENT_TYPE_SPEECH, AudioManager.STREAM_MUSIC)
    private val ASSISTANT = CarUsage(
        AudioAttributes.USAGE_ASSISTANT, AudioAttributes.CONTENT_TYPE_SPEECH, AudioManager.STREAM_MUSIC)
    private val SYSTEM_SOUND = CarUsage(
        AudioAttributes.USAGE_ASSISTANCE_SONIFICATION, AudioAttributes.CONTENT_TYPE_SONIFICATION, AudioManager.STREAM_SYSTEM)

    /**
     * What one channel plays as. The guidance channel carries the assistant's replies as well as
     * directions, on one track; it is labelled as navigation, which is most of what it carries, because
     * changing a track's usage means rebuilding it in the middle of the stream.
     */
    fun carOutput(channel: Int): CarUsage = when (channel) {
        Channel.ID_AU1 -> NAVIGATION
        Channel.ID_AU2 -> SYSTEM_SOUND
        else -> MEDIA
    }

    /**
     * The focus the dynamic playback path takes for [channel], the first channel to play. Media keeps
     * the transient gain it always used (see AapAudio.requestPlaybackFocus); directions and chimes ask
     * to duck, so the car lowers its radio under a prompt instead of pausing it.
     */
    fun carPlaybackFocusGain(channel: Int): Int = when (channel) {
        Channel.ID_AU1, Channel.ID_AU2 -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        else -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
    }

    /**
     * The channel whose usage a playback focus request carries when several play at once: media when
     * it is among them, since that is the focus the car must not take back for a prompt.
     */
    fun carPlaybackFocusChannel(active: Collection<Int>): Int = when {
        active.isEmpty() || Channel.ID_AUD in active -> Channel.ID_AUD
        else -> active.minOrNull()!!
    }

    /**
     * Focus the phone asks for arrives on the control channel, so it names a gain and no channel. The
     * gain says what it is for: Android Auto asks GAIN for media, GAIN_TRANSIENT for the assistant and
     * GAIN_TRANSIENT_MAY_DUCK for a direction. Static focus's permanent grab is a GAIN too, so it
     * becomes USAGE_MEDIA, the same usage it already had through STREAM_MUSIC.
     */
    fun carProtocolFocus(focusGain: Int): CarUsage = when (focusGain) {
        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK -> NAVIGATION
        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT -> ASSISTANT
        else -> MEDIA
    }

    /** The usage a stream-based focus request carries on API 26+. Unchanged from before this policy. */
    fun streamUsage(stream: Int): Int = when (stream) {
        AudioManager.STREAM_NOTIFICATION -> AudioAttributes.USAGE_NOTIFICATION
        AudioManager.STREAM_VOICE_CALL -> AudioAttributes.USAGE_VOICE_COMMUNICATION
        else -> AudioAttributes.USAGE_MEDIA
    }

    /** The content type paired with [streamUsage]. Unchanged from before this policy. */
    fun streamContentType(usage: Int): Int =
        if (usage == AudioAttributes.USAGE_MEDIA) AudioAttributes.CONTENT_TYPE_MUSIC
        else AudioAttributes.CONTENT_TYPE_SPEECH

    /**
     * The stream a local volume step goes to so it moves the media that is playing. With car usages
     * the media channel plays as USAGE_MEDIA, which the platform maps to STREAM_MUSIC, whatever was
     * picked in Audio Streams.
     */
    fun mediaVolumeStream(carUsages: Boolean, mediaAudioStream: Int): Int =
        if (carUsages) AudioManager.STREAM_MUSIC else mediaAudioStream
}
