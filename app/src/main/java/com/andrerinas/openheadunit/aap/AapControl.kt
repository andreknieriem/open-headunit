package com.andrerinas.openheadunit.aap

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import com.andrerinas.openheadunit.aap.protocol.Channel
import com.andrerinas.openheadunit.aap.protocol.messages.DrivingStatusEvent
import com.andrerinas.openheadunit.aap.protocol.messages.LocationSourceAnnouncementPolicy
import com.andrerinas.openheadunit.aap.protocol.messages.LocationUpdateEvent
import com.andrerinas.openheadunit.aap.protocol.messages.ServiceDiscoveryResponse
import com.andrerinas.openheadunit.aap.protocol.messages.StoppedCarSensors
import com.andrerinas.openheadunit.aap.protocol.messages.VideoFocusEvent
import com.andrerinas.openheadunit.aap.protocol.proto.Common
import com.andrerinas.openheadunit.aap.protocol.proto.Control
import com.andrerinas.openheadunit.aap.protocol.proto.Input
import com.andrerinas.openheadunit.aap.protocol.proto.Media
import com.andrerinas.openheadunit.aap.protocol.proto.Sensors
import com.andrerinas.openheadunit.decoder.audio.MicRecorder
import com.andrerinas.openheadunit.decoder.audio.MicrophonePolicy
import com.andrerinas.openheadunit.decoder.video.VideoDecoder
import com.andrerinas.openheadunit.decoder.video.VideoDecoderBackendPolicy
import com.andrerinas.openheadunit.location.LocationHolder
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.utils.Utils

interface AapControl {
    fun execute(message: AapMessage): Int
}

