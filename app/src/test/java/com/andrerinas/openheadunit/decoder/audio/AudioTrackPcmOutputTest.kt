package com.andrerinas.openheadunit.decoder.audio

import android.app.Application
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioTrack
import com.andrerinas.openheadunit.aap.protocol.Channel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class AudioTrackPcmOutputTest {
    @Test fun `ordinary pause flush resets positions without reporting a device replacement`() {
        val output = AudioTrackPcmOutput(AudioManager.STREAM_MUSIC, attachHwDsp = false)
        try {
            val epoch = output.outputEpoch
            val position = AudioTrackPcmOutput::class.java.getDeclaredField("position")
                .apply { isAccessible = true }.get(output) as PcmPlaybackPosition
            position.written(480)
            assertEquals(480L, output.writtenFrames)
            output.pause()
            assertEquals(0L, output.writtenFrames)
            assertEquals(epoch, output.outputEpoch)
        } finally {
            output.close()
        }
    }

    // AudioTrack.getAudioAttributes() is API 33. Before it the attributes live in a private field,
    // declared on PlayerBase from API 26.
    private fun attributesOf(output: AudioTrackPcmOutput): AudioAttributes {
        val track = AudioTrackPcmOutput::class.java.getDeclaredField("track").apply { isAccessible = true }
            .get(output) as AudioTrack
        val field = generateSequence<Class<*>>(AudioTrack::class.java) { it.superclass }
            .mapNotNull { type -> type.declaredFields.firstOrNull { it.name == "mAttributes" } }
            .first()
        return field.apply { isAccessible = true }.get(track) as AudioAttributes
    }

    @Test fun `a stream output is built from the legacy stream type as before`() {
        for (stream in listOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_VOICE_CALL, AudioManager.STREAM_NOTIFICATION)) {
            val output = AudioTrackPcmOutput(stream, attachHwDsp = false)
            try {
                val expected = AudioAttributes.Builder().setLegacyStreamType(stream).build()
                val actual = attributesOf(output)
                assertEquals("stream=$stream", expected.usage, actual.usage)
                assertEquals("stream=$stream", expected.contentType, actual.contentType)
                assertEquals("stream=$stream", stream, actual.volumeControlStream)
            } finally {
                output.close()
            }
        }
    }

    @Test fun `a car usage output carries the usage and no legacy stream`() {
        for (channel in listOf(Channel.ID_AUD, Channel.ID_AU1, Channel.ID_AU2)) {
            val car = AudioRoutingPolicy.carOutput(channel)
            val output = AudioTrackPcmOutput(car.legacyStream, attachHwDsp = false, carUsage = car)
            try {
                val actual = attributesOf(output)
                assertEquals("channel=$channel", car.usage, actual.usage)
                assertEquals("channel=$channel", car.contentType, actual.contentType)
            } finally {
                output.close()
            }
        }
    }
}
