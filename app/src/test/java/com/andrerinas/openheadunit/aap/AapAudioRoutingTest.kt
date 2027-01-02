package com.andrerinas.openheadunit.aap

import android.app.Application
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Looper
import com.andrerinas.openheadunit.aap.protocol.Channel
import com.andrerinas.openheadunit.decoder.audio.AudioDecoder
import com.andrerinas.openheadunit.decoder.audio.AudioRoutingPolicy
import com.andrerinas.openheadunit.decoder.audio.AudioTimeCorrectionMode
import com.andrerinas.openheadunit.decoder.audio.PlaybackFocusPolicy
import com.andrerinas.openheadunit.utils.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * What AapAudio hands the decoder and AudioManager for each channel, per routing.
 *
 * The stream cases pin the behaviour every non-automotive head unit has today: the same stream per
 * channel, the same focus attributes and gains. Only the car-usage cases may differ from it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
@ConscryptMode(ConscryptMode.Mode.OFF)
class AapAudioRoutingTest {

    private class Fixture(
        separate: Boolean = false,
        carUsages: Boolean = false,
        staticFocus: Boolean = false,
        mediaStream: Int = AudioManager.STREAM_MUSIC,
        keepAlive: Boolean = false
    ) {
        val session = AudioDecoder.PlaybackSession(AudioDecoder.PlaybackCallbacks())
        val decoder = mock<AudioDecoder>()
        val audioManager = mock<AudioManager> {
            on { getStreamMaxVolume(any()) } doReturn 15
            on { requestAudioFocus(any<AudioFocusRequest>()) } doReturn AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        val settings = mock<Settings> {
            on { playbackFocusMode } doReturn PlaybackFocusPolicy.Mode.ALWAYS
            on { audioMatchingMode } doReturn AudioTimeCorrectionMode.OHU
            on { enableAudioSink } doReturn true
            on { staticAudioFocus } doReturn staticFocus
            on { separateAudioStreams } doReturn separate
            on { mediaAudioStream } doReturn mediaStream
            on { guidanceAudioStream } doReturn AudioManager.STREAM_VOICE_CALL
            on { systemAudioStream } doReturn AudioManager.STREAM_NOTIFICATION
            on { usesCarAudioUsages } doReturn carUsages
        }
        /** channel -> (stream, carUsage) as handed to AudioDecoder.start. */
        val starts = mutableMapOf<Int, Pair<Int, AudioRoutingPolicy.CarUsage?>>()
        var callbacks: AudioDecoder.PlaybackCallbacks? = null
        val audio: AapAudio

        init {
            whenever(decoder.openSession(any())).thenAnswer {
                callbacks = it.getArgument(0)
                session
            }
            doAnswer {
                starts[it.getArgument(0)] = it.getArgument<Int>(1) to it.getArgument<AudioRoutingPolicy.CarUsage?>(15)
                null
            }.whenever(decoder).start(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), eq(session), any(), anyOrNull())
            audio = AapAudio(decoder, audioManager, settings, keepAlive = { keepAlive })
        }

        fun buildAll() = listOf(Channel.ID_AUD, Channel.ID_AU1, Channel.ID_AU2).forEach { audio.precreateAudioTrack(it) }

        /** The request the phone's AudioFocusRequestNotification, or static focus, makes. */
        fun protocolFocus(gain: Int, stream: Int = audio.streamFor(Channel.ID_CTR)): AudioFocusRequest {
            audio.postProtocolFocusChange(stream, gain, AudioManager.OnAudioFocusChangeListener { })
            shadowOf(Looper.getMainLooper()).idle()
            return argumentCaptor<AudioFocusRequest>().apply { verify(audioManager).requestAudioFocus(capture()) }.lastValue
        }

        /** The request the dynamic playback path makes when [channel] is the first to play. */
        fun playbackFocus(channel: Int): AudioFocusRequest {
            val owner = Any()
            callbacks!!.registered(channel, owner)
            callbacks!!.activity(channel, owner)
            shadowOf(Looper.getMainLooper()).idle()
            return argumentCaptor<AudioFocusRequest>().apply { verify(audioManager).requestAudioFocus(capture()) }.lastValue
        }
    }

    private fun AudioFocusRequest.summary() = Triple(audioAttributes.usage, audioAttributes.contentType, focusGain)

    // --- Android streams: today's behaviour, unchanged ---

