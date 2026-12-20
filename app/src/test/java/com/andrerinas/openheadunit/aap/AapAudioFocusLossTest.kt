package com.andrerinas.openheadunit.aap

import android.app.Application
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Looper
import com.andrerinas.openheadunit.aap.protocol.Channel
import com.andrerinas.openheadunit.aap.protocol.proto.Control
import com.andrerinas.openheadunit.decoder.audio.AudioDecoder
import com.andrerinas.openheadunit.decoder.audio.AudioTimeCorrectionMode
import com.andrerinas.openheadunit.decoder.audio.PlaybackFocusPolicy
import com.andrerinas.openheadunit.utils.Settings
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * Verifies how AapAudio reacts when an external audio source (e.g. the car's native FM radio)
 * revokes system audio focus permanently, versus transient interruptions or self-eviction.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
@ConscryptMode(ConscryptMode.Mode.OFF)
class AapAudioFocusLossTest {

    private class Fixture(
        staticFocus: Boolean = false,
        focusMode: PlaybackFocusPolicy.Mode = PlaybackFocusPolicy.Mode.AUTO,
        loopback: Boolean = false
    ) {
        val session = AudioDecoder.PlaybackSession(AudioDecoder.PlaybackCallbacks())
        val decoder = mock<AudioDecoder>()
        val requested = mutableListOf<AudioFocusRequest>()
        val audioManager = mock<AudioManager> {
            on { getStreamMaxVolume(any()) } doReturn 15
            on { requestAudioFocus(any<AudioFocusRequest>()) } doAnswer {
                val req = it.getArgument<AudioFocusRequest>(0)
                requested.add(req)
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }
        }
        val settings = mock<Settings> {
            on { playbackFocusMode } doReturn focusMode
            on { playbackFocusSelfDefeating } doReturn false
            on { audioMatchingMode } doReturn AudioTimeCorrectionMode.OHU
            on { enableAudioSink } doReturn true
            on { staticAudioFocus } doReturn staticFocus
            on { separateAudioStreams } doReturn false
            on { mediaAudioStream } doReturn AudioManager.STREAM_MUSIC
            on { guidanceAudioStream } doReturn AudioManager.STREAM_VOICE_CALL
            on { systemAudioStream } doReturn AudioManager.STREAM_NOTIFICATION
            on { usesCarAudioUsages } doReturn false
        }
        var callbacks: AudioDecoder.PlaybackCallbacks? = null
        var focusLossNotifications = 0
        val audio: AapAudio

        init {
            whenever(decoder.openSession(any())).thenAnswer {
                callbacks = it.getArgument(0)
                session
            }
            whenever(decoder.closeSession(eq(session))).thenAnswer {
                callbacks?.onSessionClosed?.invoke()
                Unit
            }
            audio = AapAudio(
                audioDecoder = decoder,
                audioManager = audioManager,
                settings = settings,
                isLoopbackSession = { loopback },
                onSystemAudioFocusLost = { focusLossNotifications++ }
            )
        }

        fun startPlayback(channel: Int): Any {
            val owner = Any()
            callbacks!!.registered(channel, owner)
            callbacks!!.activity(channel, owner)
            shadowOf(Looper.getMainLooper()).idle()
            return owner
        }

        fun dispatchFocusChange(request: AudioFocusRequest, change: Int) {
            val listener = AudioFocusRequest::class.java
                .getMethod("getOnAudioFocusChangeListener")
                .invoke(request) as AudioManager.OnAudioFocusChangeListener
            listener.onAudioFocusChange(change)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `permanent playback focus loss notifies phone, ignores in-flight packets, and re-acquires on next start`() {
        val f = Fixture()
        val owner = f.startPlayback(Channel.ID_AUD)
        assertEquals(1, f.requested.size)

        // Car FM radio takes permanent focus.
        f.dispatchFocusChange(f.requested.last(), AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(1, f.focusLossNotifications)

        // In-flight packets arriving before the phone pauses must NOT steal focus back from FM radio.
        f.callbacks!!.activity(Channel.ID_AUD, owner)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, f.requested.size)

        // Repeated/duplicate loss callback while already unfocused must not double-notify.
        f.dispatchFocusChange(f.requested.last(), AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(1, f.focusLossNotifications)

        // Returning to AA and starting playback (explicit Media Start) must re-acquire system focus.
        whenever(f.decoder.preparePlayback(Channel.ID_AUD, f.session)).thenReturn(owner)
        f.audio.preparePlayback(Channel.ID_AUD)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, f.requested.size)
    }

    @Test
    fun `transient focus loss and duck do not notify phone`() {
        val f = Fixture()
        f.startPlayback(Channel.ID_AUD)
        assertEquals(1, f.requested.size)

        f.dispatchFocusChange(f.requested.last(), AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        f.dispatchFocusChange(f.requested.last(), AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertEquals(0, f.focusLossNotifications)
    }

    @Test
    fun `permanent playback focus loss does not trip self-defeating focus detector on subsequent stop`() {
        val f = Fixture(focusMode = PlaybackFocusPolicy.Mode.AUTO)

        // Simulate two immediate FM radio takeovers followed by media stops within the 5s window.
        repeat(PlaybackFocusPolicy.SELF_DEFEATING_LIMIT + 1) {
            val owner = f.startPlayback(Channel.ID_AUD)
            f.dispatchFocusChange(f.requested.last(), AudioManager.AUDIOFOCUS_LOSS)
            f.audio.stopAudio(Channel.ID_AUD)
            whenever(f.decoder.preparePlayback(Channel.ID_AUD, f.session)).thenReturn(owner)
            f.audio.preparePlayback(Channel.ID_AUD)
            shadowOf(Looper.getMainLooper()).idle()
        }

        verify(f.settings, never()).playbackFocusSelfDefeating = true
    }

    @Test
    fun `protocol permanent GAIN evicting playback focus does not send unsolicited loss`() {
        val f = Fixture()
        f.startPlayback(Channel.ID_AUD)
        val playbackReq = f.requested.last()

        // Phone requests permanent GAIN on the protocol path, which evicts the playback client.
        f.audio.postProtocolFocusChange(
            AudioManager.STREAM_MUSIC,
            Control.AudioFocusRequestNotification.AudioFocusRequestType.GAIN_VALUE,
            AudioManager.OnAudioFocusChangeListener { }
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, f.requested.size)

        // Android delivers AUDIOFOCUS_LOSS to the evicted playback listener asynchronously.
        f.dispatchFocusChange(playbackReq, AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(0, f.focusLossNotifications)
    }

    @Test
    fun `external permanent loss of protocol focus notifies phone`() {
        val f = Fixture()
        f.audio.postProtocolFocusChange(
            AudioManager.STREAM_MUSIC,
            Control.AudioFocusRequestNotification.AudioFocusRequestType.GAIN_VALUE,
            AudioManager.OnAudioFocusChangeListener { }
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, f.requested.size)

        f.dispatchFocusChange(f.requested.last(), AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(1, f.focusLossNotifications)
    }

    @Test
    fun `static focus mode ignores permanent system focus loss`() {
        val f = Fixture(staticFocus = true)
        f.audio.postProtocolFocusChange(
            AudioManager.STREAM_MUSIC,
            AudioManager.AUDIOFOCUS_GAIN,
            AudioManager.OnAudioFocusChangeListener { }
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, f.requested.size)

        f.dispatchFocusChange(f.requested.last(), AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(0, f.focusLossNotifications)
    }

    @Test
    fun `preparePlayback does not duplicate focus request when protocol focus is already held`() {
        val f = Fixture()
        val owner = f.startPlayback(Channel.ID_AUD)
        f.audio.postProtocolFocusChange(
            AudioManager.STREAM_MUSIC,
            Control.AudioFocusRequestNotification.AudioFocusRequestType.GAIN_VALUE,
            AudioManager.OnAudioFocusChangeListener { }
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, f.requested.size)

        whenever(f.decoder.preparePlayback(Channel.ID_AUD, f.session)).thenReturn(owner)
        f.audio.preparePlayback(Channel.ID_AUD)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, f.requested.size)
    }

    @Test
    fun `simultaneous permanent eviction of protocol and playback focus notifies phone only once`() {
        // Test both callback delivery orders (protocol first, then playback; and vice versa).
        for (protocolFirst in listOf(true, false)) {
            val f = Fixture()
            // Protocol GAIN first, then playback transient GAIN (normal AA playback sequence).
            f.audio.postProtocolFocusChange(
                AudioManager.STREAM_MUSIC,
                Control.AudioFocusRequestNotification.AudioFocusRequestType.GAIN_VALUE,
                AudioManager.OnAudioFocusChangeListener { }
            )
            shadowOf(Looper.getMainLooper()).idle()
            val protocolReq = f.requested.last()

            f.startPlayback(Channel.ID_AUD)
            val playbackReq = f.requested.last()
            assertEquals(2, f.requested.size)

            // External permanent AUDIOFOCUS_GAIN evicts both listeners from Android's focus stack.
            if (protocolFirst) {
                f.dispatchFocusChange(protocolReq, AudioManager.AUDIOFOCUS_LOSS)
                f.dispatchFocusChange(playbackReq, AudioManager.AUDIOFOCUS_LOSS)
            } else {
                f.dispatchFocusChange(playbackReq, AudioManager.AUDIOFOCUS_LOSS)
                f.dispatchFocusChange(protocolReq, AudioManager.AUDIOFOCUS_LOSS)
            }
            assertEquals(1, f.focusLossNotifications)
        }
    }

    @Test
    fun `late permanent focus loss after session close is ignored`() {
        val f = Fixture()
        f.startPlayback(Channel.ID_AUD)
        val playbackReq = f.requested.last()

        f.audio.releaseAllFocus()
        shadowOf(Looper.getMainLooper()).idle()

        f.dispatchFocusChange(playbackReq, AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(0, f.focusLossNotifications)
    }
}

/** API 23-25 uses the stream-based requestAudioFocus API; external loss must behave identically. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [23])
@ConscryptMode(ConscryptMode.Mode.OFF)
class AapAudioLegacyFocusLossTest {

    @Suppress("DEPRECATION")
    @Test
    fun `legacy permanent playback focus loss notifies phone and re-acquires on next start`() {
        val session = AudioDecoder.PlaybackSession(AudioDecoder.PlaybackCallbacks())
        val decoder = mock<AudioDecoder>()
        var callbacks: AudioDecoder.PlaybackCallbacks? = null
        whenever(decoder.openSession(any())).thenAnswer {
            callbacks = it.getArgument(0)
            session
        }
        val listeners = mutableListOf<AudioManager.OnAudioFocusChangeListener>()
        val audioManager = mock<AudioManager> {
            on { getStreamMaxVolume(any()) } doReturn 15
            on { requestAudioFocus(any(), any(), any()) } doAnswer {
                listeners.add(it.getArgument(0))
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }
        }
        val settings = mock<Settings> {
            on { playbackFocusMode } doReturn PlaybackFocusPolicy.Mode.AUTO
            on { playbackFocusSelfDefeating } doReturn false
            on { audioMatchingMode } doReturn AudioTimeCorrectionMode.OHU
            on { enableAudioSink } doReturn true
            on { staticAudioFocus } doReturn false
            on { separateAudioStreams } doReturn false
            on { mediaAudioStream } doReturn AudioManager.STREAM_MUSIC
            on { guidanceAudioStream } doReturn AudioManager.STREAM_VOICE_CALL
            on { systemAudioStream } doReturn AudioManager.STREAM_NOTIFICATION
            on { usesCarAudioUsages } doReturn false
        }
        var notifications = 0
        val audio = AapAudio(
            audioDecoder = decoder,
            audioManager = audioManager,
            settings = settings,
            onSystemAudioFocusLost = { notifications++ }
        )

        val owner = Any()
        callbacks!!.registered(Channel.ID_AUD, owner)
        callbacks!!.activity(Channel.ID_AUD, owner)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, listeners.size)

        listeners.last().onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, notifications)

        whenever(decoder.preparePlayback(Channel.ID_AUD, session)).thenReturn(owner)
        audio.preparePlayback(Channel.ID_AUD)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, listeners.size)
    }
}