internal class AapControlMedia(
    private val aapTransport: AapTransport,
    private val micRecorder: MicRecorder,
    private val aapAudio: AapAudio): AapControl {

    private var lastNativeFocusRequestTime = 0L
    private var nativeFocusRequestCount = 0

    override fun execute(message: AapMessage): Int {

        when (message.type) {
            Media.MsgType.MEDIA_MESSAGE_SETUP_VALUE -> {
                val setupRequest = message.parse(Media.MediaSetupRequest.newBuilder()).build()
                return mediaSinkSetupRequest(setupRequest, message.channel)
            }
            Media.MsgType.MEDIA_MESSAGE_START_VALUE -> {
                if (message.size > 16 * 1024) {
                    aapTransport.quit()
                    return -1
                }
                val startRequest = message.parse(Media.Start.newBuilder()).build()
                return mediaStartRequest(startRequest, message.channel)
            }
            Media.MsgType.MEDIA_MESSAGE_STOP_VALUE -> return mediaSinkStopRequest(message.channel)
            Media.MsgType.MEDIA_MESSAGE_OPTIONS_VALUE -> {
                if (aapTransport.mediaSessions.acceptsUpdate(message.channel) && message.size <= 16 * 1024) {
                    val options = message.parse(Media.MediaOptions.newBuilder()).build()
                    if (aapTransport.mediaSessions.update(message.channel, options)) {
                        noteMediaOptions(options)
                        aapTransport.applyMediaRuntime(message.channel)
                    }
                }
                return 0
            }
            Media.MsgType.MEDIA_MESSAGE_VIDEO_FOCUS_REQUEST_VALUE -> {
                val focusRequest = message.parse(Media.VideoFocusRequestNotification.newBuilder()).build()
                AppLog.i("RX: Video Focus Request - mode: %s, reason: %s, channel: %s",
                    focusRequest.mode, focusRequest.reason, Channel.name(message.channel))

                val answer = SecondaryVideoFocusPolicy.onFocusRequest(message.channel, focusRequest.mode)
                if (answer == SecondaryVideoFocusPolicy.Answer.AUX_RELEASED) {
                    AppLog.i("The phone released the second display's video. The main session continues.")
                } else if (answer == SecondaryVideoFocusPolicy.Answer.GRANT_ON_CHANNEL) {
                    AppLog.i("Granting video focus on %s", Channel.name(message.channel))
                    aapTransport.send(VideoFocusEvent(gain = true, unsolicited = false, channel = message.channel))
                } else if (answer == SecondaryVideoFocusPolicy.Answer.NONE && focusRequest.mode == Media.VideoFocusMode.VIDEO_FOCUS_PROJECTED) {
                    if (MainVideoFocusRequestPolicy.shouldGrant(AapProjectionActivity.isForeground, aapTransport.videoDecoderHasSurface())) {
                        AppLog.i("Video focus PROJECTED granted on request")
                        aapTransport.send(VideoFocusEvent(gain = true, unsolicited = false))
                    } else {
                        AppLog.i("Video focus PROJECTED requested while the projection is not showing; it will be granted when the surface is ready")
                    }
                } else if (answer == SecondaryVideoFocusPolicy.Answer.RUN_EXIT_ACTION) {
                    AppLog.i("AapControlMedia: Video Focus NATIVE received (reason: ${focusRequest.reason}, audioMode=${aapAudio.currentAudioMode()}). Running the exit action.")
                    val ctx = aapTransport.context
                    val settings = App.provide(ctx).settings
                    when (settings.aaExitAction) {
                        Settings.ExitAction.OEM_LAUNCHER -> {
                            AppLog.i("ExitAction: Minimizing projection to OEM Launcher")
                            // Acknowledge VIDEO_FOCUS_NATIVE so peers (including TextureView/GLES
                            // sessions whose surface stays alive while covered) stop video and
                            // restart cleanly on the next VIDEO_FOCUS_PROJECTED without a cycle.
                            aapTransport.send(VideoFocusEvent(gain = false, unsolicited = false))
                            AapProjectionActivity.minimizeToHome(ctx)
                        }
                        Settings.ExitAction.APP_HOME -> {
                            AppLog.i("ExitAction: Returning to App Home")
                            aapTransport.send(VideoFocusEvent(gain = false, unsolicited = false))
                            AapProjectionActivity.returnToAppHome(ctx)
                        }
                        Settings.ExitAction.DISCONNECT -> {
                            AppLog.i("ExitAction: Disconnecting projection session")
                            aapTransport.wasUserExit = true
                            aapTransport.stop()
                        }
                        Settings.ExitAction.EXIT_DIALOG -> {
                            AppLog.i("ExitAction: Opening exit dialog")
                            AapProjectionActivity.requestExitDialog(ctx)
                        }
                    }
                }
                return 0
            }
            Media.MsgType.MEDIA_MESSAGE_MICROPHONE_REQUEST_VALUE -> {
                val micRequest = message.parse(Media.MicrophoneRequest.newBuilder()).build()
                return micRequest(micRequest)
            }
            Media.MsgType.MEDIA_MESSAGE_UPDATE_UI_CONFIG_REPLY_VALUE -> {
                AppLog.i("RX: Update UI Config Reply received. Acknowledging UI Config change.")
                aapTransport.onUpdateUiConfigReplyReceived?.invoke()
                return 0
            }
            Media.MsgType.MEDIA_MESSAGE_ACK_VALUE -> {
                if (message.channel == Channel.ID_MIC) {
                    aapTransport.onMicAck(message.parse(Media.Ack.newBuilder()).build())
                }
                return 0
            }
            else -> AppLog.e("Unsupported Media message type: ${message.type}")
        }
        return 0
    }

    private fun mediaStartRequest(request: Media.Start, channel: Int): Int {
        AppLog.i("Media Start Request %s: session=%d, config_index=%d", Channel.name(channel), request.sessionId, request.configurationIndex)

        val session = aapTransport.mediaSessions.start(channel, request)
        if (session == null) {
            AppLog.e("Media Start rejected: unadvertised sink/configuration $channel/${request.configurationIndex}")
            aapTransport.quit()
            return -1
        }
        session.options?.let(::noteMediaOptions)
        when (val format = session.format) {
            is GalMediaFormat.Video -> {
                val begun = if (channel == Channel.ID_VID) aapTransport.beginVideoSession(session)
                    else aapTransport.beginVideoSession(channel, session)
                if (!begun) {
                    aapTransport.quit()
                    return -1
                }
            }
            is GalMediaFormat.Audio -> {
                if (!aapAudio.selectFormat(channel, format.value)) {
                    aapTransport.quit()
                    return -1
                }
                aapTransport.startMediaRuntime(channel, session)
            }
        }
        aapTransport.noteAudioSinkStarted(channel)
        aapAudio.preparePlayback(channel)
        return 0
    }

    private fun noteMediaOptions(options: Media.MediaOptions) {
        AppLog.d("Media options received: %s", options)
    }

    private fun mediaSinkSetupRequest(request: Media.MediaSetupRequest, channel: Int): Int {

        AppLog.i("Media Sink Setup Request: %d on channel %s", request.type, Channel.name(channel))
        val advertisedCodec = aapTransport.mediaSessions.codec(channel)
        val validCodec = advertisedCodec == request.type && when {
            Channel.isAudio(channel) -> AudioSinkCodecPolicy.codecFor(request.type) != null
            channel == Channel.ID_MIC -> request.type == Media.MediaCodecType.MEDIA_CODEC_AUDIO_PCM_VALUE
            Channel.isVideo(channel) -> true
            else -> false
        }
        // Config offers READY/WAIT, not a failure status. Do not promise to decode a codec
        // this channel did not advertise; retire the connection without sending READY.
        if (!validCodec) {
            AppLog.e("Media Setup rejected: codec ${request.type} on channel $channel")
            aapTransport.quit()
            return -1
        }
        aapTransport.mediaSessions.stop(channel)
        aapTransport.applyMediaRuntime(channel)
        // Microphone credits belong to MicrophoneRequest, not the media sink table.
        val indices = if (channel == Channel.ID_MIC) listOf(0)
            else aapTransport.mediaSessions.configurationIndices(channel)
        if (indices.isEmpty() || Channel.isAudio(channel) && indices.any {
                val format = aapTransport.mediaSessions.format(channel, it) as? GalMediaFormat.Audio
                format == null || !GalAudioFormat.supported(format.value)
            }) {
            AppLog.e("Media Setup rejected: unsupported advertised format on channel $channel")
            aapTransport.quit()
            return -1
        }

        // Set up the advertised audio format before READY. Local sink health is separate
        // from protocol admission; a failed DSP worker must not tear down projection.
        if (Channel.isAudio(channel)) {
            aapAudio.noteSinkCodec(channel, request.type)
            // A repeated Setup does not silently reset a previously selected format.
            val index = aapTransport.mediaSessions.current(channel)?.configurationIndex
                ?.takeIf { it in indices } ?: indices.first()
            val format = aapTransport.mediaSessions.format(channel, index) as? GalMediaFormat.Audio
            if (format == null || !aapAudio.selectFormat(channel, format.value)) {
                aapTransport.quit()
                return -1
            }
        }

        val maxUnacked = maxUnackedFor(channel)
        val configResponse = Media.Config.newBuilder().apply {
            status = Media.Config.ConfigStatus.STATUS_READY
            this.maxUnacked = maxUnacked

            addAllConfigurationIndices(indices)
        }.build()
        AppLog.i("Config response: %s (maxUnacked=%d)", configResponse, maxUnacked)
        val msg = AapMessage(channel, Media.MsgType.MEDIA_MESSAGE_CONFIG_VALUE, configResponse)
        if (channel == Channel.ID_VID) {
            if (aapTransport.sendVideoSetupResponse(msg)) aapTransport.gainVideoFocus()
        } else {
            aapTransport.send(msg)
            if (SecondaryVideoFocusPolicy.grantsFocusAfterSetup(channel)) {
                // The phone streams to a second sink only once it holds focus on that sink's channel.
                AppLog.i("Granting video focus on %s after its setup", Channel.name(channel))
                aapTransport.noteAuxSinkConfigured()
                aapTransport.send(VideoFocusEvent(gain = true, unsolicited = false, channel = channel))
            }
        }

        // Pushing AudioFocusNotification
        if (Channel.isAudio(channel)) {
            val focusNotification = Control.AudioFocusNotification.newBuilder()
                .setFocusState(Control.AudioFocusNotification.AudioFocusStateType.STATE_GAIN)
                .setUnsolicited(true)
                .build()
            aapTransport.send(AapMessage(Channel.ID_CTR, Control.ControlMsgType.MESSAGE_AUDIO_FOCUS_NOTIFICATION_VALUE, focusNotification))
        }

        return 0
    }

    private fun maxUnackedFor(channel: Int): Int {
        if (Channel.isVideo(channel)) {
            // ServiceDiscovery's announcement, not the stored preference, chooses the decoder.
            // The auxiliary display is always announced as H.264.
            val codec = if (channel != Channel.ID_VID) VideoDecoder.CodecType.H264 else aapTransport.aapVideo.announcedCodec
                ?: if (aapTransport.settings.videoCodec == VideoDecoder.CodecType.H265.settingsValue) {
                    VideoDecoder.CodecType.H265
                } else {
                    VideoDecoder.CodecType.H264
                }
            val bundled = VideoDecoderBackendPolicy.useBundled(
                codec,
                aapTransport.settings.forceSoftwareDecoding,
                aapTransport.settings.softwareVideoDecoder,
            )
            // Software decoding needs a tighter window to prevent input lag. Preserve platform
            // throughput when bundled decoding is not selected or unavailable for this codec.
            // Credits count complete DATA messages, not individual keyframe fragments; the
            // transport queue separately bounds peers that exceed the advertised window.
            return VideoDecoderBackendPolicy.videoAckWindow(aapTransport.isWireless, bundled)
        }

        // Audio still benefits from a wider jitter window, especially on wireless.
        return if (aapTransport.isWireless) 30 else 16
    }

    private fun mediaSinkStopRequest(channel: Int): Int {
        AppLog.i("Media Sink Stop Request: " + Channel.name(channel))
        // Even a focus-cycle Stop ends option updates. Its already received tail retains
        // the same session ID and ACK mode until the next Start replaces ownership.
        aapTransport.mediaSessions.stop(channel)
        aapTransport.applyMediaRuntime(channel)
        if (Channel.isAudio(channel)) {
            // Before the sink goes: this silence is one the phone asked for.
            aapTransport.noteAudioSinkStopped(channel)
            aapAudio.stopAudio(channel)
        } else if (channel == Channel.ID_MIC) {
            // The mic is a source, so Channel.isAudio deliberately excludes it - widening that
            // predicate would make this head unit claim audio focus and precreate an AudioTrack for
            // a microphone. A stop here is still the phone saying it wants no more PCM, and until
            // now the recorder kept running and kept sending.
            aapTransport.closeMicSession()
        } else if (channel == Channel.ID_VID) {
            if (aapTransport.ignoreNextStopRequest) {
                AppLog.i("Video Sink Stopped -> Ignored (Forced Keyframe Request)")
                aapTransport.ignoreNextStopRequest = false
                return 0
            }
            AppLog.i("Video Sink Stopped -> Normal background/transition behavior")
        } else if (channel == Channel.ID_VID2) {
            AppLog.i(if (aapTransport.consumeAuxCycleStop()) "Auxiliary Video Sink Stopped -> Ignored (Forced Keyframe Request)"
                else "Auxiliary Video Sink Stopped -> the main session continues")
        }
        return 0
    }

    /**
     * Open or close an ACK-controlled microphone session and reply through its lifecycle owner.
     * Keep the request at INFO: it records the phone's ANC/EC preferences and maxUnacked window,
     * so a silent assistant can be traced from the request through capture and uplink summaries.
     * The window controls sending; ANC/EC settings describe the request, not proof that a device
     * enabled those effects. Native startup is asynchronous and must not block media reception.
     */
    private fun micRequest(micRequest: Media.MicrophoneRequest): Int {
        AppLog.i("Mic request: %s", micRequest)

        if (!micRequest.open) {
            aapTransport.closeMicSession(reply = true)
        } else if (aapTransport.mediaSessions.codec(Channel.ID_MIC) == null) {
            AppLog.w("Mic request declined: microphone was not advertised on this connection")
            aapTransport.rejectMicSession()
        } else if (MicrophonePolicy.declineReason(aapTransport.settings.useHeadUnitMicrophone,
                micRecorder.isAvailable) != MicrophonePolicy.Decline.NONE) {
            // A disabled head-unit microphone leaves capture with the phone or Bluetooth
            // headset. The service is not advertised in that mode; a request can still arrive
            // if the phone retained discovery data from an earlier connection.
            val reason = MicrophonePolicy.declineReason(aapTransport.settings.useHeadUnitMicrophone,
                micRecorder.isAvailable)
            AppLog.w("Mic request declined: $reason (head-unit microphone setting and availability)")
            aapTransport.rejectMicSession()
        } else {
            aapTransport.openMicSession(if (micRequest.hasMaxUnacked()) micRequest.maxUnacked else 2)
        }
        return 0
    }

    companion object {
        /** Time window for counting consecutive VIDEO_FOCUS_NATIVE requests. */
        private const val NATIVE_FOCUS_DEBOUNCE_MS = 5000L
        /** Number of NATIVE focus requests within the debounce window before stopping. */
        private const val MAX_NATIVE_FOCUS_RETRIES = 3
    }
}