    @Test fun `default streams play every channel on the media stream`() {
        val f = Fixture()
        f.buildAll()
        assertEquals(mapOf(
            Channel.ID_AUD to (AudioManager.STREAM_MUSIC to null),
            Channel.ID_AU1 to (AudioManager.STREAM_MUSIC to null),
            Channel.ID_AU2 to (AudioManager.STREAM_MUSIC to null)
        ), f.starts)
    }

    @Test fun `separate streams keep music, voice call and notification`() {
        val f = Fixture(separate = true)
        f.buildAll()
        assertEquals(mapOf(
            Channel.ID_AUD to (AudioManager.STREAM_MUSIC to null),
            Channel.ID_AU1 to (AudioManager.STREAM_VOICE_CALL to null),
            Channel.ID_AU2 to (AudioManager.STREAM_NOTIFICATION to null)
        ), f.starts)
    }

    @Test fun `a picked media stream still applies`() {
        val f = Fixture(mediaStream = AudioManager.STREAM_ALARM)
        f.buildAll()
        assertEquals(AudioManager.STREAM_ALARM to null, f.starts[Channel.ID_AU1])
    }

    @Test fun `stream protocol focus keeps media attributes and the phone's gain`() {
        for (gain in listOf(AudioManager.AUDIOFOCUS_GAIN, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)) {
            val request = Fixture(separate = true).protocolFocus(gain)
            assertEquals("gain=$gain", Triple(AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_MUSIC, gain),
                request.summary())
        }
    }

    @Test fun `stream protocol focus follows a picked voice call media stream`() {
        // The old inline mapping: a media stream picked as VOICE_CALL asked as a call.
        val request = Fixture(mediaStream = AudioManager.STREAM_VOICE_CALL)
            .protocolFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        assertEquals(Triple(AudioAttributes.USAGE_VOICE_COMMUNICATION, AudioAttributes.CONTENT_TYPE_SPEECH,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK), request.summary())
    }

    @Test fun `stream static focus is a permanent media grab`() {
        val request = Fixture(staticFocus = true).protocolFocus(AudioManager.AUDIOFOCUS_GAIN, AudioManager.STREAM_MUSIC)
        assertEquals(Triple(AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_MUSIC, AudioManager.AUDIOFOCUS_GAIN),
            request.summary())
    }

    @Test fun `stream playback focus is transient media whichever channel plays`() {
        for (channel in listOf(Channel.ID_AUD, Channel.ID_AU1, Channel.ID_AU2)) {
            val f = Fixture(separate = true)
            f.buildAll()
            assertEquals("channel=$channel", Triple(AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT), f.playbackFocus(channel).summary())
        }
    }

    // --- car usages ---

    @Test fun `car usages label each channel and ignore the stream choices`() {
        val f = Fixture(separate = true, carUsages = true, mediaStream = AudioManager.STREAM_ALARM)
        f.buildAll()
        assertEquals(mapOf(
            Channel.ID_AUD to (AudioManager.STREAM_MUSIC to AudioRoutingPolicy.carOutput(Channel.ID_AUD)),
            Channel.ID_AU1 to (AudioManager.STREAM_MUSIC to AudioRoutingPolicy.carOutput(Channel.ID_AU1)),
            Channel.ID_AU2 to (AudioManager.STREAM_SYSTEM to AudioRoutingPolicy.carOutput(Channel.ID_AU2))
        ), f.starts)
    }

    @Test fun `car usages with static focus play the shared output as media`() {
        val f = Fixture(carUsages = true, staticFocus = true)
        f.buildAll()
        for (channel in listOf(Channel.ID_AUD, Channel.ID_AU1, Channel.ID_AU2)) {
            assertEquals("channel=$channel", AudioManager.STREAM_MUSIC to AudioRoutingPolicy.carOutput(Channel.ID_AUD),
                f.starts[channel])
        }
    }

