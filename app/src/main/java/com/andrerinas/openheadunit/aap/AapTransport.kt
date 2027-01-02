package com.andrerinas.openheadunit.aap

import android.app.UiModeManager
import android.content.Context
import android.content.Context.UI_MODE_SERVICE
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.view.KeyEvent
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.aap.protocol.Channel
import com.andrerinas.openheadunit.aap.protocol.messages.KeyCodeEvent
import com.andrerinas.openheadunit.aap.protocol.messages.MediaAck
import com.andrerinas.openheadunit.aap.protocol.messages.MicrophoneResponse
import com.andrerinas.openheadunit.aap.protocol.proto.Common
import com.andrerinas.openheadunit.aap.protocol.messages.Messages
import com.andrerinas.openheadunit.aap.protocol.messages.ScrollWheelEvent
import com.andrerinas.openheadunit.aap.protocol.messages.SensorEvent
import com.andrerinas.openheadunit.aap.protocol.messages.VideoFocusEvent
import com.andrerinas.openheadunit.secondscreen.SecondScreenHub
import com.andrerinas.openheadunit.secondscreen.SecondScreenOutputPolicy
import com.andrerinas.openheadunit.decoder.audio.MicrophonePolicy
import com.andrerinas.openheadunit.decoder.video.FocusCycleLever
import com.andrerinas.openheadunit.decoder.video.KeyframeCycleEscalationPolicy
import com.andrerinas.openheadunit.decoder.video.WarmRelaunchKeyframePolicy
import com.andrerinas.openheadunit.input.KeyCode
import com.andrerinas.openheadunit.input.LockedInputPolicy
import com.andrerinas.openheadunit.aap.protocol.proto.Input
import com.andrerinas.openheadunit.utils.AuditReportPolicy
import com.andrerinas.openheadunit.utils.LegacyOptimizer
import com.andrerinas.openheadunit.connection.wifi.direct.ScanStallWatch
import com.andrerinas.openheadunit.connection.projection.ProjectionConnection
import com.andrerinas.openheadunit.connection.projection.AbstractUsbProjectionConnection
import com.andrerinas.openheadunit.connection.projection.SocketProjectionConnection
import com.andrerinas.openheadunit.connection.usb.UsbRecoveryDevice
import com.andrerinas.openheadunit.contract.ProjectionActivityRequest
import com.andrerinas.openheadunit.decoder.audio.AudioDecoder
import com.andrerinas.openheadunit.decoder.audio.AudioDiagnostics
import com.andrerinas.openheadunit.decoder.audio.MicRecorder
import com.andrerinas.openheadunit.decoder.video.DecoderStopPolicy
import com.andrerinas.openheadunit.decoder.video.VideoDecoder
import com.andrerinas.openheadunit.main.BackgroundNotification
import com.andrerinas.openheadunit.ssl.SingleKeyKeyManager
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.BluetoothLinkMonitor
import com.andrerinas.openheadunit.utils.Settings
import com.andrerinas.openheadunit.aap.protocol.proto.Control
import com.andrerinas.openheadunit.aap.protocol.proto.Media
import com.andrerinas.openheadunit.aap.protocol.proto.MediaPlayback
import com.andrerinas.openheadunit.utils.Utils

/**
 * Core AAP message pump.
 *
 * Owns three [HandlerThread]s:
 * - **Send** (`Aap::Send`) — encrypts and delivers outbound messages.
 * - **Poll** (`Aap::Poll`) — reads, decrypts, and dispatches inbound messages.
 * - **Video** (`Aap::Video`) — assembles and decodes the picture, so the
 *   decoder's own backpressure park cannot hold the socket shut on every other channel.
 * A second-screen session adds a fourth, **Video aux** (`Aap::VideoAux`), for its stream.
 *
 * Lifecycle: [startHandshake] → [startReading] → message loop → [stop]/[quit].
 *
 * @param audioDecoder Decodes PCM audio received from the phone.
 * @param videoDecoder Decodes H.264/H.265 video received from the phone.
 * @param audioManager Used to request and release audio focus.
 * @param settings User preferences (SSL mode, key mappings, microphone sample rate, …).
 * @param notification Background notification handle; updated as connection state changes.
 * @param context Application context; used for broadcasts and system services.
 * @param onAaMediaMetadata Optional callback when the phone sends media metadata (now-playing).
 * @param onAaPlaybackStatus Optional callback when the phone sends playback status/position.
 * @param externalSsl Optional singleton [AapSslContext] whose internal [javax.net.ssl.SSLContext]
 *   (and its `ClientSessionContext` session cache) survives across [AapTransport] recreations.
 *   When provided, JSSE can resume the previous TLS session on reconnect, skipping 4–6
 *   round-trips and saving 1–3 s of handshake time. Pass `null` to create a fresh
 *   [AapSslContext] per transport (no session resumption).
 */