internal class AapControlTouch(private val aapTransport: AapTransport): AapControl {

    override fun execute(message: AapMessage): Int {

        when (message.type) {
            Input.MsgType.BINDINGREQUEST_VALUE -> {
                val request = message.parse(Input.KeyBindingRequest.newBuilder()).build()
                return inputBinding(request, message.channel)
            }
            else -> AppLog.e("Unsupported Input message type: ${message.type}")
        }
        return 0
    }

    private fun inputBinding(request: Input.KeyBindingRequest, channel: Int): Int {
        if (channel != Channel.ID_INP) {
            AppLog.i("AapControlTouch: Input binding answered on %s", Channel.name(channel))
        }
        aapTransport.send(AapMessage(channel, Input.MsgType.BINDINGRESPONSE_VALUE, Input.BindingResponse.newBuilder()
                .setStatus(Common.MessageStatus.STATUS_SUCCESS)
                .build()))
        return 0
    }

}

internal class AapControlSensor(
        private val aapTransport: AapTransport,
        private val context: Context,
        private val settings: Settings): AapControl {

    override fun execute(message: AapMessage): Int {
        when (message.type) {
            Sensors.SensorsMsgType.SENSOR_STARTREQUEST_VALUE -> {
                val request = message.parse(Sensors.SensorRequest.newBuilder()).build()
                return sensorStartRequest(request, message.channel)
            }
            else -> AppLog.e("Unsupported Sensor message type: ${message.type}")
        }
        return 0
    }

    private fun sensorStartRequest(request: Sensors.SensorRequest, channel: Int): Int {
        AppLog.i("Sensor Start Request sensor: %s, minUpdatePeriod: %d", request.type.name, request.minUpdatePeriod)

        val accepted = aapTransport.sensorSubscriptions.request(request.type.number, request.minUpdatePeriod) { valid ->
            val msg = AapMessage(channel, Sensors.SensorsMsgType.SENSOR_STARTRESPONSE_VALUE, Sensors.SensorResponse.newBuilder()
                    .setStatus(if (valid) Common.MessageStatus.STATUS_SUCCESS else Common.MessageStatus.STATUS_INVALID_SENSOR)
                    .build())
            AppLog.i(msg.toString())
            aapTransport.sendSensorResponse(msg)
        }
        if (!accepted || request.minUpdatePeriod == -1L) return 0
        if (request.type == Sensors.SensorType.DRIVING_STATUS) {
            aapTransport.send(DrivingStatusEvent(Sensors.SensorBatch.DrivingStatusData.Status.UNRESTRICTED))
        }

        // Only announced in report-stopped test mode, so a request means this session uses it.
        if (StoppedCarSensors.eventFor(request.type.number) != null) {
            AppLog.i("Report-stopped test mode: sending stopped state for %s", request.type.name)
            repeatWhileSubscribed(request.type.number)
        }

        if (request.type == Sensors.SensorType.NIGHT) {
            AppLog.i("Night sensor requested. Triggering immediate update.")
            val intent = Intent(AapService.ACTION_REQUEST_NIGHT_MODE_UPDATE)
            intent.setPackage(context.packageName)
            context.sendBroadcast(intent)
        }

        if (request.type == Sensors.SensorType.LOCATION &&
            LocationSourceAnnouncementPolicy.announcesLocation(
                settings.useGpsForNavigation,
                App.provide(context).commManager.isLoopbackSession)) {
            // The phone only accepts LOCATION events once this request has been answered, which
            // can land well after TransportStarted (CommManager's own post-handshake flush can
            // race this and lose). This is the actual earliest point sending can succeed.
            //
            // currentGpsFix, not currentLocation: only this head unit's own GPS may be sent as the
            // car's position. A unit with no antenna attached passes every gate here and never
            // locks, and the broader accessor would hand it a network fix to send instead.
            val fix = LocationHolder.currentGpsFix(context)
            if (fix != null) {
                val queued = aapTransport.send(LocationUpdateEvent(fix))
                AppLog.i("LOCATION sensor requested. Sending current fix immediately. queued=$queued")
            } else {
                AppLog.i("LOCATION sensor requested. No recent GPS fix to prime with.")
            }
        }
        return 0
    }

    private val repeatHandler by lazy { Handler(Looper.getMainLooper()) }
    private val repeating = mutableSetOf<Int>() // touched on the main looper only

    /** The phone reads these as the car's current state, so resend each one while it is subscribed. */
    private fun repeatWhileSubscribed(type: Int) {
        val tick = object : Runnable {
            override fun run() {
                if (!aapTransport.isAlive || type !in aapTransport.sensorSubscriptions.activeTypes()) {
                    repeating.remove(type)
                    return
                }
                StoppedCarSensors.eventFor(type)?.let { aapTransport.send(it) }
                repeatHandler.postDelayed(this, STOPPED_STATE_REPEAT_MS)
            }
        }
        repeatHandler.post { if (repeating.add(type)) tick.run() }
    }

    private companion object {
        const val STOPPED_STATE_REPEAT_MS = 500L
    }
}

