package com.andrerinas.openheadunit.connection.carplaybox

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import com.andrerinas.openheadunit.aap.protocol.AudioConfigs
import com.andrerinas.openheadunit.aap.protocol.Channel
import com.andrerinas.openheadunit.decoder.audio.AudioDecoder
import com.andrerinas.openheadunit.decoder.audio.AudioRoutingPolicy
import com.andrerinas.openheadunit.decoder.audio.MicRecorder
import com.andrerinas.openheadunit.decoder.audio.PlaybackFocusPolicy
import com.andrerinas.openheadunit.decoder.video.VideoDecoder
import com.andrerinas.openheadunit.device.HcnKeepAlive
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.TsMainUiAudioChannel

/** The manager reaches the decoders only through these, so video and audio never see each other. */
interface BoxVideoSink {
    /** [sourceTimeUs] is the sender's time for the frame, when the protocol carries one. */
    fun decode(buf: ByteArray, off: Int, len: Int, sourceTimeUs: Long? = null)
    /** One callback for the decoder's three recovery hooks. */
    fun hookKeyframeRequests(request: (reason: String) -> Unit)
    fun unhookKeyframeRequests()
    fun stop(reason: String)
}

interface BoxAudioSink {
    fun open()
    fun configure(channel: Int, format: CarPlayBoxAudioFormat.Format)
    fun write(channel: Int, buf: ByteArray, off: Int, len: Int)
    fun close()
}

interface BoxMic {
    fun start(onData: (buf: ByteArray, len: Int) -> Unit)
    fun stop()
}

class VideoDecoderBoxSink(private val videoDecoder: VideoDecoder) : BoxVideoSink {

    private var onError: ((String) -> Unit)? = null
    private var onStarved: (() -> Unit)? = null
    private var onDropped: (() -> Unit)? = null

    override fun decode(buf: ByteArray, off: Int, len: Int, sourceTimeUs: Long?) =
        videoDecoder.decode(buf, off, len, false, VideoDecoder.CodecType.H264, sourceTimeUs)

    override fun hookKeyframeRequests(request: (String) -> Unit) {
        val error: (String) -> Unit = { request("decoder error: $it") }
        val starved: () -> Unit = { request("keyframe starved") }
        val dropped: () -> Unit = { request("frame dropped") }
        onError = error
        onStarved = starved
        onDropped = dropped
        videoDecoder.onDecoderError = error
        videoDecoder.onKeyframeStarved = starved
        videoDecoder.onFrameDropped = dropped
    }

    /** Clears each hook only when it is still ours. */
    override fun unhookKeyframeRequests() {
        if (videoDecoder.onDecoderError === onError) videoDecoder.onDecoderError = null
        if (videoDecoder.onKeyframeStarved === onStarved) videoDecoder.onKeyframeStarved = null
        if (videoDecoder.onFrameDropped === onDropped) videoDecoder.onFrameDropped = null
        onError = null
        onStarved = null
        onDropped = null
    }

    override fun stop(reason: String) = videoDecoder.stop(reason)
}

interface BoxAudioFocus {
    /** [carUsage] non-null asks with that usage instead of the one [stream] maps to. */
    fun request(stream: Int, focusGain: Int, carUsage: AudioRoutingPolicy.CarUsage? = null)
    fun abandon()
}

object NoOpBoxAudioFocus : BoxAudioFocus {
    override fun request(stream: Int, focusGain: Int, carUsage: AudioRoutingPolicy.CarUsage?) = Unit
    override fun abandon() = Unit
}

/**
 * Acquires Android Audio Focus for CarPlay audio playback so OEM head units (e.g. Geely/Neusoft,
 * Topway, FYT) route amplifier output to Android's audio stream, and releases it on session end.
 */
