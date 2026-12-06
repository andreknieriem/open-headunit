package com.andrerinas.openheadunit.decoder.audio

import android.media.AudioAttributes
import android.media.AudioManager
import com.andrerinas.openheadunit.aap.protocol.Channel
import com.andrerinas.openheadunit.decoder.audio.AudioRoutingPolicy.CarUsage
import com.andrerinas.openheadunit.decoder.audio.AudioRoutingPolicy.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioRoutingPolicyTest {

    // --- the stored choice ---

    @Test
    fun `stored values keep their meaning and an unset or unknown one is automatic`() {
        assertEquals(0, Mode.AUTO.value)
        assertEquals(1, Mode.STREAMS.value)
        assertEquals(2, Mode.CAR_USAGES.value)
        assertEquals(Mode.AUTO, Mode.fromInt(0))
        assertEquals(Mode.STREAMS, Mode.fromInt(1))
        assertEquals(Mode.CAR_USAGES, Mode.fromInt(2))
        assertEquals(Mode.AUTO, Mode.fromInt(-1))
        assertEquals(Mode.AUTO, Mode.fromInt(3))
    }

    @Test
    fun `the automotive feature is the platform's string`() {
        assertEquals("android.hardware.type.automotive", AudioRoutingPolicy.FEATURE_AUTOMOTIVE)
    }

    // --- which routing applies ---

    @Test
    fun `automatic is car usages on an automotive device and streams on any other`() {
        assertTrue(AudioRoutingPolicy.usesCarUsages(Mode.AUTO, isAutomotive = true, sdkInt = 28))
        assertFalse(AudioRoutingPolicy.usesCarUsages(Mode.AUTO, isAutomotive = false, sdkInt = 28))
        for (sdk in listOf(23, 26, 30, 35)) {
            assertFalse("sdk=$sdk", AudioRoutingPolicy.usesCarUsages(Mode.AUTO, isAutomotive = false, sdkInt = sdk))
        }
    }

    @Test
    fun `android streams is streams even on an automotive device`() {
        assertFalse(AudioRoutingPolicy.usesCarUsages(Mode.STREAMS, isAutomotive = true, sdkInt = 34))
        assertFalse(AudioRoutingPolicy.usesCarUsages(Mode.STREAMS, isAutomotive = false, sdkInt = 34))
    }

    @Test
    fun `car usages applies on a device that is not automotive`() {
        assertTrue(AudioRoutingPolicy.usesCarUsages(Mode.CAR_USAGES, isAutomotive = false, sdkInt = 23))
        assertTrue(AudioRoutingPolicy.usesCarUsages(Mode.CAR_USAGES, isAutomotive = true, sdkInt = 34))
    }

    @Test
    fun `below API 23 every choice is streams`() {
        for (sdk in 16..22) for (mode in Mode.values()) for (automotive in listOf(false, true)) {
            assertFalse("sdk=$sdk mode=$mode automotive=$automotive",
                AudioRoutingPolicy.usesCarUsages(mode, automotive, sdk))
        }
    }

    // --- the existing stream mapping, which must not change ---

    @Test
    fun `stream focus usage and content type are the mapping Android Auto always used`() {
        // stream -> (usage, content type), exactly the `when` AapAudio and CarPlay built inline before.
        val expected = mapOf(
            AudioManager.STREAM_MUSIC to (AudioAttributes.USAGE_MEDIA to AudioAttributes.CONTENT_TYPE_MUSIC),
            AudioManager.STREAM_VOICE_CALL to (AudioAttributes.USAGE_VOICE_COMMUNICATION to AudioAttributes.CONTENT_TYPE_SPEECH),
            AudioManager.STREAM_NOTIFICATION to (AudioAttributes.USAGE_NOTIFICATION to AudioAttributes.CONTENT_TYPE_SPEECH),
            // Every other stream, vendor ids included, asked as media.
            AudioManager.STREAM_SYSTEM to (AudioAttributes.USAGE_MEDIA to AudioAttributes.CONTENT_TYPE_MUSIC),
            AudioManager.STREAM_RING to (AudioAttributes.USAGE_MEDIA to AudioAttributes.CONTENT_TYPE_MUSIC),
            AudioManager.STREAM_ALARM to (AudioAttributes.USAGE_MEDIA to AudioAttributes.CONTENT_TYPE_MUSIC),
            10 to (AudioAttributes.USAGE_MEDIA to AudioAttributes.CONTENT_TYPE_MUSIC)
        )
        for ((stream, attributes) in expected) {
            val usage = AudioRoutingPolicy.streamUsage(stream)
            assertEquals("stream=$stream", attributes, usage to AudioRoutingPolicy.streamContentType(usage))
        }
    }

    @Test
    fun `stream focus mapping pinned to raw values`() {
        // The same table as plain numbers, so a changed constant could not move it unnoticed.
        assertEquals(1, AudioRoutingPolicy.streamUsage(3))   // MUSIC -> USAGE_MEDIA
        assertEquals(2, AudioRoutingPolicy.streamUsage(0))   // VOICE_CALL -> USAGE_VOICE_COMMUNICATION
        assertEquals(5, AudioRoutingPolicy.streamUsage(5))   // NOTIFICATION -> USAGE_NOTIFICATION
        assertEquals(2, AudioRoutingPolicy.streamContentType(1))  // MEDIA -> CONTENT_TYPE_MUSIC
        assertEquals(1, AudioRoutingPolicy.streamContentType(2))  // anything else -> CONTENT_TYPE_SPEECH
        assertEquals(1, AudioRoutingPolicy.streamContentType(5))
    }

    // --- car usages ---

    @Test
    fun `each channel plays as the usage a car-native app would use`() {
        assertEquals(CarUsage(AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_MUSIC, AudioManager.STREAM_MUSIC),
            AudioRoutingPolicy.carOutput(Channel.ID_AUD))
        assertEquals(CarUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, AudioAttributes.CONTENT_TYPE_SPEECH, AudioManager.STREAM_MUSIC),
            AudioRoutingPolicy.carOutput(Channel.ID_AU1))
        assertEquals(CarUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION, AudioAttributes.CONTENT_TYPE_SONIFICATION, AudioManager.STREAM_SYSTEM),
            AudioRoutingPolicy.carOutput(Channel.ID_AU2))
    }

    @Test
    fun `no channel is a call in car usages`() {
        for (channel in listOf(Channel.ID_AUD, Channel.ID_AU1, Channel.ID_AU2)) {
            val usage = AudioRoutingPolicy.carOutput(channel).usage
            assertTrue("channel=$channel", usage != AudioAttributes.USAGE_VOICE_COMMUNICATION)
            assertTrue("channel=$channel", usage != AudioAttributes.USAGE_NOTIFICATION)
        }
    }

    @Test
    fun `only media is media`() {
        assertTrue(AudioRoutingPolicy.carOutput(Channel.ID_AUD).isMedia)
        assertFalse(AudioRoutingPolicy.carOutput(Channel.ID_AU1).isMedia)
        assertFalse(AudioRoutingPolicy.carOutput(Channel.ID_AU2).isMedia)
    }

    @Test
    fun `playback focus ducks for prompts and chimes and stays transient for media`() {
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT, AudioRoutingPolicy.carPlaybackFocusGain(Channel.ID_AUD))
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, AudioRoutingPolicy.carPlaybackFocusGain(Channel.ID_AU1))
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, AudioRoutingPolicy.carPlaybackFocusGain(Channel.ID_AU2))
    }

    @Test
    fun `playback focus speaks for media whenever media plays`() {
        assertEquals(Channel.ID_AUD, AudioRoutingPolicy.carPlaybackFocusChannel(emptySet()))
        assertEquals(Channel.ID_AUD, AudioRoutingPolicy.carPlaybackFocusChannel(setOf(Channel.ID_AU1, Channel.ID_AUD)))
        assertEquals(Channel.ID_AU1, AudioRoutingPolicy.carPlaybackFocusChannel(setOf(Channel.ID_AU2, Channel.ID_AU1)))
        assertEquals(Channel.ID_AU2, AudioRoutingPolicy.carPlaybackFocusChannel(setOf(Channel.ID_AU2)))
    }

    @Test
    fun `protocol focus takes its usage from the gain the phone asked for`() {
        assertEquals(AudioRoutingPolicy.carOutput(Channel.ID_AUD), AudioRoutingPolicy.carProtocolFocus(AudioManager.AUDIOFOCUS_GAIN))
        assertEquals(AudioRoutingPolicy.carOutput(Channel.ID_AU1),
            AudioRoutingPolicy.carProtocolFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK))
        assertEquals(CarUsage(AudioAttributes.USAGE_ASSISTANT, AudioAttributes.CONTENT_TYPE_SPEECH, AudioManager.STREAM_MUSIC),
            AudioRoutingPolicy.carProtocolFocus(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT))
        assertEquals(AudioRoutingPolicy.carOutput(Channel.ID_AUD), AudioRoutingPolicy.carProtocolFocus(99))
    }

    // --- outputs and volume ---

    @Test
    fun `AAudio choice is unchanged for streams and media only with car usages`() {
        // Streams: exactly the old rule.
        assertTrue(AudioOutputPolicy.useAAudio(28, AudioManager.STREAM_MUSIC, attachHwDsp = false, enabled = true))
        assertFalse(AudioOutputPolicy.useAAudio(28, AudioManager.STREAM_VOICE_CALL, attachHwDsp = false, enabled = true))
        assertFalse(AudioOutputPolicy.useAAudio(27, AudioManager.STREAM_MUSIC, attachHwDsp = false, enabled = true))
        assertFalse(AudioOutputPolicy.useAAudio(28, AudioManager.STREAM_MUSIC, attachHwDsp = true, enabled = true))
        assertFalse(AudioOutputPolicy.useAAudio(28, AudioManager.STREAM_MUSIC, attachHwDsp = false, enabled = false))
        // Car usages: guidance shares STREAM_MUSIC as its legacy stream but must not play as media.
        assertTrue(AudioOutputPolicy.useAAudio(28, AudioManager.STREAM_MUSIC, false, true,
            AudioRoutingPolicy.carOutput(Channel.ID_AUD)))
        assertFalse(AudioOutputPolicy.useAAudio(28, AudioManager.STREAM_MUSIC, false, true,
            AudioRoutingPolicy.carOutput(Channel.ID_AU1)))
        assertFalse(AudioOutputPolicy.useAAudio(28, AudioManager.STREAM_SYSTEM, false, true,
            AudioRoutingPolicy.carOutput(Channel.ID_AU2)))
    }

    @Test
    fun `local volume steps follow the stream media plays on`() {
        assertEquals(10, AudioRoutingPolicy.mediaVolumeStream(carUsages = false, mediaAudioStream = 10))
        assertEquals(AudioManager.STREAM_MUSIC,
            AudioRoutingPolicy.mediaVolumeStream(carUsages = false, mediaAudioStream = AudioManager.STREAM_MUSIC))
        assertEquals(AudioManager.STREAM_MUSIC, AudioRoutingPolicy.mediaVolumeStream(carUsages = true, mediaAudioStream = 10))
    }
}