internal class AapControlService(
        private val aapTransport: AapTransport,
        private val aapAudio: AapAudio,
        private val settings: Settings,
        private val context: Context): AapControl {

    // Configuration indices must keep their meaning throughout the connection, including
    // repeated discovery requests after the settings screen has been opened.
    private var discoveryResponse: ServiceDiscoveryResponse? = null

    override fun execute(message: AapMessage): Int {

        when (message.type) {
            Control.ControlMsgType.MESSAGE_SERVICE_DISCOVERY_REQUEST_VALUE -> {
                val request = message.parse(Control.ServiceDiscoveryRequest.newBuilder()).build()
                return serviceDiscoveryRequest(request)
            }
            Control.ControlMsgType.MESSAGE_PING_REQUEST_VALUE -> {
                val pingRequest = message.parse(Control.PingRequest.newBuilder()).build()
                return pingRequest(pingRequest, message.channel)
            }
            Control.ControlMsgType.MESSAGE_PING_RESPONSE_VALUE -> {
                // The reader already recorded receipt for link health. A response ends the
                // exchange; replying here would turn an idle probe into a ping-pong loop.
                message.parse(Control.PingResponse.newBuilder()).build()
                return 0
            }
            // Phone battery status is informational and needs neither a consumer nor a reply.
            Control.ControlMsgType.MESSAGE_BATTERY_STATUS_NOTIFICATION_VALUE -> return 0
            Control.ControlMsgType.MESSAGE_NAV_FOCUS_REQUEST_VALUE -> {
                val navigationFocusRequest = message.parse(Control.NavFocusRequestNotification.newBuilder()).build()
                return navigationFocusRequest(navigationFocusRequest, message.channel)
            }
            Control.ControlMsgType.MESSAGE_BYEBYE_REQUEST_VALUE -> {
                val shutdownRequest = message.parse(Control.ByeByeRequest.newBuilder()).build()
                return byebyeRequest(shutdownRequest, message.channel)
            }
            Control.ControlMsgType.MESSAGE_BYEBYE_RESPONSE_VALUE -> {
                AppLog.i("Byebye Response received")
                return -1
            }
            Control.ControlMsgType.MESSAGE_VOICE_SESSION_NOTIFICATION_VALUE -> {
                val voiceRequest = message.parse(Control.VoiceSessionNotification.newBuilder()).build()
                return voiceSessionNotification(voiceRequest)
            }
            Control.ControlMsgType.MESSAGE_AUDIO_FOCUS_REQUEST_VALUE -> {
                val audioFocusRequest = message.parse(Control.AudioFocusRequestNotification.newBuilder()).build()
                return audioFocusRequest(audioFocusRequest, message.channel)
            }
            Control.ControlMsgType.MESSAGE_CHANNEL_CLOSE_NOTIFICATION_VALUE -> {
                AppLog.i("RX: Channel Close Notification on chan ${message.channel}")
                if (message.channel == Channel.ID_SEN) aapTransport.sensorSubscriptions.stopAll()
                if (message.channel == Channel.ID_BTH) aapTransport.bluetoothControl.closeChannel()
                if (message.channel == Channel.ID_MIC) aapTransport.closeMicSession()
                if (Channel.isAudio(message.channel) && aapTransport.isAudioSinkStarted(message.channel)) {
                    aapTransport.noteAudioSinkStopped(message.channel)
                    aapAudio.stopAudio(message.channel)
                }
                // Close may arrive without Stop. Retire runtime options without flushing
                // the buffered tail or changing the credits it already owns.
                aapTransport.mediaSessions.stop(message.channel)
                aapTransport.applyMediaRuntime(message.channel)
                return 0
            }
            else -> AppLog.e("Unsupported Control message type: ${message.type}")
        }
        return 0
    }


    private fun serviceDiscoveryRequest(request: Control.ServiceDiscoveryRequest): Int {
        AppLog.i("Service Discovery Request: %s", request.phoneName)

        val msg = discoveryResponse ?: run {
            val contract = checkNotNull(aapTransport.galContract) { "Service discovery before GAL agreement" }
            ServiceDiscoveryResponse(context, aapAudio.sessionConfig, aapTransport, contract).also {
                aapTransport.mediaSessions.advertise(contract.media, it.mediaOffer)
                aapTransport.sensorSubscriptions.advertise(it.sensorTypes)
                aapTransport.bluetoothControl.advertise(it.bluetoothAddress)
                discoveryResponse = it
            }
        }
        aapTransport.send(msg)
        return 0
    }

    private fun pingRequest(request: Control.PingRequest, channel: Int): Int {
        val response = Control.PingResponse.newBuilder()
                // Echo the phone's correlation token; the two monotonic clocks have different origins.
                .setTimestamp(request.timestamp)
                .build()

        val msg = AapMessage(channel, Control.ControlMsgType.MESSAGE_PING_RESPONSE_VALUE, response)
        aapTransport.send(msg)
        return 0
    }

    private fun navigationFocusRequest(request: Control.NavFocusRequestNotification, channel: Int): Int {
        AppLog.i("Navigation Focus Request: %s", request.focusType)

        val response = Control.NavFocusNotification.newBuilder()
                .setFocusType(Control.NavFocusType.NAV_FOCUS_PROJECTED)
                .build()

        val msg = AapMessage(channel, Control.ControlMsgType.MESSAGE_NAV_FOCUS_NOTIFICATION_VALUE, response)
        AppLog.i(msg.toString())

        aapTransport.send(msg)
        return 0
    }

    private fun byebyeRequest(request: Control.ByeByeRequest, channel: Int): Int {
        aapTransport.notePeerClose()
        AppLog.i("!!! RECEIVED BYEBYE REQUEST FROM PHONE !!! Reason: ${request.reason}")

        val msg = AapMessage(channel, Control.ControlMsgType.MESSAGE_BYEBYE_RESPONSE_VALUE, Control.ByeByeResponse.newBuilder().build())
        AppLog.i("Sending BYEYERESPONSE")
        aapTransport.send(msg)
        Utils.ms_sleep(500)
        AppLog.i("Calling aapTransport.quit(clean=true)")
        aapTransport.quit(clean = true)
        return -1
    }

    private fun voiceSessionNotification(request: Control.VoiceSessionNotification): Int {
        if (request.status == Control.VoiceSessionNotification.VoiceSessionStatus.VOICE_STATUS_START) {
            AppLog.i("Voice Session Notification: START")
            aapTransport.isAssistantActive = true
        } else if (request.status == Control.VoiceSessionNotification.VoiceSessionStatus.VOICE_STATUS_STOP) {
            AppLog.i("Voice Session Notification: STOP")
            aapTransport.isAssistantActive = false
        }
        return 0
    }

    private fun audioFocusRequest(notification: Control.AudioFocusRequestNotification, channel: Int): Int {
        AppLog.i("Audio Focus Request: ${notification.request}")

        // Always respond with the mapped focus state to AA — never deny.
        // the phone must always believe the headunit
        // has audio focus, otherwise it keeps audio output on the phone itself.
        val mappedState = focusResponse[notification.request]
        if (mappedState != null) {
            val response = Control.AudioFocusNotification.newBuilder()
                .setFocusState(mappedState)
                .build()
            AppLog.i("Sending immediate AudioFocusNotification: $mappedState (always-grant)")
            aapTransport.send(AapMessage(channel, Control.ControlMsgType.MESSAGE_AUDIO_FOCUS_NOTIFICATION_VALUE, response))

            // Sync MediaSession
            val isGain = mappedState == Control.AudioFocusNotification.AudioFocusStateType.STATE_GAIN
            aapTransport.onAudioFocusStateChanged?.invoke(isGain)
        }

        // Best-effort: request system audio focus to duck other apps on the headunit.
        // The result is intentionally ignored for the protocol response above, which has already
        // been sent — only the system-level grab is in question here, never the always-grant reply.
        if (aapAudio.sessionConfig.enabled) {
            if (aapAudio.sessionConfig.staticFocus) {
                AppLog.i("Static Audio Focus active - skipping dynamic system focus request to prevent routing loss")
            } else {
                // Gated at the call site, not inside postProtocolFocusChange: that function is also the
                // static path's permanent grab from CommManager, where the answer is the opposite.
                val isRelease = notification.request.number ==
                        Control.AudioFocusRequestNotification.AudioFocusRequestType.RELEASE_VALUE
                if (aapAudio.shouldHonourProtocolFocusRequest(isRelease)) {
                    aapAudio.postProtocolFocusChange(aapAudio.streamFor(channel), notification.request.number, AudioManager.OnAudioFocusChangeListener {
                        AppLog.i("System audio focus changed: $it ${systemFocusName[it]}")
                    })
                }
            }
        } else {
            AppLog.i("Audio Sink disabled - skipping system audio focus request for channel ${Channel.name(channel)}")
        }

        return 0
    }

    companion object {
        private val systemFocusName = mapOf(
                AudioManager.AUDIOFOCUS_GAIN to "AUDIOFOCUS_GAIN",
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT to "AUDIOFOCUS_GAIN_TRANSIENT",
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE to "AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE",
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK to "AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK",
                AudioManager.AUDIOFOCUS_LOSS to "AUDIOFOCUS_LOSS",
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT to "AUDIOFOCUS_LOSS_TRANSIENT",
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK to "AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK",
                AudioManager.AUDIOFOCUS_NONE to "AUDIOFOCUS_NONE"
        )

        private val focusResponse = mapOf(
            Control.AudioFocusRequestNotification.AudioFocusRequestType.RELEASE to Control.AudioFocusNotification.AudioFocusStateType.STATE_LOSS,
            Control.AudioFocusRequestNotification.AudioFocusRequestType.GAIN to Control.AudioFocusNotification.AudioFocusStateType.STATE_GAIN,
            Control.AudioFocusRequestNotification.AudioFocusRequestType.GAIN_TRANSIENT to Control.AudioFocusNotification.AudioFocusStateType.STATE_GAIN_TRANSIENT,
            Control.AudioFocusRequestNotification.AudioFocusRequestType.GAIN_TRANSIENT_MAY_DUCK to Control.AudioFocusNotification.AudioFocusStateType.STATE_GAIN_TRANSIENT_GUIDANCE_ONLY
        )
    }
}