class AndroidBoxAudioFocus(
    context: Context,
    /** Asked at each request, so a device owner set while the service runs counts. */
    private val keepAlive: () -> Boolean = { HcnKeepAlive.isActive(context.applicationContext) },
) : BoxAudioFocus {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val lock = Any()
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        AppLog.i("CarPlayAudioFocus: focus change=$change")
    }
    private var activeRequest: Any? = null // AudioFocusRequest on API 26+
    private var activeStream: Int? = null
    private var activeGain: Int? = null

    override fun request(stream: Int, focusGain: Int, carUsage: AudioRoutingPolicy.CarUsage?) {
        val am = audioManager ?: return
        synchronized(lock) {
            // Avoid redundant requests if we already hold permanent gain on the same stream.
            if (activeGain == AudioManager.AUDIOFOCUS_GAIN && activeStream == stream && focusGain == AudioManager.AUDIOFOCUS_GAIN) {
                return
            }
            abandonLocked(am)
            val systemGain = PlaybackFocusPolicy.protocolSystemGain(focusGain, keepAlive())
            val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val usage = carUsage?.usage ?: AudioRoutingPolicy.streamUsage(stream)
                val contentType = carUsage?.contentType ?: AudioRoutingPolicy.streamContentType(usage)
                val attrs = AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(contentType)
                    .build()
                val req = AudioFocusRequest.Builder(systemGain)
                    .setAudioAttributes(attrs)
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener(focusListener)
                    .build()
                activeRequest = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(focusListener, stream, systemGain)
            }
            activeStream = stream
            activeGain = focusGain
            AppLog.i("CarPlayAudioFocus: request stream=$stream${carUsage?.let { " usage=${it.usage}" } ?: ""} gain=$systemGain -> ${if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) "GRANTED" else "FAILED ($result)"}")
            TsMainUiAudioChannel.restore(appContext, "CarPlay audio", true)
        }
    }

    override fun abandon() {
        val am = audioManager ?: return
        synchronized(lock) {
            if (activeStream == null && activeRequest == null) return
            abandonLocked(am)
            AppLog.i("CarPlayAudioFocus: abandoned")
        }
    }

    private fun abandonLocked(am: AudioManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            (activeRequest as? AudioFocusRequest)?.let { am.abandonAudioFocusRequest(it) }
            activeRequest = null
        } else if (activeStream != null) {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(focusListener)
        }
        activeStream = null
        activeGain = null
    }
}

class AudioDecoderBoxSink(
    private val audioDecoder: AudioDecoder,
    private val settings: Settings,
    private val focus: BoxAudioFocus = NoOpBoxAudioFocus,
) : BoxAudioSink {

    private var session: AudioDecoder.PlaybackSession? = null

    override fun open() {
        if (!settings.enableAudioSink) return
        session = audioDecoder.openSession(AudioDecoder.PlaybackCallbacks())
    }

    override fun configure(channel: Int, format: CarPlayBoxAudioFormat.Format) {
        if (!settings.enableAudioSink) return
        val s = session ?: return
        // Car usages replace the stream choices; see AudioRoutingPolicy. Null keeps the streams.
        val carUsage = if (settings.usesCarAudioUsages) AudioRoutingPolicy.carOutput(channel) else null
        val stream = carUsage?.legacyStream ?: AudioConfigs.stream(channel, settings)
        focus.request(stream, focusGainFor(channel), carUsage)
        val offset = when (channel) {
            Channel.ID_AUD -> settings.mediaVolumeOffset
            Channel.ID_AU1 -> settings.guidanceVolumeOffset
            Channel.ID_AU2 -> settings.systemVolumeOffset
            else -> 0
        }
        val gain = (1.0f + (offset / 100.0f)).coerceIn(0.0f, 2.5f)
        audioDecoder.stop(channel, s)
        audioDecoder.start(
            channel, stream, format.sampleRate, 16, format.channels,
            isAac = format.isAac,
            gain = gain,
            audioLatencyMultiplier = settings.audioLatencyMultiplier,
            audioQueueCapacity = settings.audioQueueCapacity,
            attachHwDspEqualizer = settings.attachHwDspEqualizer,
            preferAAudio = settings.useAAudioOutput,
            isAdts = false,
            session = s,
            carUsage = carUsage,
        )
    }

    override fun write(channel: Int, buf: ByteArray, off: Int, len: Int) {
        if (!settings.enableAudioSink) return
        val s = session ?: return
        audioDecoder.decode(channel, buf, off, len, s)
    }

    override fun close() {
        session?.let { audioDecoder.closeSession(it) }
        session = null
        focus.abandon()
    }

    companion object {
        internal fun focusGainFor(channel: Int): Int = when (channel) {
            Channel.ID_AU1 -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            Channel.ID_AU2 -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
            else -> AudioManager.AUDIOFOCUS_GAIN
        }
    }
}

class MicRecorderBoxMic(private val micRecorder: MicRecorder) : BoxMic {

    override fun start(onData: (ByteArray, Int) -> Unit) {
        val listener = object : MicRecorder.Listener {
            override fun onMicDataAvailable(mic_buf: ByteArray, mic_audio_len: Int, peak: Int) =
                onData(mic_buf, mic_audio_len)

            // A dead capture holds the audio mode until stop(); a late one must not stop its replacement.
            override fun onMicCaptureFailed(error: Int) {
                MicRecorder.postLifecycle { if (micRecorder.listener === this) micRecorder.stop() }
            }
        }
        // Set on the worker, so a start still queued cannot take this listener.
        MicRecorder.postLifecycle {
            micRecorder.listener = listener
            // A refused start can leave the route and the foreground claim held.
            if (micRecorder.start() != 0) micRecorder.stop()
        }
    }

    override fun stop() {
        MicRecorder.postLifecycle { micRecorder.stop() }
    }
}