    @Test fun `car protocol focus asks with the usage its gain stands for`() {
        assertEquals(Triple(AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_MUSIC, AudioManager.AUDIOFOCUS_GAIN),
            Fixture(carUsages = true).protocolFocus(AudioManager.AUDIOFOCUS_GAIN).summary())
        assertEquals(Triple(AudioAttributes.USAGE_ASSISTANT, AudioAttributes.CONTENT_TYPE_SPEECH,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT),
            Fixture(carUsages = true).protocolFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).summary())
        assertEquals(Triple(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, AudioAttributes.CONTENT_TYPE_SPEECH,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK),
            Fixture(carUsages = true).protocolFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).summary())
    }

    @Test fun `car protocol focus with keep-alive keeps the media usage with transient gain`() {
        assertEquals(Triple(AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_MUSIC,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT),
            Fixture(carUsages = true, keepAlive = true).protocolFocus(AudioManager.AUDIOFOCUS_GAIN).summary())
    }

    @Test fun `car static focus is still a permanent media grab`() {
        val request = Fixture(carUsages = true, staticFocus = true)
            .protocolFocus(AudioManager.AUDIOFOCUS_GAIN, AudioManager.STREAM_MUSIC)
        assertEquals(Triple(AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_MUSIC, AudioManager.AUDIOFOCUS_GAIN),
            request.summary())
    }

    @Test fun `car playback focus ducks for a prompt and stays transient media for music`() {
        val music = Fixture(carUsages = true).apply { buildAll() }.playbackFocus(Channel.ID_AUD)
        assertEquals(Triple(AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_MUSIC,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT), music.summary())
        val prompt = Fixture(carUsages = true).apply { buildAll() }.playbackFocus(Channel.ID_AU1)
        assertEquals(Triple(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, AudioAttributes.CONTENT_TYPE_SPEECH,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK), prompt.summary())
        val chime = Fixture(carUsages = true).apply { buildAll() }.playbackFocus(Channel.ID_AU2)
        assertEquals(Triple(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION, AudioAttributes.CONTENT_TYPE_SONIFICATION,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK), chime.summary())
    }

    @Test fun `streams never hand the decoder a car usage`() {
        val f = Fixture(separate = true)
        for (channel in listOf(Channel.ID_AUD, Channel.ID_AU1, Channel.ID_AU2)) assertNull(f.audio.carUsageFor(channel))
    }
}

/** API 23-25 have only the stream-based focus call; Android Auto has always used it there. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [23])
@ConscryptMode(ConscryptMode.Mode.OFF)
class AapAudioLegacyFocusRoutingTest {

    private fun audio(carUsages: Boolean, separate: Boolean = true): Pair<AapAudio, AudioManager> {
        val session = AudioDecoder.PlaybackSession(AudioDecoder.PlaybackCallbacks())
        val decoder = mock<AudioDecoder>()
        whenever(decoder.openSession(any())).thenReturn(session)
        val audioManager = mock<AudioManager> {
            on { getStreamMaxVolume(any()) } doReturn 15
            on { requestAudioFocus(any(), any(), any()) } doReturn AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        val settings = mock<Settings> {
            on { playbackFocusMode } doReturn PlaybackFocusPolicy.Mode.ALWAYS
            on { audioMatchingMode } doReturn AudioTimeCorrectionMode.OHU
            on { enableAudioSink } doReturn true
            on { separateAudioStreams } doReturn separate
            on { mediaAudioStream } doReturn AudioManager.STREAM_MUSIC
            on { guidanceAudioStream } doReturn AudioManager.STREAM_VOICE_CALL
            on { systemAudioStream } doReturn AudioManager.STREAM_NOTIFICATION
            on { usesCarAudioUsages } doReturn carUsages
        }
        return AapAudio(decoder, audioManager, settings) to audioManager
    }

    @Test fun `stream protocol focus uses the media stream and the phone's gain`() {
        for (gain in listOf(AudioManager.AUDIOFOCUS_GAIN, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)) {
            val (audio, audioManager) = audio(carUsages = false)
            audio.postProtocolFocusChange(audio.streamFor(Channel.ID_CTR), gain, AudioManager.OnAudioFocusChangeListener { })
            shadowOf(Looper.getMainLooper()).idle()
            verify(audioManager).requestAudioFocus(any(), eq(AudioManager.STREAM_MUSIC), eq(gain))
        }
    }

    @Test fun `car protocol focus uses the usage's legacy stream`() {
        val (audio, audioManager) = audio(carUsages = true)
        audio.postProtocolFocusChange(AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
            AudioManager.OnAudioFocusChangeListener { })
        shadowOf(Looper.getMainLooper()).idle()
        verify(audioManager).requestAudioFocus(any(), eq(AudioManager.STREAM_MUSIC),
            eq(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK))
    }
}
