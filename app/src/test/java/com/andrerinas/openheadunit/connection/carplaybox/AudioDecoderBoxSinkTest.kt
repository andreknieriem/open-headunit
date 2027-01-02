package com.andrerinas.openheadunit.connection.carplaybox

import android.app.Application
import android.media.AudioManager
import com.andrerinas.openheadunit.aap.protocol.AudioConfigs
import com.andrerinas.openheadunit.aap.protocol.Channel
import com.andrerinas.openheadunit.decoder.audio.AudioDecoder
import com.andrerinas.openheadunit.decoder.audio.AudioRoutingPolicy
import com.andrerinas.openheadunit.utils.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class AudioDecoderBoxSinkTest {

    private class FakeFocus : BoxAudioFocus {
        val requests = mutableListOf<Pair<Int, Int>>()
        val usages = mutableListOf<AudioRoutingPolicy.CarUsage?>()
        var abandons = 0
        override fun request(stream: Int, focusGain: Int, carUsage: AudioRoutingPolicy.CarUsage?) {
            requests += stream to focusGain
            usages += carUsage
        }
        override fun abandon() {
            abandons++
        }
    }

    @Test
    fun focusGainMatchesChannelRole() {
        assertEquals(AudioManager.AUDIOFOCUS_GAIN, AudioDecoderBoxSink.focusGainFor(Channel.ID_AUD))
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, AudioDecoderBoxSink.focusGainFor(Channel.ID_AU1))
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, AudioDecoderBoxSink.focusGainFor(Channel.ID_AU2))
    }

    @Test
    fun configureRequestsFocusAndCloseAbandonsItWhenAudioSinkEnabled() {
        val context = RuntimeEnvironment.getApplication()
        val settings = Settings(context).apply { enableAudioSink = true }
        val decoder = mock(AudioDecoder::class.java)
        val session = AudioDecoder().captureSession()
        `when`(decoder.openSession(org.mockito.ArgumentMatchers.any() ?: AudioDecoder.PlaybackCallbacks())).thenReturn(session)
        val focus = FakeFocus()
        val sink = AudioDecoderBoxSink(decoder, settings, focus)

        sink.open()
        sink.configure(Channel.ID_AUD, CarPlayBoxAudioFormat.Format(48_000, 2))
        sink.configure(Channel.ID_AU1, CarPlayBoxAudioFormat.Format(16_000, 1))
        sink.close()

        assertEquals(
            listOf(
                AudioConfigs.stream(Channel.ID_AUD, settings) to AudioManager.AUDIOFOCUS_GAIN,
                AudioConfigs.stream(Channel.ID_AU1, settings) to AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
            ),
            focus.requests,
        )
        // Android streams, the default off an automotive device: no usage replaces the streams.
        assertEquals(listOf(null, null), focus.usages)
        assertEquals(1, focus.abandons)
    }

    @Test
    fun carAudioUsagesRequestFocusWithEachChannelsUsage() {
        val context = RuntimeEnvironment.getApplication()
        val settings = Settings(context).apply {
            enableAudioSink = true
            separateAudioStreams = true
            audioRouting = AudioRoutingPolicy.Mode.CAR_USAGES
        }
        val decoder = mock(AudioDecoder::class.java)
        val session = AudioDecoder().captureSession()
        `when`(decoder.openSession(org.mockito.ArgumentMatchers.any() ?: AudioDecoder.PlaybackCallbacks())).thenReturn(session)
        val focus = FakeFocus()
        val sink = AudioDecoderBoxSink(decoder, settings, focus)

        sink.open()
        sink.configure(Channel.ID_AUD, CarPlayBoxAudioFormat.Format(48_000, 2))
        sink.configure(Channel.ID_AU1, CarPlayBoxAudioFormat.Format(16_000, 1))
        sink.close()

        assertEquals(
            listOf(
                AudioManager.STREAM_MUSIC to AudioManager.AUDIOFOCUS_GAIN,
                AudioManager.STREAM_MUSIC to AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
            ),
            focus.requests,
        )
        assertEquals(
            listOf(AudioRoutingPolicy.carOutput(Channel.ID_AUD), AudioRoutingPolicy.carOutput(Channel.ID_AU1)),
            focus.usages,
        )
    }

    @Test
    fun disabledAudioSinkNeverRequestsFocusOrOpensSession() {
        val context = RuntimeEnvironment.getApplication()
        val settings = Settings(context).apply { enableAudioSink = false }
        val decoder = mock(AudioDecoder::class.java)
        val focus = FakeFocus()
        val sink = AudioDecoderBoxSink(decoder, settings, focus)

        sink.open()
        sink.configure(Channel.ID_AUD, CarPlayBoxAudioFormat.Format(48_000, 2))
        sink.write(Channel.ID_AUD, ByteArray(16), 0, 16)
        sink.close()

        assertTrue(focus.requests.isEmpty())
        assertEquals(1, focus.abandons)
        verify(decoder, never()).openSession(org.mockito.ArgumentMatchers.any() ?: AudioDecoder.PlaybackCallbacks())
    }

    @Test
    fun `media focus is asked transient with keep-alive only`() {
        for (keepAlive in listOf(false, true)) {
            val context = RuntimeEnvironment.getApplication()
            val manager = context.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager
            AndroidBoxAudioFocus(context, keepAlive = { keepAlive })
                .request(AudioManager.STREAM_MUSIC, AudioDecoderBoxSink.focusGainFor(Channel.ID_AUD))
            assertEquals("keepAlive=$keepAlive",
                if (keepAlive) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT else AudioManager.AUDIOFOCUS_GAIN,
                org.robolectric.Shadows.shadowOf(manager).lastAudioFocusRequest.audioFocusRequest.focusGain)
        }
    }
}