internal class AapControlGateway(
        private val aapTransport: AapTransport,
        private val serviceControl: AapControl,
        private val mediaControl: AapControl,
        private val touchControl: AapControl,
        private val sensorControl: AapControl): AapControl {

    constructor(aapTransport: AapTransport,
                micRecorder: MicRecorder,
                aapAudio: AapAudio,
                settings: Settings,
                context: Context) : this(
            aapTransport,
            AapControlService(aapTransport, aapAudio, settings, context),
            AapControlMedia(aapTransport, micRecorder, aapAudio),
            AapControlTouch(aapTransport),
            AapControlSensor(aapTransport, context, settings))

    override fun execute(message: AapMessage): Int {
        if (message.type == 7) {
            val request = message.parse(Control.ChannelOpenRequest.newBuilder()).build()
            return channelOpenRequest(request, message.channel)
        }

        // Type numbers are scoped by service. CONTROL explicitly selects generic control
        // handling even on an audio/video channel; channel number alone cannot choose the
        // protobuf schema. ChannelOpen above is handled before the service is established.
        if (message.flags.toInt() and AapMessageFraming.FLAG_BIT_CONTROL != 0) {
            return serviceControl.execute(message)
        }
        if (Channel.isInput(message.channel)) return touchControl.execute(message)
        when (message.channel) {
            Channel.ID_CTR -> return serviceControl.execute(message)
            Channel.ID_SEN -> return sensorControl.execute(message)
            Channel.ID_BTH -> return aapTransport.bluetoothControl.execute(message)
            Channel.ID_VID, Channel.ID_VID2, Channel.ID_AUD, Channel.ID_AU1, Channel.ID_AU2, Channel.ID_MIC ->
                return mediaControl.execute(message)
        }
        return 0
    }

    private fun channelOpenRequest(request: Control.ChannelOpenRequest, channel: Int): Int {
        val msg = AapMessage(channel, Control.ControlMsgType.MESSAGE_CHANNEL_OPEN_RESPONSE_VALUE, Control.ChannelOpenResponse.newBuilder()
                .setStatus(Common.MessageStatus.STATUS_SUCCESS)
                .build())
        aapTransport.send(msg)

        return 0
    }
}
