package com.andrerinas.openheadunit.aap

import android.app.Application
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Looper
import com.andrerinas.openheadunit.aap.protocol.Channel
import com.andrerinas.openheadunit.aap.protocol.proto.Control
import com.andrerinas.openheadunit.aap.protocol.proto.Media
import com.andrerinas.openheadunit.decoder.audio.AudioDecoder
import com.andrerinas.openheadunit.decoder.audio.AudioTimeCorrectionMode
import com.andrerinas.openheadunit.decoder.audio.PlaybackFocusPolicy
import com.andrerinas.openheadunit.utils.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.time.Duration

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
        loopback: Boolean = false,
        keepAlive: Boolean = false,
        duckForPrompts: () -> Boolean = { false },
        keepAliveState: () -> Boolean = { keepAlive }
    ) {
        val session = AudioDecoder.PlaybackSession(AudioDecoder.PlaybackCallbacks())
        val decoder = mock<AudioDecoder>()
        val requested = mutableListOf<AudioFocusRequest>()
        var focusRequestResult = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        val audioManager = mock<AudioManager> {
            on { getStreamMaxVolume(any()) } doReturn 15
            on { requestAudioFocus(any<AudioFocusRequest>()) } doAnswer {
                val req = it.getArgument<AudioFocusRequest>(0)
                requested.add(req)
                focusRequestResult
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
                onSystemAudioFocusLost = { focusLossNotifications++ },
                keepAlive = keepAliveState,
                duckForPrompts = duckForPrompts
            )
        }

        fun protocolGain() {
            audio.postProtocolFocusChange(
                AudioManager.STREAM_MUSIC,
                Control.AudioFocusRequestNotification.AudioFocusRequestType.GAIN_VALUE,
                AudioManager.OnAudioFocusChangeListener { }
            )
            shadowOf(Looper.getMainLooper()).idle()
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
    fun `with static focus on, only keep-alive tells the phone about a permanent loss`() {
        for (keepAlive in listOf(false, true)) {
            val f = Fixture(staticFocus = true, keepAlive = keepAlive)
            f.protocolGain()
            f.dispatchFocusChange(f.requested.last(), AudioManager.AUDIOFOCUS_LOSS)

            val name = "keepAlive=$keepAlive"
            assertEquals(name, !keepAlive, f.audio.sessionConfig.staticFocus)
            assertEquals(name, if (keepAlive) 1 else 0, f.focusLossNotifications)
        }
    }

    @Test
    fun `a static focus setting that is not used does not ask for a session restart`() {
        val kept = Fixture(staticFocus = true, keepAlive = true)
        val other = Fixture(staticFocus = true)
        assertEquals(false, kept.audio.needsSessionRestart())
        // Turned off mid-session: nothing changes with keep-alive, any other unit must reconnect.
        for (f in listOf(kept, other)) whenever(f.settings.staticAudioFocus).thenReturn(false)
        assertEquals(false, kept.audio.needsSessionRestart())
        assertEquals(true, other.audio.needsSessionRestart())
    }

    @Test
    fun `a permanent protocol request reaches the system as transient with keep-alive only`() {
        for (keepAlive in listOf(false, true)) {
            val f = Fixture(keepAlive = keepAlive)
            f.startPlayback(Channel.ID_AUD)
            f.protocolGain()
            assertEquals("keepAlive=$keepAlive", if (keepAlive) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                else AudioManager.AUDIOFOCUS_GAIN, f.requested.last().focusGain)

            // A transient grab evicts nothing, so the playback focus is still ours to release.
            f.audio.releaseAllFocus()
            shadowOf(Looper.getMainLooper()).idle()
            verify(f.audioManager, times(if (keepAlive) 2 else 1)).abandonAudioFocusRequest(any())
        }
    }

    @Test
    fun `our own transient protocol grab does not suspend playback`() {
        val f = Fixture(keepAlive = true)
        f.startPlayback(Channel.ID_AUD)
        val playback = f.requested.last()
        f.protocolGain()
        // Android tells the buried playback client about our own grab.
        f.dispatchFocusChange(playback, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(true, f.callbacks!!.canRenderChannel!!(Channel.ID_AUD))
    }

    @Test
    fun `a granted permanent request ends a transient suspension with and without keep-alive`() {
        for (keepAlive in listOf(false, true)) {
            val f = Fixture(keepAlive = keepAlive)
            f.startPlayback(Channel.ID_AUD)
            f.dispatchFocusChange(f.requested.last(), AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            assertEquals(false, f.callbacks!!.canRenderChannel!!(Channel.ID_AUD))
            f.protocolGain()
            assertEquals("keepAlive=$keepAlive", true, f.callbacks!!.canRenderChannel!!(Channel.ID_AUD))
        }
    }

    @Test
    fun `media key reclaim reaches the decoder without keep-alive only`() {
        for (keepAlive in listOf(false, true)) {
            val f = Fixture(keepAlive = keepAlive)
            whenever(f.decoder.liveOutputCount(f.session)).thenReturn(1)
            whenever(f.decoder.requestMediaKeyReclaim(f.session)).thenReturn(1)
            assertEquals("keepAlive=$keepAlive", if (keepAlive) 0 else 1, f.audio.requestMediaKeyReclaim())
            verify(f.decoder, times(if (keepAlive) 0 else 1)).requestMediaKeyReclaim(f.session)
        }
    }

    @Test
    fun `the transport hands AapAudio the keep-alive and duck state`() {
        // Defaulted for the many test callers, so a dropped argument would compile.
        val source = java.io.File("src/main/java/com/andrerinas/openheadunit/aap/AapTransport.kt").readText()
        val box = java.io.File("src/main/java/com/andrerinas/openheadunit/connection/carplaybox/CarPlayBoxSinks.kt").readText()
        assertEquals(true, box.contains("keepAlive: () -> Boolean = { HcnKeepAlive.isActive(context.applicationContext) }"))
        assertEquals(true, source.contains("keepAlive = { HcnKeepAlive.isActive(context) }"))
        assertEquals(true, source.contains("duckForPrompts = { HcnKeepAlive.duckForPrompts(context) }"))
    }

    @Test
    fun `changing the duck setting mid-session asks for a session restart`() {
        var duck = false
        val f = Fixture(duckForPrompts = { duck })
        assertEquals(false, f.audio.needsSessionRestart())
        duck = true
        assertEquals(true, f.audio.needsSessionRestart())
    }

    @Test
    fun `changing the device owner mid-session asks for a session restart`() {
        for (before in listOf(false, true)) {
            var keepAlive = before
            val f = Fixture(keepAliveState = { keepAlive })
            assertEquals(false, f.audio.needsSessionRestart())
            keepAlive = !before
            assertEquals("before=$before", true, f.audio.needsSessionRestart())
        }
    }

    @Test
    fun `media does not upgrade a quiet request during a transient interruption`() {
        val f = Fixture(duckForPrompts = { true })
        f.startPlayback(Channel.ID_AU1)
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, f.requested.single().focusGain)
        f.dispatchFocusChange(f.requested.single(), AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        f.startPlayback(Channel.ID_AU2)
        assertEquals(1, f.requested.size)
    }

    @Test
    fun `a self-loss mark does not outlive the playback focus it was set for`() {
        val f = Fixture(keepAlive = true)
        whenever(f.decoder.mayDrain(any(), any())).thenReturn(true)
        val owner = f.startPlayback(Channel.ID_AUD)
        val playback = f.requested.last()
        f.protocolGain()
        f.dispatchFocusChange(playback, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        // The client is already buried: this second grab brings no callback to take the mark.
        f.protocolGain()
        whenever(f.decoder.isQuiescent(eq(Channel.ID_AUD), eq(owner), any())).thenReturn(true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))
        verify(f.audioManager).abandonAudioFocusRequest(eq(playback))

        f.startPlayback(Channel.ID_AUD)
        f.dispatchFocusChange(f.requested.last(), AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(f.callbacks!!.canRenderChannel!!(Channel.ID_AUD))
    }

    @Test
    fun `music resumed after a release asked again for a lone prompt is upgraded again`() {
        val f = Fixture(duckForPrompts = { true })
        whenever(f.decoder.mayDrain(any(), any())).thenReturn(true)
        f.startPlayback(Channel.ID_AU1)
        val music = f.startPlayback(Channel.ID_AUD)
        whenever(f.decoder.isQuiescent(eq(Channel.ID_AUD), eq(music), any())).thenReturn(true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))
        f.audio.postProtocolFocusChange(
            AudioManager.STREAM_MUSIC,
            Control.AudioFocusRequestNotification.AudioFocusRequestType.RELEASE_VALUE,
            AudioManager.OnAudioFocusChangeListener { }
        )
        shadowOf(Looper.getMainLooper()).idle()
        whenever(f.decoder.isQuiescent(eq(Channel.ID_AUD), eq(music), any())).thenReturn(false)
        f.callbacks!!.activity(Channel.ID_AUD, music)
        shadowOf(Looper.getMainLooper()).idle()

        val quiet = AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        val pause = AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        assertEquals(listOf(quiet, pause, quiet, pause), f.requested.map { it.focusGain })
    }

    @Test
    fun `a refused upgrade is not asked again for the next media block`() {
        val f = Fixture(duckForPrompts = { true })
        f.startPlayback(Channel.ID_AU1)
        f.focusRequestResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED
        val music = f.startPlayback(Channel.ID_AUD)
        f.callbacks!!.activity(Channel.ID_AUD, music)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, f.requested.size)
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

    @Test
    fun `transient call loss suspends rendering, discards stale PCM, holds focus across hangup resume, and releases if idle`() {
        val f = Fixture()
        val owner = f.startPlayback(Channel.ID_AUD)
        val playbackReq = f.requested.last()
        whenever(f.decoder.isQuiescent(eq(Channel.ID_AUD), eq(owner), any())).thenReturn(true)
        whenever(f.decoder.mayDrain(eq(Channel.ID_AUD), eq(owner))).thenReturn(true)
        assertEquals(1, f.requested.size)

        // Incoming HFP call delivers AUDIOFOCUS_LOSS_TRANSIENT (-2).
        f.dispatchFocusChange(playbackReq, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(0, f.focusLossNotifications)
        assertFalse(f.callbacks!!.canRender())
        verify(f.decoder, times(1)).discardBufferedPcm(f.session, Channel.ID_AUD)

        // Phone pauses media during the call and sends Media Sink Stop (SELF_DEFEATING_LIMIT times
        // within the 5 s window so the guard assertion is falsifiable).
        // Focus must NOT be abandoned mid-call, and the stops must NOT count as self-defeating.
        repeat(PlaybackFocusPolicy.SELF_DEFEATING_LIMIT) {
            f.audio.stopAudio(Channel.ID_AUD)
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))
        verify(f.audioManager, never()).abandonAudioFocusRequest(any())
        verify(f.settings, never()).playbackFocusSelfDefeating = true

        // Straggling audio activity during the call must NOT re-request focus mid-call.
        f.callbacks!!.activity(Channel.ID_AUD, owner)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, f.requested.size)

        // Call hangs up: Android delivers AUDIOFOCUS_GAIN (+1).
        f.dispatchFocusChange(playbackReq, AudioManager.AUDIOFOCUS_GAIN)
        verify(f.decoder, times(2)).discardBufferedPcm(f.session, Channel.ID_AUD)
        assertTrue(f.callbacks!!.canRender())

        // 2.5 seconds after hangup (inside the 4s grace window), focus is STILL held so FM radio never bleeds.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_500))
        verify(f.audioManager, never()).abandonAudioFocusRequest(any())

        // If nothing resumes after the 4s grace window expires, focus is cleanly released.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_500))
        verify(f.audioManager, times(1)).abandonAudioFocusRequest(eq(playbackReq))
    }

    @Test
    fun `transient call followed by media start within grace window keeps focus seamlessly`() {
        val f = Fixture()
        val owner = f.startPlayback(Channel.ID_AUD)
        val playbackReq = f.requested.last()
        whenever(f.decoder.isQuiescent(eq(Channel.ID_AUD), eq(owner), any())).thenReturn(true)
        whenever(f.decoder.mayDrain(eq(Channel.ID_AUD), eq(owner))).thenReturn(true)

        f.dispatchFocusChange(playbackReq, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        f.audio.stopAudio(Channel.ID_AUD)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))

        // Call ends -> AUDIOFOCUS_GAIN.
        f.dispatchFocusChange(playbackReq, AudioManager.AUDIOFOCUS_GAIN)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_500))
        verify(f.audioManager, never()).abandonAudioFocusRequest(any())

        // Media resumes via Media Start Request AUDIO within the grace window.
        whenever(f.decoder.preparePlayback(Channel.ID_AUD, f.session)).thenReturn(owner)
        whenever(f.decoder.isQuiescent(eq(Channel.ID_AUD), eq(owner), any())).thenReturn(false)
        whenever(f.decoder.mayDrain(eq(Channel.ID_AUD), eq(owner))).thenReturn(false)
        f.audio.preparePlayback(Channel.ID_AUD)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))

        // Still only the original focus request — never abandoned, never re-requested.
        assertEquals(1, f.requested.size)
        verify(f.audioManager, never()).abandonAudioFocusRequest(any())
        assertTrue(f.callbacks!!.canRender())
    }

    @Test
    fun `only media packets are dropped during transient suspension and only media ends the grace hold`() {
        val f = Fixture()
        val mediaOwner = f.startPlayback(Channel.ID_AUD)
        val guidanceOwner = Any()
        f.callbacks!!.registered(Channel.ID_AU1, guidanceOwner)
        val playbackReq = f.requested.last()
        whenever(f.decoder.isQuiescent(eq(Channel.ID_AUD), eq(mediaOwner), any())).thenReturn(true)
        whenever(f.decoder.mayDrain(eq(Channel.ID_AUD), eq(mediaOwner))).thenReturn(true)
        whenever(f.decoder.isQuiescent(eq(Channel.ID_AU1), eq(guidanceOwner), any())).thenReturn(true)
        whenever(f.decoder.mayDrain(eq(Channel.ID_AU1), eq(guidanceOwner))).thenReturn(true)

        val mediaPacket = AapMessage(
            channel = Channel.ID_AUD,
            flags = 0,
            type = Media.MsgType.MEDIA_MESSAGE_DATA_VALUE,
            dataOffset = 2,
            size = 26,
            data = ByteArray(26)
        )
        val guidancePacket = AapMessage(
            channel = Channel.ID_AU1,
            flags = 0,
            type = Media.MsgType.MEDIA_MESSAGE_DATA_VALUE,
            dataOffset = 2,
            size = 26,
            data = ByteArray(26)
        )

        f.dispatchFocusChange(playbackReq, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(f.callbacks!!.canRenderChannel!!(Channel.ID_AUD))
        assertTrue(f.callbacks!!.canRenderChannel!!(Channel.ID_AU1))
        assertTrue(f.audio.process(mediaPacket))
        assertTrue(f.audio.process(guidancePacket))
        verify(f.decoder, never()).decode(eq(Channel.ID_AUD), any(), any(), any(), any(), any())
        verify(f.decoder, times(1)).decode(eq(Channel.ID_AU1), any(), eq(10), eq(16), eq(f.session), any())

        // After AUDIOFOCUS_GAIN, a short guidance prompt must NOT clear the 4 s media grace hold.
        f.dispatchFocusChange(playbackReq, AudioManager.AUDIOFOCUS_GAIN)
        f.callbacks!!.activity(Channel.ID_AU1, guidanceOwner)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2_500))
        verify(f.audioManager, never()).abandonAudioFocusRequest(any())

        // Media decoding works again after regain.
        assertTrue(f.audio.process(mediaPacket))
        verify(f.decoder, times(1)).decode(eq(Channel.ID_AUD), any(), eq(10), eq(16), eq(f.session), any())
    }

    @Test
    fun `explicit media start recovers from transient suspension when granted and stays suspended when denied`() {
        val f = Fixture()
        val owner = f.startPlayback(Channel.ID_AUD)
        val playbackReq = f.requested.last()
        whenever(f.decoder.preparePlayback(Channel.ID_AUD, f.session)).thenReturn(owner)

        f.dispatchFocusChange(playbackReq, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(f.callbacks!!.canRender())

        // While a real call still holds focus, Android denies the probe: stay suspended and keep
        // our parked focus slot so later AUDIOFOCUS_GAIN or a subsequent Start can still recover.
        f.focusRequestResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED
        f.audio.preparePlayback(Channel.ID_AUD)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, f.requested.size)
        assertFalse(f.callbacks!!.canRender())

        // Once Android grants focus again (e.g. unit that never sent AUDIOFOCUS_GAIN), explicit
        // Media Start ends the suspension and resumes rendering.
        f.focusRequestResult = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        f.audio.preparePlayback(Channel.ID_AUD)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(3, f.requested.size)
        assertTrue(f.callbacks!!.canRender())
        verify(f.decoder, times(2)).discardBufferedPcm(f.session, Channel.ID_AUD)
    }

    @Test
    fun `continuous media stream re-probes focus after retry timeout when AUDIOFOCUS_GAIN never arrives`() {
        val f = Fixture()
        f.startPlayback(Channel.ID_AUD)
        val playbackReq = f.requested.last()
        val mediaPacket = AapMessage(
            channel = Channel.ID_AUD,
            flags = 0,
            type = Media.MsgType.MEDIA_MESSAGE_DATA_VALUE,
            dataOffset = 2,
            size = 26,
            data = ByteArray(26)
        )

        f.dispatchFocusChange(playbackReq, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertTrue(f.audio.process(mediaPacket))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, f.requested.size)
        assertFalse(f.callbacks!!.canRender())

        // Advance past the retry timeout with no AUDIOFOCUS_GAIN and no Media Stop/Start.
        shadowOf(Looper.getMainLooper()).idleFor(
            Duration.ofMillis(PlaybackFocusPolicy.TRANSIENT_SUSPEND_RETRY_MS)
        )
        assertTrue(f.audio.process(mediaPacket))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, f.requested.size)
        assertTrue(f.callbacks!!.canRender())

        assertTrue(f.audio.process(mediaPacket))
        verify(f.decoder, times(1)).decode(eq(Channel.ID_AUD), any(), eq(10), eq(16), eq(f.session), any())
    }

    @Test
    fun `protocol RELEASE during transient suspension skips playback focus re-request and allows later GAIN`() {
        val f = Fixture()
        f.startPlayback(Channel.ID_AUD)
        val playbackReq = f.requested.last()

        f.dispatchFocusChange(playbackReq, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(f.callbacks!!.canRender())

        // Even if Android would refuse a new focus request mid-call, protocol RELEASE must not
        // issue one while suspended, so the parked playback client still recovers on AUDIOFOCUS_GAIN.
        f.focusRequestResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED
        f.audio.postProtocolFocusChange(
            AudioManager.STREAM_MUSIC,
            Control.AudioFocusRequestNotification.AudioFocusRequestType.RELEASE_VALUE,
            AudioManager.OnAudioFocusChangeListener { }
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, f.requested.size)
        assertFalse(f.callbacks!!.canRender())

        f.dispatchFocusChange(playbackReq, AudioManager.AUDIOFOCUS_GAIN)
        assertTrue(f.callbacks!!.canRender())
    }

    @Test
    fun `protocol GAIN_TRANSIENT self-caused transient loss does not suspend playback`() {
        val f = Fixture()
        f.startPlayback(Channel.ID_AUD)
        val playbackReq = f.requested.last()

        // Phone asks for protocol GAIN_TRANSIENT, which uses the second protocol focus client.
        f.audio.postProtocolFocusChange(
            AudioManager.STREAM_MUSIC,
            Control.AudioFocusRequestNotification.AudioFocusRequestType.GAIN_TRANSIENT_VALUE,
            AudioManager.OnAudioFocusChangeListener { }
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, f.requested.size)

        // Android delivers AUDIOFOCUS_LOSS_TRANSIENT to our own playback listener -> must be ignored.
        f.dispatchFocusChange(playbackReq, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertTrue(f.callbacks!!.canRender())
        verify(f.decoder, never()).discardBufferedPcm(any(), anyOrNull())

        // After protocol RELEASE, a real external AUDIOFOCUS_LOSS_TRANSIENT still suspends playback.
        f.audio.postProtocolFocusChange(
            AudioManager.STREAM_MUSIC,
            Control.AudioFocusRequestNotification.AudioFocusRequestType.RELEASE_VALUE,
            AudioManager.OnAudioFocusChangeListener { }
        )
        shadowOf(Looper.getMainLooper()).idle()
        f.dispatchFocusChange(playbackReq, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(f.callbacks!!.canRender())
        verify(f.decoder, times(1)).discardBufferedPcm(f.session, Channel.ID_AUD)
    }
}

/** API 23-25 uses the stream-based requestAudioFocus API; external loss must behave identically. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [23])
@ConscryptMode(ConscryptMode.Mode.OFF)
class AapAudioLegacyFocusLossTest {

    @Suppress("DEPRECATION")
    @Test
    fun `legacy permanent protocol request reaches the system as transient with keep-alive only`() {
        for (keepAlive in listOf(false, true)) {
            val gains = mutableListOf<Int>()
            val audioManager = mock<AudioManager> {
                on { getStreamMaxVolume(any()) } doReturn 15
                on { requestAudioFocus(any(), any(), any()) } doAnswer {
                    gains.add(it.getArgument(2))
                    AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                }
            }
            val decoder = mock<AudioDecoder> {
                on { openSession(any()) } doReturn AudioDecoder.PlaybackSession(AudioDecoder.PlaybackCallbacks())
            }
            val settings = mock<Settings> {
                on { playbackFocusMode } doReturn PlaybackFocusPolicy.Mode.AUTO
                on { audioMatchingMode } doReturn AudioTimeCorrectionMode.OHU
                on { enableAudioSink } doReturn true
            }
            AapAudio(decoder, audioManager, settings, keepAlive = { keepAlive }).postProtocolFocusChange(
                AudioManager.STREAM_MUSIC,
                Control.AudioFocusRequestNotification.AudioFocusRequestType.GAIN_VALUE,
                AudioManager.OnAudioFocusChangeListener { }
            )
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("keepAlive=$keepAlive", listOf(if (keepAlive) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                else AudioManager.AUDIOFOCUS_GAIN), gains)
        }
    }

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