class AapTransport(
        audioDecoder: AudioDecoder,
        private val videoDecoder: VideoDecoder,
        audioManager: AudioManager,
        internal val settings: Settings,
        private val notification: BackgroundNotification,
        val context: Context,
        private val onAaMediaMetadata: ((MediaPlayback.MediaMetaData, AaPresentationSession) -> Unit)? = null,
        private val onAaPlaybackStatus: ((MediaPlayback.MediaPlaybackStatus, AaPresentationSession) -> Unit)? = null,
        private val onAaPresentationClosed: ((AaPresentationSession) -> Unit)? = null,
        private val externalSsl: AapSslContext? = null,
        private val nightOverlayState: NightOverlayState? = null) {

    val ssl: AapSsl = externalSsl?.newSession() ?: AapSslContext(SingleKeyKeyManager(context))
    private val tlsWriter = AapTlsWriter(ssl, ::writeTlsFrame)

    private fun writeTlsFrame(bytes: ByteArray, size: Int): Int {
        val sent = try {
            connection?.sendBlocking(bytes, size, 250) ?: -1
        } catch (e: Exception) {
            AppLog.w("AapTransport: send incomplete (ret=-1 of $size): ${e.javaClass.simpleName}: ${e.message}")
            return -1
        }
        // Both application and TLS-only control frames use this wire boundary. Report actual
        // ciphertext bytes here; the plaintext message length cannot describe a short write.
        if (sent != size) AppLog.w("AapTransport: send incomplete (ret=$sent of $size)")
        return sent
    }

    internal val aapAudio: AapAudio
    internal val aapVideo: AapVideo
    private var sendThread: HandlerThread? = null
    private var pollThread: HandlerThread? = null
    /** The main display's video. A second display gets its own lane, never a share of this one. */
    private val videoLane: VideoLane

    /** The auxiliary display's, built on its first message because a session may not have one. */
    @Volatile
    private var auxVideoLane: VideoLane? = null
    @Volatile private var auxDecoderWired: VideoDecoder? = null

    // Only short resource publication runs under this lock; socket/TLS I/O and joins do not.
    private val lifecycleLock = Any()
    @Volatile private var closing = false
    @Volatile private var projectionVideoFocusSuppressed = false
    // Guarded by lifecycleLock. Starting the reader does not open the video service: the
    // initial focus follows Config so UI startup cannot overtake video service negotiation.
    private var videoSetupQueued = false
    private var pendingVideoFocus: AapMessage? = null

    internal fun setProjectionVideoFocusSuppressed(suppressed: Boolean) = synchronized(lifecycleLock) {
        projectionVideoFocusSuppressed = suppressed
        // A device overlay can arrive between an early gain and Setup. Do not replay that
        // gain when the phone finally opens video; the caller sends the current loss state.
        if (suppressed) pendingVideoFocus = null
    }

    private var handshakeStarted = false
    private val handshakeFinished = java.util.concurrent.CountDownLatch(1)
    private val terminated = java.util.concurrent.CountDownLatch(1)
    private var retiringWorkers: List<Thread> = emptyList()

    private val micRecorder: MicRecorder = MicRecorder(context)
    internal val bluetoothControl = AapControlBluetooth(context, send = { reply, current ->
        sendIfCurrent({ if (current()) reply else null })
    })
    internal val sensorSubscriptions = GalSensorSubscriptions<SensorEvent>()
    private val droppedSensorEvents = HashMap<Int, Int>(4)
    private var lastSensorDropLogMs = 0L
    private val keyCodes = mutableMapOf<Int, Int>()
    private val modeManager: UiModeManager =
        context.getSystemService(UI_MODE_SERVICE) as UiModeManager
    private var connection: ProjectionConnection? = null
    private var aapRead: AapRead? = null
    var isQuittingAllowed: Boolean = false

    val isWireless: Boolean
        get() = connection is SocketProjectionConnection
    var ignoreNextStopRequest: Boolean = false
    /** Why the last [startHandshake] failed, for callers that report it. */
    enum class HandshakeFailure {
        NONE,

        /**
         * An opening VersionRequest was sent on a live link, but no response bytes or read
         * error arrived within the version budget. This does not identify why the peer is quiet.
         */
        PEER_SILENT,

        /** A send or receive of the version exchange returned an error. */
        TRANSPORT_ERROR,

        /** The version response came back and the TLS handshake after it failed. */
        SSL,

        OTHER
    }

    @Volatile var lastHandshakeFailure: HandshakeFailure = HandshakeFailure.NONE
        private set

    /** Set by [AapControl] when VIDEO_FOCUS_NATIVE triggers a stop (user tapped Exit). */
    @Volatile var wasUserExit: Boolean = false
    @Volatile var onQuit: ((Boolean) -> Unit)? = null
    private val quitLock = Any()
    private var peerRequestedClose = false

    internal fun notePeerClose() = synchronized(quitLock) {
        // ByeByeRequest and the Helper close marker end the session by choice. A queued write
        // after the peer closes must retain that reason when it wins the teardown race.
        peerRequestedClose = true
    }
    var isAssistantActive = false
    var onAudioFocusStateChanged: ((Boolean) -> Unit)? = null
    var onUpdateUiConfigReplyReceived: (() -> Unit)? = null

    // Capture the choice once: Save during a connection applies to the next one.
    private val galCompatibilityMode = settings.galCompatibilityMode
    private val displaySettings = GalDisplaySettings(
        settings.hideClock, settings.hideBatteryLevel, settings.hidePhoneSignal, settings.hideExitButton)
    @Volatile internal var galContract: GalConnectionContract? = null
        private set
    val negotiatedVersion: AapVersionNegotiation.Result?
        get() = galContract?.negotiation?.finalResponse
    internal val mediaSessions = GalMediaSessions()
    private val presentationController = GalPresentationController()
    private val mediaStatistics = GalMediaStatistics()
    private val mediaStatisticsTick = object : Runnable {
        override fun run() {
            if (closing || !presentationSession.isActive) return
            val active = mediaSessions.active().filterValues { it.runtime.statisticsIntervalMs != null }
            mediaStatistics.retain(active.keys)
            val now = SystemClock.elapsedRealtime()
            for ((channel, session) in active) {
                val sample = when {
                    Channel.isAudio(channel) -> aapAudio.galPlaybackSample(channel)
                    channel == Channel.ID_VID -> aapVideo.galPlaybackSample()
                    else -> null
                }
                val report = mediaStatistics.observe(channel, session, sample, now) ?: continue
                // This callback owns the writer. Stop, new options, or a repeated session ID
                // must invalidate its snapshot before a prepared report starts its write.
                if (closing || mediaSessions.current(channel) !== session) continue
                val message = AapMessage(channel, Media.MsgType.MEDIA_MESSAGE_STATS_VALUE, report)
                if (sendEncryptedMessage(message.data, message.size) == AapTlsWriter.Result.FAILED) return
            }
            if (!closing && active.isNotEmpty()) sendHandler?.postDelayed(this, GalRuntimeOptions.MIN_REPORT_MS)
        }
    }

    internal fun startMediaRuntime(channel: Int, session: GalMediaSessions.Session) {
        presentationController.start(channel, session.generation, session.runtime)
        if (Channel.isAudio(channel)) aapAudio.setPresentationGeneration(channel, session.generation)
        applyMediaResources(channel, session.runtime)
    }

    internal fun applyMediaRuntime(channel: Int) {
        val session = mediaSessions.current(channel)
        val runtime = session?.takeIf { it.active }?.runtime ?: GalRuntimeOptions()
        if (session != null) {
            if (session.active) presentationController.update(channel, session.generation, runtime)
            else {
                presentationController.stop(channel, session.generation)
                if (Channel.isAudio(channel)) aapAudio.setPresentationGeneration(channel, null)
            }
        }
        applyMediaResources(channel, runtime)
    }

    private fun applyMediaResources(channel: Int, runtime: GalRuntimeOptions) {
        if (Channel.isAudio(channel)) aapAudio.applyGalBufferLimit(channel, runtime.audioBufferLimitMs)
        if (runtime.invalidFields.isNotEmpty()) {
            AppLog.w("GAL ignored invalid options: ${runtime.invalidFields.joinToString()}")
        }
        // Sampling and protobuf serialization stay off the receive/decode path. There is
        // only one writer-owned timer, and no timer at all without an active stats request.
        sendHandler?.post {
            sendHandler?.removeCallbacks(mediaStatisticsTick)
            if (!closing) mediaStatisticsTick.run()
        }
    }
    private var pollHandler: Handler? = null
    private val pollHandlerCallback = Handler.Callback {
        val readInstance = aapRead
        if (readInstance == null) {
            return@Callback false
        }

        val ret = readInstance.read()

        if (ret < 0) {
            AppLog.i("Quitting because ret < 0 ($ret)")
            this.quit(clean = (ret == -2))
            return@Callback true
        }

        pollHandler?.let {
            if (!it.hasMessages(MSG_POLL)) {
                it.sendEmptyMessage(MSG_POLL)
            }
        }

        return@Callback true
    }
    private val presentationSession = AaPresentationSession()
    private var sendHandler: Handler? = null
    private val sendHandlerCallback = Handler.Callback {
        // Timed because the media channels are flow-controlled: acks that stay in here stall video
        // and audio together and leave control traffic alone, which is indistinguishable from the
        // phone going quiet unless one end or the other is actually measured. This thread serves one
        // socket, so the write's own duration is the time the uplink refused to drain.
        val startedMs = SystemClock.elapsedRealtime()
        val queueMs = (SystemClock.uptimeMillis() - it.`when`).coerceAtLeast(0)
        val result = this.sendEncryptedMessage(
            data = it.obj as ByteArray,
            length = it.arg2
        )
        if (result == AapTlsWriter.Result.FAILED) return@Callback true
        val finishedMs = SystemClock.elapsedRealtime()
        val channel = (it.obj as ByteArray)[0].toInt() and 0xff
        if (audioTimingActive && Channel.isAudio(channel) && finishedMs >= nextSendTimingMs &&
            (queueMs >= 50 || finishedMs - startedMs >= 50)) {
            val line = "Audio transport send channel=$channel queue=${queueMs}ms encryptWrite=${finishedMs - startedMs}ms"
            AudioDiagnostics.record(finishedMs, line)
            AppLog.w(line)
            nextSendTimingMs = finishedMs + 1000
        }
        uplinkStallMonitor.onWrite(finishedMs - startedMs, finishedMs)
            ?.let { report -> AppLog.i("AapTransport: %s", report) }
        return@Callback true
    }

    private val keepaliveRunnable = Runnable { sendKeepalive() }

    private fun sendKeepalive(): Unit = synchronized(lifecycleLock) {
        val handler = sendHandler ?: return@synchronized
        if (closing || !presentationSession.isActive || aapRead == null ||
            !tlsWriter.isReady || connection !is SocketProjectionConnection) return@synchronized

        // The developer head-unit server answers pings but need not initiate them. Native
        // wireless peers also track HU pings independently of media, so keep the cadence
        // even while video/audio flows. Sending never refreshes actual inbound link health.
        enqueueMessage(controlPing())
        // Queue publication and retirement share the lock. TLS I/O stays on the normal
        // send callback outside this lock, and quit retains the existing read/write deadlines.
        handler.postDelayed(keepaliveRunnable, KEEPALIVE_INTERVAL_MS)
    }

    private fun controlPing(): AapMessage {
        val request = Control.PingRequest.newBuilder()
            // GAL uses nanoseconds; elapsedRealtime also works on API 16.
            .setTimestamp(SystemClock.elapsedRealtime() * 1_000_000L)
            .build()
        return AapMessage(Channel.ID_CTR, Control.ControlMsgType.MESSAGE_PING_REQUEST_VALUE, request)
    }

    // A probe belongs to this transport and to one uninterrupted stretch of inbound silence.
    private var usbProbeInboundMs = 0L
    @Volatile private var usbProbeFinishedMs = 0L

    internal fun usbIdleProbeTimedOut(): Boolean = synchronized(lifecycleLock) {
        if (closing || !presentationSession.isActive || aapRead == null ||
            !tlsWriter.isReady || connection?.type != ProjectionConnection.Type.USB) return false

        val now = SystemClock.elapsedRealtime()
        val inbound = lastMessageReceivedMs
        if (inbound == 0L || now - inbound <= ProjectionWatchdogPolicy.LINK_QUIET_MS) return false
        val finished = usbProbeFinishedMs
        if (usbProbeInboundMs == inbound) return finished != 0L && now - finished >= USB_PROBE_REPLY_MS
        if (usbProbeInboundMs != 0L && finished == 0L) return false // A write is still pending.

        usbProbeFinishedMs = 0L
        usbProbeInboundMs = inbound
        val queued = sendIfCurrent({ if (lastMessageReceivedMs == inbound) controlPing() else null }) { sent ->
            // If skipped, this inbound timestamp is obsolete. If sent, the reply window starts now.
            usbProbeFinishedMs = SystemClock.elapsedRealtime()
            if (sent) AppLog.d("AapTransport: sent idle USB link probe")
        }
        if (!queued) usbProbeInboundMs = 0L
        false
    }

    val isAlive: Boolean
        get() = pollThread?.isAlive ?: false

    /**
     * When the phone last said anything at all, on any channel. Zero until it has.
     *
     * The picture stopping and the link dying look identical if the only thing being measured is
     * frames: Android Auto sends no video while nothing on screen animates, so a paused full-screen
     * music player is indistinguishable from a dead socket to anything watching the decoder. This is
     * the signal that separates them - control, sensor, media-playback and audio traffic all keep
     * flowing while the picture is legitimately still.
     *
     * Written from the poll thread, read from the main thread by the projection watchdog.
     */
    @Volatile
    var lastMessageReceivedMs: Long = 0L
        private set

    /**
     * How long the link goes silent, and how often. Fed from the same funnel as
     * [lastMessageReceivedMs], because "the phone said something" is exactly the event it measures.
     */
    private val linkGapMonitor = LinkGapMonitor()
    /** A transport lives for one session, so this does too. */
    private val scanStallWatch = ScanStallWatch()

    /**
     * The same measurement again, per media channel.
     *
     * The link series above is deaf to the fault these were added for: the phone pings about once a
     * second on CONTROL for the life of the session, so a session whose picture and sound are both
     * gone still scores a healthy link. Measured across five captures of that fault, the link series
     * printed twice and never named an outage longer than 1.8 s while the picture was dead for six
     * seconds out of every ten. Whether video and audio went quiet *together* is the fact that
     * separates a dead radio from a stalled media path, and it takes three series to see it.
     */
    private val videoGapMonitor = LinkGapMonitor(
        LinkGapMonitor.SUBJECT_VIDEO,
        LinkGapMonitor.MIN_GAPS_MEDIA,
        LinkGapMonitor.MAX_DEAD_PERCENT_MEDIA
    )
    private val audioGapMonitor = LinkGapMonitor(
        LinkGapMonitor.SUBJECT_AUDIO,
        LinkGapMonitor.MIN_GAPS_MEDIA,
        LinkGapMonitor.MAX_DEAD_PERCENT_MEDIA
    )

    /**
     * Which audio channels the phone currently has started.
     *
     * Android Auto stops the media sink for every assistant session and every pause, and the audio
     * gap series counted those deliberate silences as outages - one window read 36% dead when all
     * of it was an assistant session.
     *
     * Skipping the gap when the first sink comes back puts that silence outside the window while
     * keeping what the window has already measured. A gate on the feed would instead have hidden
     * any stream that arrives without a start request; a reset would have restarted the 30 s window
     * on every cycle. The set keeps one channel closing from discarding another's window.
     */
    private val startedAudioChannels = HashSet<Int>()
    @Volatile internal var audioTimingActive = false
        private set
    private var nextReadTimingMs = 0L // poll thread only
    private var nextSendTimingMs = 0L // send thread only

    /** Whether our own writes are draining. See [UplinkStallMonitor]. */
    private val uplinkStallMonitor = UplinkStallMonitor()

    /**
     * How much actually arrives, which the three gap series above cannot say.
     *
     * A picture that sags without going quiet leaves every gap monitor silent, and a gap that is
     * named still does not say whether the link was full or the phone was holding back. See
     * [InboundRateMonitor].
     */
    private val inboundRateMonitor = InboundRateMonitor()

    internal val inboundTotals: InboundRateMonitor.Totals get() = inboundRateMonitor.totals
    internal val inboundWindowEdge: InboundRateMonitor.Totals? get() = inboundRateMonitor.windowEdge

    /** Which Bluetooth profiles share the radio, printed beside each quiet window. */
    private val bluetoothLinkMonitor = BluetoothLinkMonitor(context)

    private val micSessions = MicSessionController(
        lifecycle = MicRecorder::postLifecycle,
        sending = { job -> sendHandler?.post(job) },
        startCapture = { captured ->
            micRecorder.listener = object : MicRecorder.Listener {
                override fun onMicDataAvailable(mic_buf: ByteArray, mic_audio_len: Int, peak: Int) =
                    captured.data(mic_buf, mic_audio_len, peak)
                override fun onMicCaptureFailed(error: Int) = captured.failed()
                override fun isCurrent(): Boolean = captured.isCurrent()
            }
            micRecorder.start()
        },
        stopCapture = { micRecorder.stop() },
        response = { id, success ->
            send(MicrophoneResponse(
                if (success) Common.MessageStatus.STATUS_SUCCESS_VALUE
                else Common.MessageStatus.STATUS_INTERNAL_ERROR_VALUE, id))
        },
        data = ::sendMicrophoneData,
        clockMs = { SystemClock.elapsedRealtime() }, timestampUs = ::micTimestampUs,
        report = { AppLog.i("AapTransport: %s", it) }
    )

    internal fun sendMicrophoneData(bytes: ByteArray, timestamp: Long) {
        val frame = ByteArray(MicUplinkFrame.size(bytes.size))
        val length = MicUplinkFrame.build(timestamp, bytes, 0, bytes.size, frame)
        sendEncryptedMessage(frame, length)
    }

    internal fun openMicSession(maxUnacked: Int) = micSessions.open(maxUnacked)
    internal fun rejectMicSession() = micSessions.reject()
    internal fun closeMicSession(reply: Boolean = false) = micSessions.close(reply)

    /**
     * Called for every decrypted inbound message, from [AapMessageHandlerType.handle].
     *
     * [bytes] is the message payload. It is passed rather than derived here because this is a
     * funnel and the message is not: everything upstream already knows the size.
     */
    internal fun noteMessageReceived(channel: Int, bytes: Int) {
        val now = SystemClock.elapsedRealtime()
        lastMessageReceivedMs = now
        // Read before the monitor takes this message.
        scanStallWatch.noteMessage(now, linkGapMonitor.quietMs(now), channel == Channel.ID_AUD)
        linkGapMonitor.onMessage(now)?.let {
            AppLog.i("AapTransport: %s", it)
            scanStallWatch.noteQuiet()
        }
        inboundRateMonitor.onMessage(channel, bytes, now)?.let {
            AppLog.i("AapTransport: %s", it)
            bluetoothLinkMonitor.onWindow()
            val wireless = (connection as? SocketProjectionConnection)?.isLoopbackPeer == false
            scanStallWatch.onLinkWindow(context, settings, wireless, now)
        }
        val quiet = when {
            channel == Channel.ID_VID -> videoGapMonitor.onMessage(now)
            Channel.isAudio(channel) -> audioGapMonitor.onMessage(now)
            else -> null
        }
        quiet?.let { AppLog.i("AapTransport: %s | bluetooth %s", it, bluetoothLinkMonitor.describeNow()) }
    }

    /**
     * The phone started an audio sink. Called from [AapControlMedia.mediaStartRequest].
     *
     * The lock guards the set. The monitor itself needs none: this, [noteAudioSinkStopped] and
     * [noteMessageReceived] all reach here from the transport's poll thread.
     */
    internal fun noteAudioSinkStarted(channel: Int) {
        if (!Channel.isAudio(channel)) return
        val firstSink = synchronized(startedAudioChannels) {
            val wasEmpty = startedAudioChannels.isEmpty()
            startedAudioChannels.add(channel)
            audioTimingActive = true
            wasEmpty
        }
        if (firstSink) audioGapMonitor.skipExpectedGap(SystemClock.elapsedRealtime())
    }

    internal fun isAudioSinkStarted(channel: Int): Boolean =
        synchronized(startedAudioChannels) { channel in startedAudioChannels }

    /** The phone stopped an audio sink. Called from [AapControlMedia.mediaSinkStopRequest]. */
    internal fun noteAudioSinkStopped(channel: Int) {
        if (!Channel.isAudio(channel)) return
        synchronized(startedAudioChannels) {
            startedAudioChannels.remove(channel)
            audioTimingActive = startedAudioChannels.isNotEmpty()
        }
    }

    internal fun recordSlowAudioRead(timing: TransportReadTiming, nowMs: Long) {
        // Video shares this socket, but must not evict audio events or consume their report budget.
        if (!audioTimingActive || !Channel.isAudio(timing.channel) || nowMs < nextReadTimingMs) return
        val line = "Audio transport read channel=${timing.channel} readerGap=${timing.readerGapMs}ms " +
            "header=${timing.headerMs}ms body=${timing.bodyMs}ms decrypt=${timing.decryptMs}ms dispatch=${timing.dispatchMs}ms"
        AudioDiagnostics.report(nowMs, line, warning = true)
        nextReadTimingMs = nowMs + 1000
    }

    // Escalation state for KeyframeCycleEscalationPolicy - see triggerFocusCycleRecovery().
    // unrepairedSinceMs is when the picture was last known good: set by a shed reference frame, a
    // rebuilt or starved codec, or a corrupt access unit off the wire, and cleared when a keyframe
    // reaches the codec. Zero means nothing is broken.
    private var unrepairedSinceMs = 0L
    private var focusCyclesUsedThisSession = 0
    private var lastFocusCycleMs = 0L

    /**
     * Lifetime spends and the budget's last movement, for
     * [KeyframeCycleEscalationPolicy.cyclesToRefund]. The spend counter is what the per-drive
     * ceiling reads and refunds never touch it; the stamp moves on every spend and every refund,
     * so refunds accrue one per quiet window rather than all against the first spend.
     */
    private var focusCyclesSpentThisSession = 0
    private var lastBudgetChangeMs = 0L

    /**
     * When an access unit last arrived broken on the wire, as opposed to when the decoder last had
     * no picture. Zero until the first one. Session state like the two fields above, and reset the
     * same way they are - by the transport being torn down and rebuilt.
     */
    private var lastWireCorruptionMs = 0L

    /**
     * Print budget for the held-cycle line, in the shape [AuditReportPolicy] already governs.
     *
     * A hold is re-checked every [KeyframeCycleEscalationPolicy.ESCALATE_AFTER_UNREPAIRED_MS], which
     * has to stay short so a reserved cycle lands promptly once the wire settles. The last cycle of
     * a session holds without a ceiling, so that check can repeat for minutes - a hundred identical
     * lines across the injection run that motivated the reserve. Reset when the unrepaired clock
     * arms, not when a cycle fires: one broken stretch is one story, and it can hold, cycle and hold
     * again inside itself. What the reset guarantees is that the *first* line of every new stretch
     * prints, which is the one a rig round reads.
     */
    private var quietHoldReports = 0
    private var quietHoldLastLogMs = 0L
    private var quietHoldSuppressed = 0

    /** The one claim on the release/regain cycle, shared with the projection activity's escalation. */
    private val focusCycleLever = FocusCycleLever()

    /** Takes the lever for one cycle. False when the other escalation already holds it. */
    internal fun beginFocusCycle(): Boolean = synchronized(lifecycleLock) {
        // A release/regain cycle needs a running video service. Before Setup, coalescing its
        // release would leave ignoreNextStopRequest armed without ever sending that release.
        videoSetupQueued && !closing && presentationSession.isActive && focusCycleLever.tryClaim()
    }

    /**
     * Sends the first half of a keyframe cycle.
     *
     * Both escalations go through here, so the release and the [ignoreNextStopRequest] that marks
     * its answering sink stop as expected are written once rather than in two places that have to
     * stay in step.
     */
    internal fun sendKeyframeCycleRelease() {
        ignoreNextStopRequest = true
        send(VideoFocusEvent(gain = false, unsolicited = false))
    }

    /** Hands the lever back. Idempotent - see [FocusCycleLever.release]. */
    internal fun endFocusCycle() = focusCycleLever.release()

    /** Second half of an escalated focus cycle - see [WarmRelaunchKeyframePolicy.FOCUS_CYCLE_GAP_MS]. */
    private val focusCycleGainRunnable = Runnable {
        if (projectionVideoFocusSuppressed) {
            AppLog.i("AapTransport: skipping keyframe-cycle focus regain while projection focus is suppressed")
        } else {
            AppLog.w("AapTransport: retaking video focus to complete the keyframe cycle")
            send(VideoFocusEvent(gain = true, unsolicited = true))
        }
        endFocusCycle()
    }

    /**
     * Armed by the first shed frame of an unrepaired stretch, cancelled by the keyframe that repairs
     * it. This is what makes the escalation reachable at all: recovery requests are throttled to one
     * a second, so a single dropped frame produces exactly one call into
     * [triggerFocusCycleRecovery] - anything that escalated on a *count* of calls could never fire
     * for the one-lost-frame case the fix exists for.
     */
    private val unrepairedCheckRunnable = Runnable { escalateIfStillUnrepaired() }

    /**
     * Asks the phone for a fresh keyframe with a gain-only nudge, and starts the clock that decides
     * whether the nudge was enough.
     *
     * The nudge is measured inert across three hardware rounds - see [KeyframeCycleEscalationPolicy]
     * for the numbers - but it costs one message, does not disturb the running stream the way a
     * release can, and has only ever been tested against one phone. It stays the first response.
     *
     * @param escalatable whether this caller's stream is live enough to earn a focus release if the
     *   nudge goes unanswered. True for the dropped-frame path, for both decoder paths (a rebuilt
     *   or keyframe-starved codec is the picture most certainly gone and least able to come back),
     *   and for [AapVideo]'s corruption path, all behind the same
     *   [VideoDecoder.hasRenderedThisSession] gate. The corruption path used to pass a hard false,
     *   which left a wire truncation with only the inert nudge and a picture that stayed broken
     *   for tens of seconds until the phone's own keyframe, against the escalation's few. Lever
     *   overlap with [WarmRelaunchKeyframePolicy] is handled by the lever's single owner
     *   ([com.andrerinas.openheadunit.connection.CommManager.releaseVideoFocusForKeyframe]), and
     *   the ordering still favours the surface path: 850ms against this one's 2000ms.
     *
     * @param wireCorruption whether the caller is reporting an access unit that arrived broken *on
     *   the wire*, which is what [KeyframeCycleEscalationPolicy]'s quiet gate reads. Its own
     *   parameter rather than `!escalatable`: those were the same bit inverted only because
     *   [AapVideo] was the sole non-escalatable caller, so the stamp could not survive that path
     *   becoming escalatable. Now the decoder paths report a consequence and say so, and the video
     *   path reports a cause and says so.
     */
    @Synchronized
    private fun triggerFocusCycleRecovery(escalatable: Boolean, wireCorruption: Boolean) {
        if (projectionVideoFocusSuppressed) return
        AppLog.w("AapTransport: Requesting recovery keyframe (unsolicited focus gain).")
        send(VideoFocusEvent(gain = true, unsolicited = true))

        // Settled quiet earns spent cycles back, judged before this fault stamps the corruption
        // clock - the stretch being judged is the one this fault just ended. Granted here, on the
        // fault that needs it, rather than on a timer: escalateIfStillUnrepaired() only runs while
        // the clock is armed, and a repaired picture is exactly when a refund becomes possible.
        val refundNow = SystemClock.elapsedRealtime()
        val refund = KeyframeCycleEscalationPolicy.cyclesToRefund(
            refundNow,
            focusCyclesUsedThisSession,
            focusCyclesSpentThisSession,
            lastBudgetChangeMs,
            lastWireCorruptionMs,
            unrepairedSinceMs != 0L,
        )
        if (refund > 0) {
            focusCyclesUsedThisSession -= refund
            lastBudgetChangeMs = refundNow
            AppLog.w(
                "AapTransport: quiet stream earned back $refund focus cycle(s) " +
                    "($focusCyclesUsedThisSession/${KeyframeCycleEscalationPolicy.MAX_CYCLES_PER_SESSION} " +
                    "used, $focusCyclesSpentThisSession/${KeyframeCycleEscalationPolicy.MAX_CYCLES_PER_DRIVE} " +
                    "spent this drive)"
            )
            // A refund granted while the clock is armed lands in a session whose check chain has
            // ended: escalateIfStillUnrepaired() stops re-arming once the budget is spent, and
            // the armed clock makes this call return before arming a new one. Without its own
            // check the refunded cycle is unspendable until a keyframe happens to arrive - the
            // very wait it exists to cut short.
            if (unrepairedSinceMs != 0L) {
                sendHandler?.let { handler ->
                    handler.removeCallbacks(unrepairedCheckRunnable)
                    handler.postDelayed(
                        unrepairedCheckRunnable,
                        KeyframeCycleEscalationPolicy.ESCALATE_AFTER_UNREPAIRED_MS
                    )
                }
            }
        }

        // Stamped before the returns below, and deliberately also when this call goes on to arm
        // nothing: a stream that is still losing frames is exactly the case where the clock is
        // already running, and that is the case the stamp exists to let the escalation see.
        if (wireCorruption) lastWireCorruptionMs = SystemClock.elapsedRealtime()

        if (!escalatable || unrepairedSinceMs != 0L) return
        // Stamped only once the check is actually armed. Setting it without a handler to run the
        // check on would latch the clock with nothing able to clear it but a keyframe, and every
        // later drop would return early on it - the stuck-latch failure this design exists to avoid.
        val handler = sendHandler ?: return
        unrepairedSinceMs = SystemClock.elapsedRealtime()
        quietHoldReports = 0
        quietHoldLastLogMs = 0L
        quietHoldSuppressed = 0
        handler.removeCallbacks(unrepairedCheckRunnable)
        handler.postDelayed(
            unrepairedCheckRunnable,
            KeyframeCycleEscalationPolicy.ESCALATE_AFTER_UNREPAIRED_MS
        )
    }

    /**
     * The picture has been broken for [KeyframeCycleEscalationPolicy.ESCALATE_AFTER_UNREPAIRED_MS]
     * and no keyframe has arrived to repair it. Spend a cycle if the budget allows and the wire has
     * settled - a cycle spent while frames are still arriving broken buys a keyframe that arrives
     * broken too, and stamps the cooldown that then holds off the one that would have worked.
     */
    @Synchronized
    private fun escalateIfStillUnrepaired() {
        val since = unrepairedSinceMs
        if (since == 0L) return

        val now = SystemClock.elapsedRealtime()
        val spent = "$focusCyclesUsedThisSession/${KeyframeCycleEscalationPolicy.MAX_CYCLES_PER_SESSION}"

        val action = KeyframeCycleEscalationPolicy.decide(
            now, since, focusCyclesUsedThisSession, lastFocusCycleMs, lastWireCorruptionMs
        )
        when (action) {
            KeyframeCycleEscalationPolicy.Action.NUDGE -> AppLog.w(
                "AapTransport: picture unrepaired for ${now - since}ms, no cycle available now " +
                    "($spent spent) - waiting for the phone's own keyframe"
            )

            KeyframeCycleEscalationPolicy.Action.WAIT_FOR_QUIET -> {
                if (AuditReportPolicy.shouldReport(quietHoldReports, quietHoldLastLogMs, now)) {
                    val suppressed = quietHoldSuppressed
                    quietHoldSuppressed = 0
                    quietHoldReports++
                    quietHoldLastLogMs = now
                    val suffix =
                        if (suppressed > 0) " (and $suppressed more checks since the last report)" else ""
                    AppLog.w(
                        "AapTransport: picture unrepaired for ${now - since}ms but the stream is " +
                            "still losing frames (last ${now - lastWireCorruptionMs}ms ago) - " +
                            "holding the cycle until it settles ($spent spent)$suffix"
                    )
                } else {
                    quietHoldSuppressed++
                }
            }

            KeyframeCycleEscalationPolicy.Action.CYCLE_FOCUS -> {
                // Resolved before the claim, not after: a release whose regain can never be posted
                // is the one outcome worse than not cycling at all, and it would strand the lever.
                val handler = sendHandler ?: return
                if (!beginFocusCycle()) {
                    // The other escalation holds the lever. Its release will bring the keyframe this
                    // one wanted, so leave the clock running and let that keyframe clear it; spending
                    // the budget on a cycle we are not going to send would lose it for nothing.
                    AppLog.w("AapTransport: picture unrepaired for ${now - since}ms - a focus cycle is already in flight, waiting for it")
                    // Look again once that cycle has had its regain and the keyframe it brings has
                    // had time to land. Returning without re-arming would leave unrepairedSinceMs set
                    // with nothing pending to clear it but the phone's own keyframe a GOP away, and
                    // triggerFocusCycleRecovery() returns early on that latch - so every later drop
                    // would be ignored too. If the other cycle worked, the keyframe has already
                    // zeroed the clock and this check returns at its first line.
                    handler.removeCallbacks(unrepairedCheckRunnable)
                    handler.postDelayed(
                        unrepairedCheckRunnable,
                        KeyframeCycleEscalationPolicy.ESCALATE_AFTER_UNREPAIRED_MS
                    )
                    return
                }
                focusCyclesUsedThisSession++
                focusCyclesSpentThisSession++
                lastFocusCycleMs = now
                lastBudgetChangeMs = now
                AppLog.w(
                    "AapTransport: picture unrepaired for ${now - since}ms - cycling video focus " +
                        "($focusCyclesUsedThisSession/${KeyframeCycleEscalationPolicy.MAX_CYCLES_PER_SESSION})"
                )
                sendKeyframeCycleRelease()
                // One shared regain runnable, replaced rather than tracked per cycle. Sound because
                // CYCLE_COOLDOWN_MS keeps two cycles sixty seconds apart against a 400ms regain gap,
                // so two can never be in flight together - see that constant before shortening it.
                handler.removeCallbacks(focusCycleGainRunnable)
                handler.postDelayed(focusCycleGainRunnable, WarmRelaunchKeyframePolicy.FOCUS_CYCLE_GAP_MS)
            }
        }

        // Look again after the cooldown while the picture is still broken and the budget still has
        // something in it. Without this, a cycle the cooldown refused - or one that fired and did not
        // work - would be the end of it for the session, because a drop arriving while the clock is
        // already running deliberately does not re-arm anything. Once the budget is gone nothing is
        // re-armed and the line above has said so.
        if (focusCyclesUsedThisSession < KeyframeCycleEscalationPolicy.MAX_CYCLES_PER_SESSION) {
            // A refused cycle and a held one clear on different clocks. The budget and the cooldown
            // are minute-scale, but a wire that has gone quiet does so in a couple of seconds, and
            // looking again in sixty would hand back everything holding the cycle was meant to save.
            val retryIn = if (action == KeyframeCycleEscalationPolicy.Action.WAIT_FOR_QUIET) {
                KeyframeCycleEscalationPolicy.ESCALATE_AFTER_UNREPAIRED_MS
            } else {
                KeyframeCycleEscalationPolicy.CYCLE_COOLDOWN_MS
            }
            sendHandler?.removeCallbacks(unrepairedCheckRunnable)
            sendHandler?.postDelayed(unrepairedCheckRunnable, retryIn)
        }
    }

    /**
     * A keyframe produced a picture, so whatever was broken is repaired. Stops the clock and
     * disarms the escalation.
     *
     * The signal is the decoder's output, not its input: an access unit that lost a fragment in the
     * middle still scans as a keyframe and is fed like one, and cancelling the escalation on that
     * left a sustained-loss stream with nothing able to ask for a keyframe it could actually decode.
     *
     * Runs on the decoder's output thread. Everything it touches is this object's own state and it
     * never waits on the decoder, which is what keeps it clear of [VideoDecoder.stop] - that holds
     * the decoder's monitor while joining the very thread this runs on.
     */
    @Synchronized
    private fun onKeyframeRepairedPicture() {
        if (unrepairedSinceMs == 0L) return
        unrepairedSinceMs = 0L
        sendHandler?.removeCallbacks(unrepairedCheckRunnable)
    }

    private val decoderErrorCallback: (String) -> Unit = {
        if (!closing) triggerFocusCycleRecovery(escalatable = true, wireCorruption = false)
    }
    private val keyframeRecoveryCallback: () -> Unit = {
        if (!closing) triggerFocusCycleRecovery(escalatable = true, wireCorruption = false)
    }
    // The auxiliary decoder's own asks. They cycle focus on its channel only, inside its budget.
    private val auxDecoderErrorCallback: (String) -> Unit = {
        if (!closing) requestAuxKeyframe("the auxiliary decoder was rebuilt")
    }
    private val auxKeyframeRecoveryCallback: () -> Unit = {
        if (!closing) requestAuxKeyframe("the auxiliary decoder waits for one")
    }
    private val auxFrameDroppedCallback: () -> Unit = {
        if (!closing) {
            requestAuxKeyframe("the auxiliary decoder dropped a frame", SecondaryVideoFocusPolicy.AUX_DROP_CYCLE_MIN_INTERVAL_MS)
        }
    }
    private val keyframeObservedCallback: () -> Unit = {
        if (!closing) onKeyframeRepairedPicture()
    }

    init {
        // Nothing is wired when the microphone is the phone's, so AudioRecord is never constructed
        // and a Bluetooth intercom keeps the physical microphone.
        if (!MicrophonePolicy.shouldCapture(settings.useHeadUnitMicrophone, micRecorder.isAvailable)) {
            AppLog.i("AapTransport: not taking the microphone (setting " +
                "useHeadUnitMicrophone=${settings.useHeadUnitMicrophone}, " +
                "available=${micRecorder.isAvailable})")
        }
        // Asked lazily: the session is still connecting here, so the endpoint that decides
        // isLoopbackSession is not readable yet.
        aapAudio = AapAudio(audioDecoder, audioManager, settings,
            isLoopbackSession = { App.provide(context).commManager.isLoopbackSession },
            onSystemAudioFocusLost = { sendUnsolicitedAudioFocusLoss() },
            onAudioDropout = scanStallWatch::noteDropout)
        // A corrupt access unit is the one fault the phone cannot heal for us inside a GOP, and
        // hasRenderedThisSession is the gate that keeps this clear of the warm-up window
        // [WarmRelaunchKeyframePolicy] owns - the same gate VideoDecoder.notifyFrameDropped uses.
        aapVideo = AapVideo(videoDecoder, settings) {
            triggerFocusCycleRecovery(
                escalatable = videoDecoder.hasRenderedThisSession,
                wireCorruption = true,
            )
        }
        aapAudio.bindPresentationController(presentationController)
        videoLane = VideoLane(Channel.ID_VID, aapVideo, AapThreadNames.VIDEO, ::currentMediaSession, ::sendMediaAck)

        // A rebuilt codec resumes on a P-frame and can render nothing until an IDR arrives, which
        // the phone sends on its own ~69s cadence and which nothing in AAP can request. So this is
        // the moment the picture is most certainly broken, and it used to be the moment the only
        // lever that can repair it was switched off: the old wiring abandoned the escalation clock
        // and armed nothing, so a decoder restarting every ten seconds could never reach a cycle.
        synchronized(videoDecoder) {
            videoDecoder.onDecoderError = decoderErrorCallback
            videoDecoder.onKeyframeStarved = keyframeRecoveryCallback
            videoDecoder.onFrameDropped = keyframeRecoveryCallback
            videoDecoder.onKeyframeObserved = keyframeObservedCallback
        }
    }


    /**
     * Send one already-built, unfragmented message: preserve channel/flags in the cleartext
     * four-byte envelope and encrypt [type][service payload]. The pre-encryption length is not
     * the wire length; rewrite it with TLS output bytes, excluding the envelope. This routine
     * does not split messages or add FIRST's optional total-length field.
     */
    private fun sendEncryptedMessage(data: ByteArray, length: Int): AapTlsWriter.Result {
        val result = tlsWriter.send(data, length)
        if (result == AapTlsWriter.Result.FAILED) {
            AppLog.w("AapTransport: encrypted write failed or incomplete")
            // An incomplete TLS record retires the whole byte stream, regardless of channel.
            quit()
        }
        return result
    }

    internal fun pauseForSleep() {
        AppLog.i("AapTransport: Pausing media/audio/mic and hardware video decoder for sleep")
        aapAudio.pauseAllAudio()
        closeMicSession()
        videoDecoder.stop(DecoderStopPolicy.REASON_SCREEN_OFF_SLEEP)
    }

    internal fun stop(reason: Control.ByeByeReason = Control.ByeByeReason.USER_SELECTION) {
        if (closing) return
        AppLog.i("AapTransport stopping and sending byebye ($reason)")
        val byebye = Control.ByeByeRequest.newBuilder()
            .setReason(reason)
            .build()
        val msg =
            AapMessage(Channel.ID_CTR, Control.ControlMsgType.MESSAGE_BYEBYE_REQUEST_VALUE, byebye)
        try {
            val handler = sendHandler
            // The current write keeps its TLS order; ByeBye goes ahead of queued media ACKs.
            // The deadline still bounds shutdown when that in-flight write cannot finish.
            val delivery = FinalMessageDelivery.send(
                onWriterThread = Thread.currentThread() === sendThread,
                enqueueFirst = { handler?.postAtFrontOfQueue(it) == true },
                write = { sendEncryptedMessage(msg.data, msg.size) != AapTlsWriter.Result.FAILED },
            )
            AppLog.i("AapTransport: ByeBye write $delivery")
        } finally {
            quit()
        }
    }

    /** Keep capture teardown separate from transport worker retirement. */
    private fun retireMicrophone() {
        micSessions.close(shutdown = true)
    }

    private fun resetMicrophone() {
        // Capture sessions begin at MicrophoneRequest, independently of the link handshake.
    }

    /** Observations belong to the new link and are reset before workers can report traffic. */
    private fun resetSessionObservations() {
        lastMessageReceivedMs = 0L
        linkGapMonitor.reset()
        videoGapMonitor.reset()
        audioGapMonitor.reset()
        synchronized(startedAudioChannels) { startedAudioChannels.clear(); audioTimingActive = false }
        nextReadTimingMs = 0L
        nextSendTimingMs = 0L
        uplinkStallMonitor.reset()
        inboundRateMonitor.reset()
        bluetoothLinkMonitor.onSessionStart()
    }

    /** One line per session: how long each series was silent when the session ended. */
    private fun logQuietBeforeEnd() {
        val now = SystemClock.elapsedRealtime()
        val link = linkGapMonitor.quietMs(now) ?: return
        val video = videoGapMonitor.quietMs(now)?.let { "${it}ms" } ?: "none"
        val audio = audioGapMonitor.quietMs(now)?.let { "${it}ms" } ?: "none"
        // Audio counts from its last message or its first sink start, whichever came later.
        AppLog.i("AapTransport: quiet before end: link=${link}ms video=$video audio=$audio")
    }

    internal fun quit(clean: Boolean = false) {
        tlsWriter.retire()
        val (cb, awaitHandshake, cleanEnd) = synchronized(lifecycleLock) {
            if (closing) return
            closing = true
            pendingVideoFocus = null
            presentationSession.retire()
            retiringWorkers = listOfNotNull(pollThread, sendThread, videoLane.thread, auxVideoLane?.thread)
            aapRead?.stop()
            val callback = onQuit
            onQuit = null
            Triple(callback, handshakeStarted, synchronized(quitLock) { clean || peerRequestedClose })
        }
        try {
            AppLog.i("AapTransport quitting (clean=$cleanEnd)")
            cleanupStep("quiet time") { logQuietBeforeEnd() }
            // Notify promptly; CommManager keeps this owner until awaitTermination completes.
            cleanupStep("notify") { cb?.invoke(cleanEnd) }
            cleanupStep("sensors") { sensorSubscriptions.stopAll() }
            cleanupStep("Bluetooth") { bluetoothControl.shutdown() }
            sendHandler?.removeCallbacks(mediaStatisticsTick)
            cleanupStep("presentation timing") { presentationController.close() }
            cleanupStep("microphone") { retireMicrophone() }
            sendHandler?.removeCallbacks(focusCycleGainRunnable)
            sendHandler?.removeCallbacks(unrepairedCheckRunnable)
            sendHandler?.removeCallbacks(keepaliveRunnable)
            sendHandler?.removeCallbacks(auxCycleGainRunnable)
            pollThread?.quit()
            sendThread?.quit()
            videoLane.quit()
            auxVideoLane?.quit()
            // Unblock in-flight handshake/read/write before waiting. stop() already allowed
            // the ByeBye send its grace period; natural EOF has nothing left to send.
            cleanupStep("connection") { connection?.disconnect() }
            if (awaitHandshake) awaitUninterruptibly { handshakeFinished.await() }
            for (worker in retiringWorkers) {
                if (Thread.currentThread() !== worker) awaitUninterruptibly { worker.join() }
            }
            cleanupStep("audio") { aapAudio.releaseAllFocus() }
            cleanupStep("focus cycle") { endFocusCycle() }
            synchronized(videoDecoder) {
                if (videoDecoder.onDecoderError === decoderErrorCallback) videoDecoder.onDecoderError = null
                if (videoDecoder.onKeyframeStarved === keyframeRecoveryCallback) videoDecoder.onKeyframeStarved = null
                if (videoDecoder.onFrameDropped === keyframeRecoveryCallback) videoDecoder.onFrameDropped = null
                if (videoDecoder.onKeyframeObserved === keyframeObservedCallback) videoDecoder.onKeyframeObserved = null
            }
            auxDecoderWired?.let { auxDecoder ->
                synchronized(auxDecoder) {
                    if (auxDecoder.onDecoderError === auxDecoderErrorCallback) auxDecoder.onDecoderError = null
                    if (auxDecoder.onKeyframeStarved === auxKeyframeRecoveryCallback) auxDecoder.onKeyframeStarved = null
                    if (auxDecoder.onFrameDropped === auxFrameDroppedCallback) auxDecoder.onFrameDropped = null
                }
            }
            auxDecoderWired = null
            cleanupStep("video") { videoLane.release() }
            cleanupStep("aux video") { auxVideoLane?.release() }
            cleanupStep("second screen") { SecondScreenHub.close() }
            auxVideoLane = null
            aapRead = null
            cleanupStep("TLS") { ssl.release() }
            pollHandler = null
            sendHandler = null
            pollThread = null
            sendThread = null
        } finally {
            terminated.countDown()
        }
    }

    private inline fun cleanupStep(name: String, action: () -> Unit) {
        try { action() } catch (e: Exception) { AppLog.e("AapTransport cleanup $name failed", e) }
    }

    /** Never called by a transport worker: CommManager waits on its separate cleanup job. */
    internal fun awaitTermination() {
        awaitUninterruptibly { terminated.await() }
        // quit may have run inside Poll's read/dispatch stack. Its body finishing does not
        // mean that stack has unwound; retain and join that worker here, from manager cleanup.
        for (worker in retiringWorkers) {
            check(Thread.currentThread() !== worker) { "A transport worker cannot await itself" }
            awaitUninterruptibly { worker.join() }
        }
    }

    private inline fun awaitUninterruptibly(wait: () -> Unit) {
        var interrupted = false
        try {
            while (true) {
                try { wait(); return } catch (_: InterruptedException) { interrupted = true }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    internal fun recordAnnouncedVideoCodec(codec: VideoDecoder.CodecType) {
        aapVideo.recordAnnouncedCodec(codec)
    }

    /** Validate and start runtime ownership before publishing work that can promote pre-Start
     * output. Decoder reset and geometry changes stay ordered with DATA, off the receive thread. */
    internal fun beginVideoSession(session: GalMediaSessions.Session): Boolean =
        beginVideoSession(Channel.ID_VID, session)

    /** Each display starts on its own lane; only the main display selects the announced geometry. */
    internal fun beginVideoSession(channel: Int, session: GalMediaSessions.Session): Boolean {
        val format = (session.format as? GalMediaFormat.Video)?.value ?: return false
        val dimensions = com.andrerinas.openheadunit.utils.VideoFallbackPolicy.sizeOf(format.codecResolution)
        val fps = when (format.frameRate) {
            Control.Service.MediaSinkService.VideoConfiguration.VideoFrameRateType._30 -> 30
            Control.Service.MediaSinkService.VideoConfiguration.VideoFrameRateType._60 -> 60
            else -> return false
        }
        val lane = videoLaneFor(channel)?.takeIf { it.isStarted } ?: return false
        // The worker may run before post returns. Its captured pre-Start bridge must acquire
        // an epoch from an already-active generation, not permanently adopt epoch zero.
        startMediaRuntime(channel, session)
        return lane.post {
            if (!closing && mediaSessions.current(channel)?.generation == session.generation) {
                try {
                    if (channel == Channel.ID_VID) {
                        com.andrerinas.openheadunit.utils.HeadUnitScreenConfig.selectAnnouncedVideo(
                            session.configurationIndex, format)
                    }
                    lane.video.beginSession(session)
                    if (!lane.video.selectFormat(dimensions.first, dimensions.second, fps, session.configurationIndex)) quit()
                } catch (e: Exception) {
                    AppLog.e("Unable to start selected GAL video format", e)
                    quit()
                }
            }
        }
    }

    private fun videoLaneFor(channel: Int): VideoLane? = when (channel) {
        Channel.ID_VID -> videoLane
        Channel.ID_VID2 -> auxLane()
        else -> null
    }

    private fun currentMediaSession(channel: Int): GalMediaSessions.Session? = mediaSessions.current(channel)

    /** The auxiliary sink's announced codec, for the lane that is built after discovery. */
    @Volatile private var auxAnnouncedCodec: VideoDecoder.CodecType? = null

    internal fun recordAnnouncedAuxVideoCodec(codec: VideoDecoder.CodecType) {
        auxAnnouncedCodec = codec
    }

    @Volatile private var lastAuxCycleMs = 0L
    @Volatile private var auxCycleStopExpected = false

    /** Per session, because a transport is built for each connection. */
    @Volatile private var auxSinkConfigured = false

    internal fun noteAuxSinkConfigured() { auxSinkConfigured = true }

    private val auxCycleGainRunnable = Runnable {
        send(VideoFocusEvent(gain = true, unsolicited = true, channel = Channel.ID_VID2))
    }

    /**
     * A keyframe for the second display, by a focus cycle on its own channel only. It has its own
     * budget, so it touches nothing the driver is watching.
     */
    @Synchronized
    internal fun requestAuxKeyframe(
        reason: String,
        minIntervalMs: Long = SecondaryVideoFocusPolicy.AUX_CYCLE_MIN_INTERVAL_MS,
    ) {
        if (auxVideoLane == null) return
        val handler = sendHandler ?: return
        val now = SystemClock.elapsedRealtime()
        val configured = auxSinkConfigured
        if (!SecondaryVideoFocusPolicy.mayCycleAux(now, lastAuxCycleMs, configured, minIntervalMs)) {
            if (!configured) AppLog.i("AapTransport: no auxiliary keyframe cycle before its setup ()")
            return
        }
        lastAuxCycleMs = now
        AppLog.i("AapTransport: cycling the auxiliary display's video focus for a keyframe ($reason)")
        auxCycleStopExpected = true
        send(VideoFocusEvent(gain = false, unsolicited = false, channel = Channel.ID_VID2))
        handler.removeCallbacks(auxCycleGainRunnable)
        handler.postDelayed(auxCycleGainRunnable, SecondaryVideoFocusPolicy.AUX_CYCLE_GAP_MS)
    }

    /** Whether the auxiliary sink stop just received was the one [requestAuxKeyframe] asked for. */
    internal fun consumeAuxCycleStop(): Boolean {
        val expected = auxCycleStopExpected
        auxCycleStopExpected = false
        return expected
    }

    /**
     * Hands a video-channel message to its lane, and answers whether it was picture. False means
     * control traffic on the video channel, which the caller handles.
     */
    internal fun dispatchVideo(message: AapMessage): Boolean =
        if (message.channel == Channel.ID_VID2) {
            auxLane()?.dispatch(message) ?: false
        } else {
            videoLane.dispatch(message)
        }

    /**
     * The auxiliary lane, created on demand where one was advertised. Null means a channel we never
     * offered or a closing transport, and the message is ignored so the main session never pays.
     */
    private fun auxLane(): VideoLane? {
        auxVideoLane?.let { return it }
        // Only a connection whose discovery offered the second sink opens its lane.
        if (mediaSessions.codec(Channel.ID_VID2) == null) return null
        if (closing) return null
        val output = SecondScreenHub.announced ?: return null
        // Opened here because only this session's service discovery says which output to open.
        // Only the RTP push's own timed ask may cycle faster than the 5 s floor.
        val askFloorMs = if (output == SecondScreenOutputPolicy.Output.RTP_PUSH) {
            SecondaryVideoFocusPolicy.refreshCycleMinIntervalMs(settings.auxRtpRefreshMs)
        } else SecondaryVideoFocusPolicy.AUX_CYCLE_MIN_INTERVAL_MS
        SecondScreenHub.open(context, settings) { requestAuxKeyframe("the second screen asked for one", askFloorMs) }
        // Recovery cycles focus on this channel alone, so the main picture never pays for it.
        val onCorrupted = { requestAuxKeyframe("a corrupt frame") }
        // A forwarding output gets the stream as it arrives and no decoder is built for it.
        val video = if (SecondScreenOutputPolicy.decodesOnHeadUnit(output)) {
            val auxDecoder = App.provide(context).requireAuxVideoDecoder()
            synchronized(auxDecoder) {
                auxDecoder.onDecoderError = auxDecoderErrorCallback
                auxDecoder.onKeyframeStarved = auxKeyframeRecoveryCallback
                auxDecoder.onFrameDropped = auxFrameDroppedCallback
            }
            auxDecoderWired = auxDecoder
            AapVideo(auxDecoder, settings, onFrameCorrupted = onCorrupted)
        } else {
            AapVideo(null, settings, onAccessUnit = { buf, off, len -> SecondScreenHub.encoded()?.onAccessUnit(buf, off, len) },
                onFrameCorrupted = onCorrupted)
        }
        // The aux sink is announced as H.264 only, so the main picture's codec does not apply.
        auxAnnouncedCodec?.let(video::recordAnnouncedCodec)
        val lane = VideoLane(
            Channel.ID_VID2, video, AapThreadNames.VIDEO_AUX, ::currentMediaSession, ::sendMediaAck,
        )
        val opened = synchronized(lifecycleLock) {
            // quit snapshots the workers under this lock, so a lane started here is always joined.
            if (closing) return@synchronized false
            auxVideoLane?.let { return it }
            lane.start()
            auxVideoLane = lane
            true
        }
        if (!opened) {
            // quit may have closed the hub before the open above; this close leaves nothing open.
            SecondScreenHub.close()
            return null
        }
        AppLog.i("AapTransport: the auxiliary display's video lane is open")
        return lane
    }

    /** Video messages handed over and not yet processed. See [TransportDispatchMonitor]. */
    internal fun videoQueueDepth(): Int = videoLane.queueDepth()

    /** Video messages shed for the life of this transport, because the backlog was at its ceiling. */
    internal fun videoShedCount(): Long = videoLane.shedCount()

    /** The reader's audit found a run short on [channel]; each lane repairs only its own. */
    internal fun dispatchVideoRunHoled(channel: Int, discardAssembledUnit: Boolean) {
        when (channel) {
            Channel.ID_VID -> videoLane.runHoled(discardAssembledUnit)
            Channel.ID_VID2 -> auxVideoLane?.runHoled(discardAssembledUnit)
        }
    }

    /**
     * Phase 1 of startup: creates the send/poll threads and runs the SSL handshake.
     *
     * Returns `true` on success. On failure the owning manager retires this transport.
     * Must be followed by [startReading] (called after the projection surface is ready)
     * to actually start the message loop.
     */
    internal fun startHandshake(connection: ProjectionConnection, usbIdentity: UsbRecoveryDevice?): Boolean {
        AppLog.i("Start Aap transport handshake for $connection")
        synchronized(lifecycleLock) {
            if (closing || !presentationSession.isActive || handshakeStarted) return false
            handshakeStarted = true
            try {
                this.connection = connection
                wasUserExit = false
                synchronized(quitLock) { peerRequestedClose = false }
                resetSessionObservations()
                resetMicrophone()

                lastAuxCycleMs = 0L
                auxCycleStopExpected = false

                videoLane.start()

                sendThread = HandlerThread(AapThreadNames.SEND, Process.THREAD_PRIORITY_AUDIO)
                sendThread!!.start()
                sendHandler = Handler(sendThread!!.looper, sendHandlerCallback)
                sendHandler?.post { LegacyOptimizer.setHighPriority() }

                pollThread = HandlerThread(AapThreadNames.POLL, Process.THREAD_PRIORITY_AUDIO)
                pollThread!!.start()
                pollHandler = Handler(pollThread!!.looper, pollHandlerCallback)
                pollHandler?.post { LegacyOptimizer.setHighPriority() }

                // No sleep needed here: Handler(thread.looper, ...) already blocks internally until the
                // HandlerThread's Looper is ready (via HandlerThread.getLooper() → wait/notifyAll).
            } catch (e: Exception) {
                handshakeFinished.countDown()
                throw e
            }
        }
        val shook = try {
            !closing && handshake(connection, usbIdentity)
        } finally {
            // quit can run on another thread and must not release shared SSL while this call
            // still uses it. Signal before returning to the manager's failure cleanup.
            handshakeFinished.countDown()
        }
        return shook && !closing
    }

    /** Display updates stop immediately; the protocol reader may still finish a graceful ByeBye. */
    internal fun retirePresentation() = synchronized(lifecycleLock) {
        pendingVideoFocus = null
        presentationSession.retire()
        presentationController.close()
        sendHandler?.removeCallbacks(keepaliveRunnable)
        sendHandler?.removeCallbacks(mediaStatisticsTick)
        aapRead?.retirePresentation()
    }

    /**
     * Phase 2 of startup: creates [AapRead] and posts the first [MSG_POLL] to begin the
     * inbound message loop.
     *
     * Must only be called after [startHandshake] has returned `true` **and** after the
     * projection surface has been set on the [VideoDecoder]. This guarantees that no video
     * frame is ever decoded before a render target exists.
     */
    internal fun startReading() = synchronized(lifecycleLock) {
        if (closing || !presentationSession.isActive || !handshakeStarted || handshakeFinished.count != 0L || aapRead != null) return@synchronized
        AppLog.i("Start Aap transport read loop")
        aapRead = AapRead.Factory.create(
            connection!!,
            this,
            micRecorder,
            aapAudio,
            aapVideo,
            settings,
            context,
            onAaMediaMetadata,
            onAaPlaybackStatus,
            onAaPresentationClosed,
            presentationSession,
            nightOverlayState
        )
        pollHandler?.sendEmptyMessage(MSG_POLL)
        if (tlsWriter.isReady && connection is SocketProjectionConnection) {
            sendHandler?.postDelayed(keepaliveRunnable, KEEPALIVE_INTERVAL_MS)
        }
    }

    private fun handshake(connection: ProjectionConnection, usbIdentity: UsbRecoveryDevice?): Boolean {
        lastHandshakeFailure = HandshakeFailure.OTHER
        // Logical retirement precedes physical disconnect. Do not start another handshake
        // operation merely because the old socket or USB endpoint is still open.
        fun ownerRetired() = closing || !presentationSession.isActive
        fun retired() = ownerRetired() || !connection.isConnected
        try {
            if (retired()) return false
            val isUsb = connection.type == ProjectionConnection.Type.USB
            // Increased delay for AA 16.4+ stability on USB - skip for Sockets
            if (isUsb) {
                SystemClock.sleep(500)
            }

            var ret = -1
            var attempt = 0
            var received = false
            var versionFrameSize = 0
            var openingResponse: AapVersionNegotiation.Result? = null
            // Silence means an unanswered read on a live link, not a failed write, broken
            // framing, or a version budget already exhausted before we could read.
            var peerSentBytes = false
            var waitedForPeer = false
            var transportError = false
            var draining = isUsb
            var drained = 0
            // Keep one reader from the pre-request drain through version retries. Even the
            // initial idle gap can split a stale packet; discarding its prefix loses alignment.
            val frames = HandshakeFrameReader(SystemClock::elapsedRealtime, if (isUsb) 100 else 1,
                skipEncryptedFrames = true) { bytes, length, timeout ->
                if (retired()) return@HandshakeFrameReader -1
                val started = SystemClock.elapsedRealtime()
                val count = connection.recvBlocking(bytes, length, timeout, false)
                if (draining) {
                    if (count > 0) drained += count
                } else {
                    waitedForPeer = true
                    if (count > 0) peerSentBytes = true
                    if (HandshakeMessagePolicy.isReadError(count, SystemClock.elapsedRealtime() - started,
                            timeout, timeoutLooksLikeError = isUsb)) {
                        transportError = true
                    }
                }
                ret = count
                count
            }
            if (isUsb) {
                // Drain old frames until the first idle read, at most 500 ms. Finish any
                // partial stale envelope later only for alignment, not as a reply to our
                // request. Never drain TCP: its bytes belong to the new connection.
                val drainDeadline = SystemClock.elapsedRealtime() + 500
                try {
                    while (!retired() && frames.readFrame(drainDeadline, stopOnIdle = true) != null) {
                        // Complete cleartext frames predate our request; encrypted frames are
                        // skipped inside the reader using the same bounded wire lengths.
                    }
                } catch (e: java.io.IOException) {
                    // Reopening USB may start inside an old frame (the old connection's
                    // host buffer was discarded). No response to our request exists yet,
                    // so discard unframed bytes until idle within the same drain budget.
                    // After VersionRequest, an unknown boundary must still fail closed.
                    AppLog.i("Handshake: Discarding unframed USB data before version request")
                    frames.discardPendingFrame()
                    val discard = ByteArray(Messages.DEF_BUFFER_LENGTH)
                    while (!retired() && drainDeadline - SystemClock.elapsedRealtime() >= 100) {
                        val n = try { connection.recvBlocking(discard, discard.size, 100, false) }
                            catch (_: Exception) { -1 }
                        if (n <= 0) break
                        drained += n
                    }
                }
                frames.skipPendingFrame()
                if (drained > 0) {
                    AppLog.i("Handshake: Read $drained stale USB bytes before version request")
                }
            }
            draining = false
            if (retired()) return false
            val peer = usbIdentity?.let(GalVersionPolicy::usbPeer)
                ?: (connection as? SocketProjectionConnection)?.galVersionPeer()
            val openingPlan = galVersionPolicy.opening(galCompatibilityMode, peer, SystemClock.elapsedRealtime())
            val opening = openingPlan.profile
            val requested = opening.version
            val version = Messages.versionRequest(requested.major, requested.minor)
            AppLog.d("Handshake: Starting version request. TS: ${SystemClock.elapsedRealtime()}")
            // The first two receive windows allow 2 s each; the last uses the remaining
            // budget. Partial frames retain bytes without extending this overall deadline.
            val versionDeadline = SystemClock.elapsedRealtime() + HANDSHAKE_TIMEOUT_MS
            val versionRequests = HandshakeMessagePolicy.versionRequests(isUsb)
            AppLog.i("Handshake: GAL request=$requested${openingPlan.logSuffix}")
            while (attempt < versionRequests && !retired()) {
                val remaining = versionDeadline - SystemClock.elapsedRealtime()
                if (remaining <= 0) break
                attempt++
                ret = connection.sendBlocking(version, version.size, minOf(2000L, remaining).toInt())
                AppLog.d("Handshake: Version request sent. ret: $ret. attempt: $attempt. TS: ${SystemClock.elapsedRealtime()}")
                if (ret != version.size) {
                    AppLog.w("Handshake: Version request send failed (ret=$ret), attempt $attempt")
                    transportError = true
                    lastHandshakeFailure = HandshakeFailure.TRANSPORT_ERROR
                    // A negative USB result does not prove zero delivery. Only retry this
                    // complete VersionRequest if the actual endpoint fits it in one packet:
                    // the peer receives either none or the whole request. Whole duplicates
                    // are already allowed by receive-timeout retries and late-response handling.
                    // Never extend this to TLS records, short positive writes, or unknown/small
                    // endpoints (full-speed bulk endpoints can have an 8-byte packet size).
                    val packetSize = (connection as? AbstractUsbProjectionConnection)?.outMaxPacketSize ?: 0
                    if (ret < 0 && isUsb && !retired() && version.size <= packetSize &&
                        attempt < versionRequests && versionDeadline - SystemClock.elapsedRealtime() > 200) {
                        SystemClock.sleep(200)
                        continue
                    }
                    return false
                }

                AppLog.d("Handshake: Waiting for version response. TS: ${SystemClock.elapsedRealtime()}")
                // Inner loop: drain messages until we see channel=0 type=2 (VERSION_RESPONSE).
                // On first connection the phone may send a proactive message (e.g. a ping or a
                // status) before the version response arrives. Accepting any non-empty read as
                // "version response received" would hand a random payload to the SSL layer and
                // cause a 15 s timeout. Instead, discard unexpected messages and keep reading
                // until the deadline expires.
                // The last request waits out the whole budget: a USB dongle relaying over WiFi can
                // answer after 6 s, and giving up there leaves its answers for the next attempt.
                val recvDeadline = if (attempt < versionRequests) minOf(versionDeadline, SystemClock.elapsedRealtime() + 2000)
                    else versionDeadline
                while (SystemClock.elapsedRealtime() < recvDeadline) {
                    val frame = try {
                        frames.readFrame(recvDeadline)
                    } catch (e: java.io.IOException) {
                        // Known encrypted envelopes were consumed by length. An unknown header
                        // has no safe skip boundary; let recovery reopen the transport.
                        lastHandshakeFailure = HandshakeFailure.TRANSPORT_ERROR
                        throw e
                    } ?: break
                    if (retired()) return false
                    // A blocking read can return its last bytes after its allowance. The
                    // short USB retry windows are soft; the opening stage budget is not.
                    if (SystemClock.elapsedRealtime() >= versionDeadline) break
                    if (HandshakeMessagePolicy.isTerminalResponse(frame)) {
                        AppLog.e("Handshake: peer terminated version negotiation")
                        return false
                    }
                    if (HandshakeMessagePolicy.isLateVersionResponse(frame)) {
                        val negotiated = AapVersionNegotiation.parse(frame, frame.size)
                        if (negotiated != null && GalVersionPolicy.isLegacyRefusal(opening, negotiated)) {
                            if (peer != null) {
                                synchronized(lifecycleLock) {
                                    if (retired()) return false
                                    galVersionPolicy.noteRefusal(peer, SystemClock.elapsedRealtime())
                                }
                                AppLog.i("Handshake: GAL 1.2 available on the next retry of this peer")
                            } else {
                                AppLog.i("Handshake: GAL peer has no usable retry identity; use the compatibility setting")
                            }
                        }
                        if (negotiated == null || !negotiated.accepted || !negotiated.version.wellFormed ||
                            (opening == GalProfile.COMPATIBILITY && negotiated.version < requested)) {
                            AppLog.e("Handshake: rejected VERSION_RESPONSE: " +
                                (negotiated?.let { "${it.major}.${it.minor}, ${it.statusName}" } ?: "malformed body"))
                            return false
                        }
                        openingResponse = negotiated
                        received = true
                        versionFrameSize = frame.size
                        break
                    }
                    // Wrong message — log and keep draining.
                    val ch   = frame[0].toInt() and 0xFF
                    val type = ((frame[4].toInt() and 0xFF) shl 8) or (frame[5].toInt() and 0xFF)
                    AppLog.w("Handshake: Ignoring unexpected message " +
                             "(ch=$ch, type=0x${type.toString(16)}, len=${frame.size}). " +
                             "Waiting for VERSION_RESPONSE.")
                }
                if (received || retired() || SystemClock.elapsedRealtime() >= versionDeadline) break
                AppLog.w("Handshake: No VERSION_RESPONSE within ${if (attempt < versionRequests) "2s" else "the handshake budget"} (attempt $attempt), ret=$ret")
                if (attempt < versionRequests) SystemClock.sleep(200)
            }

            if (!received) {
                AppLog.e("Handshake: Version request/response failed after $attempt attempt(s). last ret: $ret")
                lastHandshakeFailure = HandshakeMessagePolicy.versionFailure(peerSentBytes, transportError)
                if (lastHandshakeFailure == HandshakeFailure.PEER_SILENT && (!waitedForPeer || retired())) {
                    lastHandshakeFailure = HandshakeFailure.OTHER
                }
                if (lastHandshakeFailure == HandshakeFailure.PEER_SILENT) {
                    AppLog.e("Handshake: no peer bytes arrived before the opening version deadline")
                }
                return false
            }
            val openingReply = checkNotNull(openingResponse)
            val selected = GalVersionPolicy.select(opening, openingReply.version)
            if (retired()) return false
            val session = if (selected == opening) GalSessionProfile(opening, openingReply) else {
                // The phone keeps the last request before TLS, so a lower profile is requested
                // again on this connection rather than inferred from the opening reply.
                val final = GalFinalVersionRequest(frames, SystemClock::elapsedRealtime, { bytes, timeout ->
                    if (retired()) throw java.io.IOException("GAL final request retired")
                    connection.sendBlocking(bytes, bytes.size, timeout).also { ret = it }
                }, { AppLog.i("Handshake: $it") })
                // A recovered opening write error says nothing about this exchange.
                transportError = false
                try {
                    val finalDeadline = SystemClock.elapsedRealtime() + HANDSHAKE_TIMEOUT_MS
                    final.request(selected, finalDeadline, possibleOpeningReplies = attempt - 1)
                        .also { versionFrameSize = final.responseSize }
                } catch (e: java.io.IOException) {
                    if (ownerRetired()) return false
                    AppLog.e("Handshake: ${e.message}")
                    lastHandshakeFailure = HandshakeMessagePolicy.versionFailure(peerSentBytes,
                        transportError || final.transportFailed)
                    return false
                }
            }
            if (retired()) return false
            val contract = GalConnectionContract.resolve(session, displaySettings)
            galContract = contract
            // Legacy profiles cannot request timing controls later. Do not install
            // per-frame platform feedback callbacks for their ordinary video path.
            aapVideo.bindPresentationController(
                if (contract.media.optionsFor(Channel.ID_VID).embedded) presentationController else null)
            AppLog.i("Handshake: GAL opening request=$requested, peer=${openingReply.version}; " +
                "active profile=${session.requestedVersion}, final peer=${session.finalResponse.version}, " +
                "status=${session.finalResponse.statusName}")
            AppLog.i("Handshake: Version response recv ret: %d", versionFrameSize)

            AppLog.d("Handshake: Starting SSL handshake via performHandshake(). TS: ${SystemClock.elapsedRealtime()}")
            if (retired()) return false
            lastHandshakeFailure = HandshakeFailure.SSL
            if (!ssl.performHandshake(connection)) {
                AppLog.e("Handshake: SSL performHandshake failed.")
                return false
            }

            ssl.postHandshakeReset()
            (ssl as? AapSslContext)?.onPeerClose = ::notePeerClose
            ssl.setControlRecordListener {
                sendHandler?.post {
                    val sent = tlsWriter.flushControl()
                    if (!sent) quit()
                }
            }
            AppLog.d("Handshake: SSL buffers reset after handshake.")

            AppLog.d("Handshake: SSL handshake complete. TS: ${SystemClock.elapsedRealtime()}")
            // Status = OK
            val status = Messages.statusOk
            if (retired()) return false
            ret = connection.sendBlocking(status, status.size, 2000)
            AppLog.d("Handshake: Status OK sent. ret: $ret. TS: ${SystemClock.elapsedRealtime()}")
            if (ret != status.size || !tlsWriter.activate()) {
                AppLog.e("Handshake: AuthComplete write incomplete or transport retired: $ret")
                return false
            }

            AppLog.i("Handshake: Status OK sent: %d", ret)
            AppLog.d("Handshake: Handshake successful. TS: ${SystemClock.elapsedRealtime()}")

            lastHandshakeFailure = HandshakeFailure.NONE
            return true
        } catch (e: Exception) {
            AppLog.e("Handshake failed with exception", e)
            return false
        }
    }

    fun send(keyCode: Int, isPress: Boolean) {
        val aapKeyCode = KeyCode.convert(keyCode)

        if (keyCode == KeyCode.KEY_NIGHT_MODE) {
            val intent = Intent(AapService.ACTION_REQUEST_NIGHT_MODE_UPDATE)
            intent.setPackage(context.packageName)
            context.sendBroadcast(intent)
            return
        }

        if (aapKeyCode == KeyEvent.KEYCODE_UNKNOWN) {
            AppLog.i("Unknown: $keyCode")
            return
        }

        val ts = SystemClock.elapsedRealtime()
        if (aapKeyCode == KeyEvent.KEYCODE_SOFT_LEFT || aapKeyCode == KeyEvent.KEYCODE_SOFT_RIGHT) {
            if (isPress) {
                val delta = if (aapKeyCode == KeyEvent.KEYCODE_SOFT_LEFT) -1 else 1
                send(ScrollWheelEvent(ts, delta))
            }
            return
        }

        send(KeyCodeEvent(ts, aapKeyCode, isPress))
    }

    fun send(sensor: SensorEvent): Boolean {
        val handler = sendHandler
        if (isAlive && tlsWriter.isReady && handler != null) {
            val queued = sensorSubscriptions.enqueue(sensor.sensorType, sensor)
            if (queued != null) {
                if (!queued.schedule) return true
                // Keep the newest value while paced, including a final GPS fix with no
                // later callback to wake it. Unsubscribe invalidates the delivery ticket.
                val posted = handler.post(object : Runnable {
                    override fun run() {
                        if (closing) return
                        val delivery = sensorSubscriptions.take(queued.ticket, System.nanoTime())
                        if (delivery.waitNs > 0) {
                            if (!handler.postDelayed(this, 1 + (delivery.waitNs - 1) / 1_000_000)) {
                                sensorSubscriptions.cancelQueued(queued.ticket)
                            }
                        } else delivery.value?.let { sendEncryptedMessage(it.data, it.size) }
                    }
                })
                if (!posted) sensorSubscriptions.cancelQueued(queued.ticket)
                return posted
            }
        }
        noteDroppedSensorEvent(sensor.sensorType)
        return false
    }

    /**
     * A dropped sensor event is worth knowing about once, not once per event. LOCATION resends on
     * a timer for the whole session, so logging every drop would bury everything else in a log a
     * reporter attaches to an issue. Report the first drop of a type straight away, then a running
     * count at most every [SENSOR_DROP_LOG_INTERVAL_MS] for as long as it keeps happening.
     */
    @Synchronized
    private fun noteDroppedSensorEvent(sensorType: Int) {
        val previous = droppedSensorEvents[sensorType] ?: 0
        droppedSensorEvents[sensorType] = previous + 1

        val now = SystemClock.elapsedRealtime()
        if (previous > 0 && now - lastSensorDropLogMs < SENSOR_DROP_LOG_INTERVAL_MS) {
            return
        }
        lastSensorDropLogMs = now
        AppLog.i("AapTransport: dropping sensor events, isAlive=$isAlive startedSensors=${sensorSubscriptions.activeTypes()} droppedByType=$droppedSensorEvents")
    }

    internal fun sendSensorResponse(message: AapMessage): Boolean =
        !closing && tlsWriter.isReady && aapRead != null && enqueueMessage(message)

    /** True means queued. On the writer, null skips a stale message; only a completed TLS write is sent. */
    private inline fun sendIfCurrent(
        crossinline messageIfCurrent: () -> AapMessage?,
        crossinline onComplete: (sent: Boolean) -> Unit = {},
    ): Boolean {
        if (!tlsWriter.isReady) return false
        return sendHandler?.post {
            if (closing || !presentationSession.isActive || !tlsWriter.isReady) return@post
            val message = messageIfCurrent()
            if (message == null) onComplete(false)
            else if (sendEncryptedMessage(message.data, message.size) == AapTlsWriter.Result.SENT) onComplete(true)
        } == true
    }

    fun send(message: AapMessage) {
        // Screen/focus events can arrive while the handshake thread owns the connection. Do not
        // enqueue them for later replay or ask the TLS engine to wrap before AuthComplete.
        if (!tlsWriter.isReady) return
        // Reader startup only permits negotiation; it does not prove a service is ready.
        // Channel 0 (Control) handles handshake, discovery and channel open negotiation.
        if (message.channel != Channel.ID_CTR && aapRead == null) {
            AppLog.w("AapTransport: dropping message on channel ${message.channel} before read loop is active")
            return
        }
        // Every touch, key and scroll from every source (screen, keymap, media session, automation
        // broadcasts) passes here, so this is where a locked unit holds them back.
        if (message.channel == Channel.ID_INP && message.type == Input.MsgType.EVENT_VALUE &&
            !LockedInputPolicy.allows(LockedInputPolicy.engaged, LockedInputPolicy.mediaKeys,
                (message as? KeyCodeEvent)?.keycode)) {
            if (AppLog.LOG_VERBOSE) AppLog.v("AapTransport: unit is locked, input event not sent")
            return
        }
        if (message.channel == Channel.ID_VID && message.type == Media.MsgType.MEDIA_MESSAGE_VIDEO_FOCUS_NOTIFICATION_VALUE) {
            synchronized(lifecycleLock) {
                if (closing || !presentationSession.isActive) return
                if (projectionVideoFocusSuppressed && isVideoFocusGain(message)) return
                if (!videoSetupQueued) {
                    // Keep only the latest state, including loss. Replaying a list of early
                    // gain/loss events could needlessly stop the stream as it first starts.
                    pendingVideoFocus = AapMessage(message.channel, message.flags, message.type,
                        message.dataOffset, message.size, message.data.copyOf(message.size))
                } else {
                    enqueueMessage(message)
                }
            }
            return
        }
        enqueueMessage(message)
    }

    /**
     * Queue Config and the latest early focus in one ordering boundary. Waiting for MediaStart
     * or a decoded frame would be circular: the phone can wait for focus before sending video.
     * This gate is for initial Setup only; a normal media Stop must not close it again.
     */
    internal fun sendVideoSetupResponse(message: AapMessage): Boolean = synchronized(lifecycleLock) {
        if (closing || !presentationSession.isActive || !tlsWriter.isReady || aapRead == null) return false
        if (!enqueueMessage(message)) return false
        videoSetupQueued = true
        val pending = pendingVideoFocus
        pendingVideoFocus = null
        if (pending != null && (!projectionVideoFocusSuppressed || !isVideoFocusGain(pending))) {
            enqueueMessage(pending)
        }
        true
    }

    private fun isVideoFocusGain(message: AapMessage): Boolean =
        message.parse(Media.VideoFocusNotification.newBuilder()).mode == Media.VideoFocusMode.VIDEO_FOCUS_PROJECTED

    private fun enqueueMessage(message: AapMessage): Boolean {
        val handler = sendHandler
        if (handler == null) {
            AppLog.i("Cannot send message, handler is null (quitting?)")
            return false
        } else {
            if (AppLog.LOG_VERBOSE) {
                AppLog.v(message.toString())
            }
            val msg = handler.obtainMessage(MSG_SEND, 0, message.size, message.data)
            return handler.sendMessage(msg)
        }
    }

    internal fun videoDecoderHasSurface(): Boolean = videoDecoder.hasSurface()

    internal fun gainVideoFocus() {
        context.sendBroadcast(ProjectionActivityRequest())
    }

    internal fun sendUnsolicitedAudioFocusLoss() {
        val notification = Control.AudioFocusNotification.newBuilder()
            .setFocusState(Control.AudioFocusNotification.AudioFocusStateType.STATE_LOSS)
            .setUnsolicited(true)
            .build()
        AppLog.i("AapTransport: sending unsolicited AudioFocusNotification: STATE_LOSS")
        send(
            AapMessage(
                Channel.ID_CTR,
                Control.ControlMsgType.MESSAGE_AUDIO_FOCUS_NOTIFICATION_VALUE,
                notification
            )
        )
        onAudioFocusStateChanged?.invoke(false)
    }

    internal fun captureMediaAck(channel: Int): Int? = mediaSessions.ackSession(channel)

    /** Capture the wire ID at receipt; local decode generations do not establish wire credit epochs. */
    internal fun sendMediaAck(channel: Int, sessionId: Int) {
        send(MediaAck(channel, sessionId))
    }

    /**
     * A monotonic microsecond clock, which is the unit every other AAP media producer stamps with.
     *
     * The nanosecond clock is API 17 and the github flavor's minSdk is 16, so the fallback
     * quantises to a millisecond - two orders below a chunk, and still monotonic.
     */
    private fun micTimestampUs(): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1)
            SystemClock.elapsedRealtimeNanos() / 1000L
        else SystemClock.elapsedRealtime() * 1000L

    internal fun onMicAck(ack: Media.Ack) {
        val count = if (ack.receiveTimestampNsCount > 0) ack.receiveTimestampNsCount else ack.ack
        if (!micSessions.acknowledge(ack.sessionId, count)) {
            AppLog.w("AapTransport: ignored microphone ACK session=${ack.sessionId} count=$count")
        }
    }

    companion object {
        private const val MSG_POLL = 1
        private const val MSG_SEND = 2
        private const val KEEPALIVE_INTERVAL_MS = 1_000L
        private const val USB_PROBE_REPLY_MS = 4_000L

        private val galVersionPolicy = GalVersionPolicy()
        // Each version exchange has its own wall-clock budget; retries do not extend it.
        private const val HANDSHAKE_TIMEOUT_MS = 10_000L
        private const val SENSOR_DROP_LOG_INTERVAL_MS = 30_000L
    }
}
