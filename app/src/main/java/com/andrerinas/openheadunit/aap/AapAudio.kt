package com.andrerinas.openheadunit.aap

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.andrerinas.openheadunit.aap.protocol.AudioConfigs
import com.andrerinas.openheadunit.aap.protocol.Channel
import com.andrerinas.openheadunit.aap.protocol.proto.Control
import com.andrerinas.openheadunit.aap.protocol.proto.Media
import com.andrerinas.openheadunit.decoder.audio.AacCodecConfig
import com.andrerinas.openheadunit.decoder.audio.AudioSinkCodec
import com.andrerinas.openheadunit.decoder.audio.AudioDecoder
import com.andrerinas.openheadunit.decoder.audio.AudioDiagnostics
import com.andrerinas.openheadunit.decoder.audio.AudioRoutingPolicy
import com.andrerinas.openheadunit.decoder.audio.AudioSinkSetupPolicy
import com.andrerinas.openheadunit.decoder.audio.AudioStreamCatalog
import com.andrerinas.openheadunit.decoder.audio.PlaybackFocusPolicy
import com.andrerinas.openheadunit.decoder.audio.PlaybackFocusLease
import com.andrerinas.openheadunit.input.MediaKeyReclaimPolicy
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.Settings
import java.util.concurrent.ConcurrentHashMap

internal class AapAudio(
        private val audioDecoder: AudioDecoder,
        private val audioManager: AudioManager,
        private val settings: Settings,
        /** Self Mode. A lambda, not a flag: the session is not connected when this is constructed. */
        private val isLoopbackSession: () -> Boolean = { false },
        /** Notifies the phone when an external source (e.g. car FM radio) takes permanent focus. */
        private val onSystemAudioFocusLost: () -> Unit = {},
        /** HCN firmware with this app as device owner; see HcnKeepAlive. The session keeps the
         *  value read at construction; [needsSessionRestart] reads it again. */
        private val keepAlive: () -> Boolean = { false },
        /** The HCN device setting. Read at construction and by [needsSessionRestart]. */
        private val duckForPrompts: () -> Boolean = { false }) {

    private val sessionKeepAlive = keepAlive()
    internal val sessionConfig = AudioSessionConfig.from(settings, sessionKeepAlive, duckForPrompts())
    private val staticAudioFocus = sessionConfig.staticFocus
    init {
        if (settings.staticAudioFocus && !staticAudioFocus) AppLog.i("AapAudio: static audio focus " +
                "is on but not used: keep-alive needs to hear that another app took focus")
    }
    private val separateAudioStreams = sessionConfig.separateStreams
    // Checked against what this device actually reports, not taken on trust: settings travel
    // between head units, and an id this one does not have would be silence with no message.
    private val mediaAudioStream = AudioStreamCatalog.sanitize(audioManager, sessionConfig.mediaStream)
    private val guidanceAudioStream = AudioStreamCatalog.sanitize(audioManager, sessionConfig.guidanceStream)
    private val systemAudioStream = AudioStreamCatalog.sanitize(audioManager, sessionConfig.systemStream)
    // Car audio usages replace the three streams above for output and focus; see AudioRoutingPolicy.
    // Off, every request below is built exactly as it was before the policy existed.
    private val carAudioUsages = sessionConfig.carAudioUsages
    private val mediaVolumeOffset get() = settings.mediaVolumeOffset
    private val guidanceVolumeOffset get() = settings.guidanceVolumeOffset
    private val systemVolumeOffset get() = settings.systemVolumeOffset
    private val audioLatencyMultiplier get() = settings.audioLatencyMultiplier
    private val useAacAudio = sessionConfig.aac
    // The codec each sink actually carries, from the phone's Media Sink Setup. The setting alone
    // used to decide, and the band cap now announces AAC the setting knows nothing about.
    private val sinkCodecs = ConcurrentHashMap<Int, AudioSinkCodec>()
    private val sinkFormats = ConcurrentHashMap<Int, Media.AudioConfiguration>()
    private val builtFormats = ConcurrentHashMap<Int, Media.AudioConfiguration>()
    private val pendingCsd = ConcurrentHashMap<Int, ByteArray>()
    private val galBufferLimits = ConcurrentHashMap<Int, Long>()
    // Wire PTS stays distinct from AAC decoder-local sample-count PTS through the PCM bank.
    private val sourceTimesUs = LongArray(maxOf(Channel.ID_AUD, Channel.ID_AU1, Channel.ID_AU2) + 1)
    private val hasSourceTime = BooleanArray(sourceTimesUs.size)
    private var presentationController: GalPresentationController? = null
    private val presentationGenerations = LongArray(sourceTimesUs.size) { Long.MIN_VALUE }
    private val presentationNeedsFreshBatch = BooleanArray(sourceTimesUs.size)

    internal fun bindPresentationController(controller: GalPresentationController) {
        presentationController = controller
    }

    internal fun setPresentationGeneration(channel: Int, generation: Long?) {
        if (!Channel.isAudio(channel)) return
        val old = presentationGenerations[channel]
        presentationController?.invalidateAudio(channel, old)
        presentationGenerations[channel] = generation ?: Long.MIN_VALUE
        presentationNeedsFreshBatch[channel] = false
        audioDecoder.getTrack(channel, decoderSession)?.setPresentation(presentationController,
            presentationGenerations[channel])
    }

    private fun revokePresentation() {
        for (channel in Channel.ID_AU1..Channel.ID_AUD) setPresentationGeneration(channel, null)
    }

    /** A local rebuild/sleep does not end the protocol Start. Keep its identity so
     * resumed DATA can bind a replacement output without waiting for another Start. */
    private fun invalidatePresentation() {
        for (channel in Channel.ID_AU1..Channel.ID_AUD) {
            presentationController?.invalidateAudio(channel, presentationGenerations[channel])
            presentationNeedsFreshBatch[channel] = true
        }
    }

    internal fun sourceTimestampUs(channel: Int): Long? =
        if (Channel.isAudio(channel) && hasSourceTime[channel]) sourceTimesUs[channel] else null
    private val defaultCodec = if (useAacAudio) AudioSinkCodec.AAC_LC else AudioSinkCodec.PCM
    private val pcmTiming = mapOf(
        Channel.ID_AUD to AudioTimestampMonitor(),
        Channel.ID_AU1 to AudioTimestampMonitor(),
        Channel.ID_AU2 to AudioTimestampMonitor()
    )
    private val audioQueueCapacity get() = settings.audioQueueCapacity
    private val enableAudioSink = sessionConfig.enabled
    private val attachHwDspEqualizer = sessionConfig.attachHwDspEqualizer
    private val playbackFocusMode = sessionConfig.focusMode

    private var audioFocusRequest: AudioFocusRequest? = null
    private var legacyFocusListener: AudioManager.OnAudioFocusChangeListener? = null
    private var protocolFocusCallback: AudioManager.OnAudioFocusChangeListener? = null
    @Volatile
    private var holdingProtocolFocus = false
    // AudioManager identifies focus by listener, not by AudioFocusRequest object. Each session
    // uses one explicit instance so requests replace its client without sharing another session's.
    private val protocolFocusListener = object : AudioManager.OnAudioFocusChangeListener {
        override fun onAudioFocusChange(change: Int) {
            protocolFocusCallback?.onAudioFocusChange(change)
            if (change == AudioManager.AUDIOFOCUS_LOSS) {
                postExternalAudioFocusLoss(change, fromProtocolListener = true)
            }
        }
    }

    @Volatile
    private var playbackFocusRequest: AudioFocusRequest? = null
    @Volatile
    private var legacyPlaybackFocusListener: AudioManager.OnAudioFocusChangeListener? = null
    private val protocolTransientSelfLossPending = java.util.concurrent.atomic.AtomicBoolean(false)
    private val droppedSuspendedPackets = java.util.concurrent.atomic.AtomicInteger(0)

    // Dynamic-mode playback focus: some phones never send an AudioFocusRequestNotification(GAIN)
    // when media starts (the always-grant handshake makes them assume the head unit always holds
    // focus), so relying on the protocol notification alone leaves the car radio playing alongside
    // AA audio. Instead we hold system audio focus for as long as any AA audio channel is actively
    // playing and release it when the last one stops. Static mode manages focus permanently and is
    // left untouched.
    //
    // Whether we take it at all is PlaybackFocusPolicy's call: on a head unit that is also the
    // phone's Bluetooth A2DP sink, the focus grab makes the sink service AVRCP-pause that same
    // phone, silencing the stream we are playing. AUTO finds that out by trying and watching, and
    // the answer is remembered in settings so the trial happens once per head unit.
    private val playbackLease = PlaybackFocusLease()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val drainPollScheduled = java.util.concurrent.atomic.AtomicBoolean()
    private val drainPoll = object : Runnable {
        override fun run() {
            releaseDrainedPlaybackFocus(SystemClock.elapsedRealtime())
            drainPollScheduled.set(false)
            rescheduleDrainPoll()
        }
    }
    private val openInputPollScheduled = java.util.concurrent.atomic.AtomicBoolean()
    private val openInputPoll = object : Runnable {
        override fun run() {
            releaseDrainedPlaybackFocus(SystemClock.elapsedRealtime())
            openInputPollScheduled.set(false)
            rescheduleDrainPoll()
        }
    }

    private fun rescheduleDrainPoll() {
        val nowMs = SystemClock.elapsedRealtime()
        if (playbackLease.isTransientlySuspended()) return
        if (playbackLease.isHeldForTransientResume(nowMs)) {
            scheduleOpenInputPoll()
            return
        }
        when (PlaybackFocusPolicy.drainPollDelayMs(playbackLease.snapshot(), audioDecoder::mayDrain)) {
            PlaybackFocusPolicy.DRAIN_POLL_MS -> scheduleDrainPoll()
            PlaybackFocusPolicy.OPEN_INPUT_POLL_MS -> scheduleOpenInputPoll()
        }
    }

    private fun scheduleOpenInputPoll() {
        if (openInputPollScheduled.compareAndSet(false, true))
            mainHandler.postDelayed(openInputPoll, PlaybackFocusPolicy.OPEN_INPUT_POLL_MS)
    }

    private fun releaseDrainedPlaybackFocus(nowMs: Long) {
        if (playbackLease.isHeldForTransientResume(nowMs)) return
        for ((channel, activity) in playbackLease.snapshot()) {
            if (audioDecoder.isQuiescent(channel, activity.owner, nowMs) && playbackLease.release(channel, activity)) {
                holdingPlaybackFocus = false
                releasePlaybackFocus()
            }
        }
    }

    private fun scheduleDrainPoll() {
        if (drainPollScheduled.compareAndSet(false, true)) mainHandler.postDelayed(drainPoll, PlaybackFocusPolicy.DRAIN_POLL_MS)
    }

    private val decoderSession: AudioDecoder.PlaybackSession
    init {
        decoderSession = audioDecoder.openSession(AudioDecoder.PlaybackCallbacks(
            activity = { channel, owner -> onAudioPlaybackStarted(channel, owner) },
            registered = { channel, owner -> playbackLease.register(channel, owner)?.let(::postPlaybackRelease) },
            retired = { channel, owner -> playbackLease.retire(channel, owner)?.let(::postPlaybackRelease) },
            canRender = { staticAudioFocus || !enableAudioSink ||
                playbackLease.canRender(SystemClock.elapsedRealtime()) },
            canRenderChannel = { channel -> staticAudioFocus || !enableAudioSink ||
                playbackLease.canRender(
                    SystemClock.elapsedRealtime(),
                    isMediaChannel = channel == Channel.ID_AUD
                ) },
            onSessionClosed = {
                revokePresentation()
                playbackLease.close()
                // Post before the shared output's bounded join; all resources belong to this AapAudio.
                mainHandler.post { releaseAllFocusOnMain() }
            }
        ))
    }
    private val playbackFocusListener = object : AudioManager.OnAudioFocusChangeListener {
        override fun onAudioFocusChange(change: Int) {
            AppLog.i("AapAudio: playback audio focus changed: $change (audioMode=${currentAudioMode()})")
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    // Another app took focus for good: a queued upgrade must not take it back.
                    heldPlaybackGain = 0
                    postExternalAudioFocusLoss(change, fromProtocolListener = false)
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    val causedByOwnProtocol =
                        protocolTransientSelfLossPending.compareAndSet(true, false)
                    if (PlaybackFocusPolicy.shouldSuspendForTransientLoss(
                            staticAudioFocus = staticAudioFocus,
                            holdingPlaybackFocus = holdingPlaybackFocus,
                            causedByOwnProtocolRequest = causedByOwnProtocol,
                        )
                    ) {
                        val nowMs = SystemClock.elapsedRealtime()
                        // Suspend rendering immediately so AudioMixer stops writing into an
                        // output blocked by HFP/ringtone before a single 500 ms write stall.
                        playbackLease.suspendTransient(nowMs)
                        mainHandler.post {
                            if (!playbackLease.isOpen() || !holdingPlaybackFocus || staticAudioFocus) {
                                return@post
                            }
                            playbackLease.suspendTransient(nowMs)
                            audioDecoder.discardBufferedPcm(decoderSession, Channel.ID_AUD)
                            AppLog.i(
                                "AapAudio: playback focus suspended transiently " +
                                    "(holding stack slot during interruption)"
                            )
                        }
                    } else if (causedByOwnProtocol) {
                        AppLog.i(
                            "AapAudio: ignoring self-caused playback transient focus loss " +
                                "(protocol GAIN_TRANSIENT)"
                        )
                    }
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    mainHandler.post {
                        if (!playbackLease.isOpen() || !holdingPlaybackFocus || staticAudioFocus) {
                            return@post
                        }
                        if (playbackLease.isTransientlySuspended()) {
                            audioDecoder.discardBufferedPcm(decoderSession, Channel.ID_AUD)
                            val dropped = droppedSuspendedPackets.getAndSet(0)
                            playbackLease.resumeTransient(
                                SystemClock.elapsedRealtime(),
                                PlaybackFocusPolicy.POST_TRANSIENT_GAIN_HOLD_MS
                            )
                            scheduleOpenInputPoll()
                            val holdMs = PlaybackFocusPolicy.POST_TRANSIENT_GAIN_HOLD_MS
                            AppLog.i(
                                "AapAudio: playback focus regained after transient interruption " +
                                    "(holding ${holdMs}ms for resume, dropped $dropped packets)"
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * Serializes permanent external focus loss onto [mainHandler] alongside focus acquisitions and
     * session teardown. Clearing our held-focus flag here keeps the next explicit Media Start
     * able to re-acquire system focus and prevents the resulting media stop from tripping the
     * self-defeating focus detector.
     */
    private fun postExternalAudioFocusLoss(change: Int, fromProtocolListener: Boolean) {
        mainHandler.post {
            if (!playbackLease.isOpen()) return@post
            val heldFocus = if (fromProtocolListener) holdingProtocolFocus else holdingPlaybackFocus
            if (!PlaybackFocusPolicy.shouldNotifyFocusLoss(
                    focusChange = change,
                    staticAudioFocus = staticAudioFocus,
                    audioSinkEnabled = enableAudioSink,
                    isLoopbackSession = isLoopbackSession(),
                    heldFocus = heldFocus
                )
            ) {
                return@post
            }
            // Permanent AUDIOFOCUS_LOSS evicts the entire focus stack. Clearing both focus clients
            // together deduplicates simultaneous callbacks when protocol and playback focus are
            // both held, while still ignoring our own protocol-GAIN self-eviction via heldFocus.
            holdingProtocolFocus = false
            audioFocusRequest = null
            legacyFocusListener = null
            protocolFocusCallback = null
            holdingPlaybackFocus = false
            focusAcquiredAtMs = 0L
            playbackFocusRequest = null
            legacyPlaybackFocusListener = null
            protocolTransientSelfLossPending.set(false)
            droppedSuspendedPackets.set(0)
            playbackLease.clearTransientState()
            val source = if (fromProtocolListener) "protocol" else "playback"
            AppLog.i("AapAudio: permanent system focus loss ($source) - notifying phone")
            onSystemAudioFocusLost()
        }
    }

    /** The system audio mode (2 or 3 during a call), or -1 when it cannot be read. */
    internal fun currentAudioMode(): Int = runCatching { audioManager.mode }.getOrDefault(-1)

    @Volatile
    private var holdingPlaybackFocus = false
        // A lost client takes its self-loss mark with it: no later client may consume it.
        set(value) {
            field = value
            if (!value) {
                heldPlaybackGain = 0
                playbackUpgradeTried = false
                protocolTransientSelfLossPending.set(false)
            }
        }
    // The gain the held playback focus was granted with; 0 when none is held.
    @Volatile
    private var heldPlaybackGain = 0
    // One attempt per quiet grant: a denied request must not repeat for every media block.
    @Volatile
    private var playbackUpgradeTried = false
    private val playbackUpgradeQueued = java.util.concurrent.atomic.AtomicBoolean()
    @Volatile
    private var focusAcquiredAtMs = 0L
    @Volatile
    private var selfDefeatingStops = 0
    @Volatile
    private var selfDefeatingLatched = settings.playbackFocusSelfDefeating

    /** Which of the gates said no, so a reporter log names it instead of leaving it to be inferred. */
    private fun declineReason(): String = when {
        // First, because Self Mode outranks every other answer including the mode override.
        isLoopbackSession() -> "the player is on this device (Self Mode)"
        staticAudioFocus -> "static audio focus holds it instead"
        !enableAudioSink -> "the audio sink is off"
        // The mode is asked first because only AUTO consults the latch. Asking the latch first read
        // a persisted flag out to every mode, so a NEVER decline reported a reason it never used.
        playbackFocusMode != PlaybackFocusPolicy.Mode.AUTO -> "mode=$playbackFocusMode"
        selfDefeatingLatched -> "taking it stops this phone's own playback (mode=AUTO, learned)"
        else -> "mode=$playbackFocusMode"
    }

    /**
     * Whether a focus request the phone asked for over the protocol should reach the system.
     *
     * [AapControl] answers every AudioFocusRequestNotification with an always-grant reply, which is
     * what keeps AA routing audio to us; separately it asks the system for the focus the phone
     * wanted, so other apps on the head unit duck. That second half is the same act that makes an
     * A2DP sink AVRCP-pause the phone we project, and it honours GAIN as a *permanent* grab, so it
     * needs the same rule as the playback path.
     *
     * RELEASE is never gated: abandoning focus must always work, or a grab from before the link
     * came up would be stranded for the rest of the session.
     *
     * The latch gates this path but is never armed by it: arming happens in [onAudioPlaybackStopped],
     * which only runs while the playback path holds focus. So this path follows what that one
     * learned rather than learning anything itself.
     */
    fun shouldHonourProtocolFocusRequest(isRelease: Boolean): Boolean {
        if (isRelease) return true

        // isAudioChannel: the notification arrives on the control channel, but the question being
        // asked is about audio focus. The flag means "this is an audio-focus decision", not "this
        // message came in on an audio channel".
        val honour = PlaybackFocusPolicy.shouldAcquire(
                mode = playbackFocusMode,
                staticAudioFocus = staticAudioFocus,
                audioSinkEnabled = enableAudioSink,
                isAudioChannel = true,
                selfDefeatingLatched = selfDefeatingLatched,
                isLoopbackSession = isLoopbackSession())

        if (!honour) {
            AppLog.i("AapAudio: phone asked for audio focus - leaving system audio focus alone " +
                    "(${declineReason()})")
        }
        return honour
    }

    /** Returns how many outputs were asked to reclaim the media keys. */
    fun requestMediaKeyReclaim(): Int {
        if (!MediaKeyReclaimPolicy.shouldReclaim(Build.VERSION.SDK_INT, sessionConfig.enabled,
                audioDecoder.liveOutputCount(decoderSession), isLoopbackSession(), sessionKeepAlive)) {
            if (sessionKeepAlive) AppLog.i("AapAudio: media key reclaim skipped: on this firmware " +
                    "restarting an output closes the other player")
            return 0
        }
        return audioDecoder.requestMediaKeyReclaim(decoderSession)
    }

    /** AapControl replies synchronously; system focus, including static startup, runs on main. */
    fun postProtocolFocusChange(stream: Int, focusRequest: Int, callback: AudioManager.OnAudioFocusChangeListener) {
        mainHandler.post {
            if (!playbackLease.isOpen()) return@post
            try { requestFocusChange(stream, focusRequest, callback) }
            catch (e: Exception) { AppLog.e("AapAudio: protocol focus request failed", e) }
            // releaseAllFocus also posts cleanup after invalidating this session. A Binder call
            // already in flight is followed by that cleanup on the same main queue.
        }
    }

    /** Called on main for protocol requests and CommManager's permanent static-focus request. */
    private fun requestFocusChange(stream: Int, focusRequest: Int, callback: AudioManager.OnAudioFocusChangeListener): Int {
        val isRelease = focusRequest == Control.AudioFocusRequestNotification.AudioFocusRequestType.RELEASE_VALUE
        // What the system is asked for; the usage below still follows what the phone asked.
        val systemGain = PlaybackFocusPolicy.protocolSystemGain(focusRequest, sessionKeepAlive)
        // The request names a gain but no channel; with car usages the gain decides the usage.
        val carFocus = if (carAudioUsages && !isRelease) AudioRoutingPolicy.carProtocolFocus(focusRequest) else null
        AppLog.i("Audio Focus Request: stream=$stream, type=$focusRequest" +
                (if (systemGain != focusRequest) ", systemGain=$systemGain" else "") +
                (carFocus?.let { ", usage=${it.usage}" } ?: ""))
        if (isRelease) retainPlaybackFocusBeforeProtocolRelease()
        else protocolFocusCallback = callback
        val focusStream = carFocus?.legacyStream ?: stream
        val isProtocolPermanentGain = !isRelease && systemGain == AudioManager.AUDIOFOCUS_GAIN
        // The system gain: our own transient request must not suspend our playback.
        val isProtocolTransientGain = !isRelease &&
            systemGain == AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        val maySelfSuspendPlayback =
            isProtocolTransientGain && holdingPlaybackFocus && !staticAudioFocus
        if (maySelfSuspendPlayback) protocolTransientSelfLossPending.set(true)

        var result = AudioManager.AUDIOFOCUS_REQUEST_FAILED

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) { // API 26+
            if (focusRequest == Control.AudioFocusRequestNotification.AudioFocusRequestType.RELEASE_VALUE) {
                AppLog.i("Releasing audio focus")
                audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
                result = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            } else {
                val usage = carFocus?.usage ?: AudioRoutingPolicy.streamUsage(stream)
                val contentType = carFocus?.contentType ?: AudioRoutingPolicy.streamContentType(usage)

                val audioAttributes = AudioAttributes.Builder()
                        .setUsage(usage)
                        .setContentType(contentType)
                        .build()

                audioFocusRequest = AudioFocusRequest.Builder(systemGain)
                        .setAudioAttributes(audioAttributes)
                        .setWillPauseWhenDucked(false)
                        .setOnAudioFocusChangeListener(protocolFocusListener)
                        .build()

                result = audioManager.requestAudioFocus(audioFocusRequest!!)
                AppLog.i("Audio focus request result: ${if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) "GRANTED" else "FAILED ($result)"}")
            }
        } else { // API < 26
            @Suppress("DEPRECATION")
            result = when (systemGain) {
                Control.AudioFocusRequestNotification.AudioFocusRequestType.RELEASE_VALUE -> {
                    legacyFocusListener?.let { audioManager.abandonAudioFocus(it) }
                    legacyFocusListener = null
                    AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                }
                Control.AudioFocusRequestNotification.AudioFocusRequestType.GAIN_VALUE -> {
                    legacyFocusListener = protocolFocusListener
                    audioManager.requestAudioFocus(protocolFocusListener, focusStream, AudioManager.AUDIOFOCUS_GAIN)
                }
                Control.AudioFocusRequestNotification.AudioFocusRequestType.GAIN_TRANSIENT_VALUE -> {
                    legacyFocusListener = protocolFocusListener
                    audioManager.requestAudioFocus(protocolFocusListener, focusStream, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                }
                Control.AudioFocusRequestNotification.AudioFocusRequestType.GAIN_TRANSIENT_MAY_DUCK_VALUE -> {
                    legacyFocusListener = protocolFocusListener
                    audioManager.requestAudioFocus(protocolFocusListener, focusStream, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                }
                else -> AudioManager.AUDIOFOCUS_REQUEST_FAILED
            }
            AppLog.i("Audio focus request result (legacy): ${if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) "GRANTED" else "FAILED"}")
        }
        if (isProtocolPermanentGain && result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            holdingPlaybackFocus = false
            focusAcquiredAtMs = 0L
            playbackFocusRequest = null
            legacyPlaybackFocusListener = null
            protocolTransientSelfLossPending.set(false)
            droppedSuspendedPackets.set(0)
            playbackLease.clearTransientState()
        } else if (!isRelease && focusRequest == AudioManager.AUDIOFOCUS_GAIN &&
            result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            // Keep-alive: the playback client stays in the stack, but the interruption is over.
            droppedSuspendedPackets.set(0)
            playbackLease.clearTransientState()
        }
        if (isRelease) {
            holdingProtocolFocus = false
            protocolFocusCallback = null
            protocolTransientSelfLossPending.set(false)
        } else {
            holdingProtocolFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (maySelfSuspendPlayback && !holdingProtocolFocus) {
                protocolTransientSelfLossPending.set(false)
            }
        }
        return result
    }

    private fun retainPlaybackFocusBeforeProtocolRelease() {
        releaseDrainedPlaybackFocus(SystemClock.elapsedRealtime())
        if (playbackLease.isTransientlySuspended()) return
        if (playbackLease.snapshot().isEmpty() || !PlaybackFocusPolicy.shouldAcquire(
                playbackFocusMode, staticAudioFocus, enableAudioSink, true, selfDefeatingLatched, isLoopbackSession())) return
        // A protocol permanent GAIN removes the separate playback client from Android's stack.
        // Refresh it before abandoning protocol focus so pending PCM has no focus-free interval.
        // holdingPlaybackFocus cannot prove that the client survived that permanent GAIN.
        focusAcquiredAtMs = SystemClock.elapsedRealtime()
        try { holdingPlaybackFocus = requestPlaybackFocus(
                AudioRoutingPolicy.carPlaybackFocusChannel(playbackLease.snapshot().keys)) }
        catch (e: Exception) {
            holdingPlaybackFocus = false
            AppLog.e("AapAudio: cannot retain playback focus at protocol release", e)
        }
        // Retirement can post a release before this request is published, capturing no resource.
        // Recheck after Binder returns and abandon the current request if demand disappeared.
        if (!playbackLease.isOpen() || playbackLease.snapshot().isEmpty()) {
            holdingPlaybackFocus = false
            releasePlaybackFocus()
        }
    }

    /**
     * Use transient gain for dynamic playback: permanent GAIN sends other players (for example
     * the car radio) a permanent loss, so they may not resume when we abandon it. Transient loss
     * lets them pause and resume once all AA output drains. Static focus uses its separate path.
     *
     * With car usages the request carries the usage of [channel], the first channel to play, and a
     * prompt or chime asks to duck rather than pause. Otherwise [channel] is not used.
     */
    private fun requestPlaybackFocus(
        channel: Int,
        preserveExistingOnFailure: Boolean = false,
    ): Boolean {
        val carUsage = if (carAudioUsages) AudioRoutingPolicy.carOutput(channel) else null
        val gain = if (carUsage != null) AudioRoutingPolicy.carPlaybackFocusGain(channel)
                else neededPlaybackGain()
        // The car gain is never recorded: the prompt-duck upgrade is for the stream path only.
        val notedGain = if (carUsage != null) 0 else gain
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val audioAttributes = AudioAttributes.Builder()
                    .setUsage(carUsage?.usage ?: AudioAttributes.USAGE_MEDIA)
                    .setContentType(carUsage?.contentType ?: AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()

            val request = AudioFocusRequest.Builder(gain)
                    .setAudioAttributes(audioAttributes)
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener(playbackFocusListener)
                    .build()
            val previousRequest = playbackFocusRequest
            playbackFocusRequest = request

            val result = audioManager.requestAudioFocus(request)
            val granted = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (!granted && preserveExistingOnFailure && previousRequest != null) {
                playbackFocusRequest = previousRequest
            }
            if (granted) noteHeldGain(notedGain)
            AppLog.i("AapAudio: Playback transient focus request result: ${if (granted) "GRANTED" else "FAILED ($result)"} gain=$gain")
            return granted
        } else {
            @Suppress("DEPRECATION")
            val previousListener = legacyPlaybackFocusListener
            legacyPlaybackFocusListener = playbackFocusListener
            @Suppress("DEPRECATION")
            val result = audioManager.requestAudioFocus(playbackFocusListener,
                    carUsage?.legacyStream ?: AudioManager.STREAM_MUSIC, gain)
            val granted = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (!granted && preserveExistingOnFailure && previousListener != null) {
                legacyPlaybackFocusListener = previousListener
            }
            if (granted) noteHeldGain(notedGain)
            AppLog.i("AapAudio: Playback transient focus request result (legacy): ${if (granted) "GRANTED" else "FAILED"} gain=$gain")
            return granted
        }
    }

    /** A new quiet grant may be upgraded again, also when the lease never ended. */
    private fun noteHeldGain(gain: Int) {
        heldPlaybackGain = gain
        if (gain == AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK) playbackUpgradeTried = false
    }

    private fun releasePlaybackFocus(
        expectedRequest: AudioFocusRequest? = playbackFocusRequest,
        expectedLegacyListener: AudioManager.OnAudioFocusChangeListener? = legacyPlaybackFocusListener
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            expectedRequest?.let {
                AppLog.i("AapAudio: Releasing playback transient audio focus")
                audioManager.abandonAudioFocusRequest(it)
            }
            if (playbackFocusRequest === expectedRequest) playbackFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            expectedLegacyListener?.let {
                AppLog.i("AapAudio: Releasing playback transient audio focus (legacy)")
                audioManager.abandonAudioFocus(it)
            }
            if (legacyPlaybackFocusListener === expectedLegacyListener) legacyPlaybackFocusListener = null
        }
    }

    /** Registration retirement uses the same revision and resource checks as sleep release. */
    private fun postPlaybackRelease(version: Long) {
        val request = playbackFocusRequest
        val listener = legacyPlaybackFocusListener
        mainHandler.post {
            if (!playbackLease.acceptsRelease(version)) return@post
            holdingPlaybackFocus = false
            releasePlaybackFocus(request, listener)
        }
    }

    fun releaseAllFocus() {
        AppLog.i("AapAudio: Releasing all audio focus.")
        audioDecoder.closeSession(decoderSession)
    }

    private fun releaseAllFocusOnMain() {
        // The latch is a property of the head unit, so it comes back from settings rather than
        // clearing: a unit that pauses the phone when we take focus does it on every connection,
        // and re-running the trial each time would cost the user the same interrupted tracks again.
        holdingPlaybackFocus = false
        holdingProtocolFocus = false
        focusAcquiredAtMs = 0L
        selfDefeatingStops = 0
        selfDefeatingLatched = settings.playbackFocusSelfDefeating
        protocolFocusCallback = null
        protocolTransientSelfLossPending.set(false)
        droppedSuspendedPackets.set(0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            audioFocusRequest = null
            playbackFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            playbackFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            legacyFocusListener?.let { audioManager.abandonAudioFocus(it) }
            legacyFocusListener = null
            @Suppress("DEPRECATION")
            legacyPlaybackFocusListener?.let { audioManager.abandonAudioFocus(it) }
            legacyPlaybackFocusListener = null
        }
    }

    /**
     * Processes a message as an audio stream packet.
     * Returns true if the packet was identified and processed as audio data, false otherwise.
     */
    fun process(message: AapMessage): Boolean {
        if (!Channel.isAudio(message.channel) || !AudioMediaPayload.isMedia(message.type)) return false
        val offset = AudioMediaPayload.offset(message)
        if (offset < 0 && !AudioMediaPayload.requiresAck(message.type)) pendingCsd.remove(message.channel)
        if (offset >= 0) {
            if (AudioMediaPayload.requiresAck(message.type)) {
                sourceTimesUs[message.channel] = AudioMediaPayload.timestampUs(message)
                hasSourceTime[message.channel] = true
                notePcmTiming(message, message.size - offset)
                decode(message.channel, offset, message.data, message.size - offset)
            } else {
                val csdSize = message.size - offset
                if (csdSize in 2..64) pendingCsd[message.channel] =
                    message.data.copyOfRange(offset, message.size)
                else pendingCsd.remove(message.channel)
                // CSD is not playback: do not take focus, duck music or feed the jitter bank.
                if (audioDecoder.getTrack(message.channel, decoderSession) == null) {
                    startAudioTrack(message.channel, announcePlayback = false)
                }
                val format = sinkFormats[message.channel] ?: AudioConfigs.get(message.channel)
                if (AacCodecConfig.parse(message.data, offset, csdSize,
                        format.sampleRate, format.numberOfChannels) != null) {
                    audioDecoder.configure(message.channel, message.data, offset, csdSize, decoderSession)
                }
            }
        }
        return true
    }

    private fun notePcmTiming(message: AapMessage, size: Int) {
        val monitor = pcmTiming[message.channel] ?: return
        // AAC timestamps can be repeated for several access units from the same capture batch.
        if ((audioDecoder.sinkCodecFor(message.channel, decoderSession) ?: sinkCodecs[message.channel] ?: defaultCodec).isAac) return
        val format = sinkFormats[message.channel] ?: AudioConfigs.get(message.channel)
        val bytesPerFrame = format.numberOfChannels * format.numberOfBits / 8
        if (bytesPerFrame <= 0 || format.sampleRate <= 0) return
        val durationUs = (size / bytesPerFrame).toLong() * 1_000_000L / format.sampleRate
        val arrivalUs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            SystemClock.elapsedRealtimeNanos() / 1000L
        } else {
            SystemClock.elapsedRealtime() * 1000L
        }
        val report = monitor.onPacket(sourceTimesUs[message.channel], arrivalUs, durationUs) ?: return
        val line = "AapAudio: ${Channel.name(message.channel)} $report"
        AppLog.i(line)
        if (report.hasGap) AudioDiagnostics.record(arrivalUs / 1000L, line)
    }

    private fun finishPcmTiming(channel: Int, boundary: String) {
        val report = pcmTiming[channel]?.finish() ?: return
        // Navigation often ends before the ten-second periodic report. Flush the partial
        // segment on the ordered control path, without treating Stop time as a packet arrival.
        val line = "AapAudio: ${Channel.name(channel)} $report boundary=$boundary"
        AppLog.i(line)
        if (report.hasGap) AudioDiagnostics.record(SystemClock.elapsedRealtime(), line)
    }

    /**
     * [announcePlayback] is false when the sink is only being built. Announcing takes transient
     * system audio focus, which pauses the car radio, and a sink that has been set up is not a
     * sink that is playing: the phone sets all three up at connect and may never send to two.
     */
    private fun startAudioTrack(channel: Int, announcePlayback: Boolean = true) {
        if (audioDecoder.getTrack(channel, decoderSession) != null) return

        val config = sinkFormats[channel] ?: AudioConfigs.get(channel)
        val carUsage = carUsageFor(channel)
        val stream = carUsage?.legacyStream ?: streamFor(channel)

        val offset = when (channel) {
            Channel.ID_AUD -> mediaVolumeOffset
            Channel.ID_AU1 -> guidanceVolumeOffset
            Channel.ID_AU2 -> systemVolumeOffset
            else -> 0
        }
        val gain = (1.0f + (offset / 100.0f)).coerceIn(0.0f, 2.5f)

        // The latency preference sets the network reserve for every audio sink. Guidance
        // shares the same delivery stalls as music. Short completed prompts can still drain
        // below the target on Stop; the mixer bounds the wait when Stop has not arrived.
        val effectiveMultiplier = audioLatencyMultiplier

        val fromSetup = sinkCodecs[channel]
        val codec = fromSetup ?: defaultCodec
        val codecSource = if (fromSetup != null) "setup" else "setting"
        AppLog.i("AudioDecoder.start: channel=$channel, stream=$stream${carUsage?.let { ", usage=${it.usage}, contentType=${it.contentType}" } ?: ""}, gain=$gain, sampleRate=${config.sampleRate}, numberOfBits=${config.numberOfBits}, numberOfChannels=${config.numberOfChannels}, codec=$codec, source=$codecSource, latencyMultiplier=$effectiveMultiplier, queueCapacity=$audioQueueCapacity, matching=${sessionConfig.matchingMode.preferenceValue}, attachHwDspEqualizer=$attachHwDspEqualizer")
        audioDecoder.start(channel, stream, config.sampleRate, config.numberOfBits, config.numberOfChannels,
            codec.isAac, gain, effectiveMultiplier, audioQueueCapacity, staticAudioFocus, attachHwDspEqualizer,
            preferAAudio = settings.useAAudioOutput, isAdts = codec == AudioSinkCodec.AAC_LC_ADTS, session = decoderSession,
            matchingMode = sessionConfig.matchingMode, carUsage = carUsage)
        audioDecoder.getTrack(channel, decoderSession)?.let { track ->
            builtFormats[channel] = config
            track.setGalBufferLimit(galBufferLimits[channel])
            track.setPresentation(presentationController, presentationGenerations[channel])
            if (presentationNeedsFreshBatch[channel]) {
                track.invalidatePresentation()
                presentationNeedsFreshBatch[channel] = false
            }
            pendingCsd[channel]?.let { csd ->
                if (codec.isAac && AacCodecConfig.parse(csd, 0, csd.size,
                        config.sampleRate, config.numberOfChannels) != null) {
                    audioDecoder.configure(channel, csd, 0, csd.size, decoderSession)
                }
            }
        }
        if (announcePlayback) audioDecoder.getTrack(channel, decoderSession)?.takeIf { it.canAcceptAudioInput() }?.let {
            onAudioPlaybackStarted(channel, it.playbackOwner)
        }
    }

    private fun onAudioPlaybackStarted(
        channel: Int,
        owner: Any,
        forceAcquire: Boolean = false,
        recoverSuspended: Boolean = false,
    ) {
        if (staticAudioFocus || !enableAudioSink || !Channel.isAudio(channel)) return
        // Keep ownership bookkeeping separate from AudioService Binder work. This entry point
        // can run on the receive path; requesting focus inline would stall incoming audio while
        // Android or a vendor service is slow. The posted request rechecks its lease so an old
        // channel cannot acquire focus after teardown or release a replacement's playback.
        val request = playbackLease.activity(
            channel,
            owner,
            SystemClock.elapsedRealtime(),
            forceAcquire = forceAcquire,
            isMediaChannel = channel == Channel.ID_AUD,
            recoverSuspended = recoverSuspended,
        )
        // An open input cannot drain; until a Stop, the slow poll is only a safety net.
        if (audioDecoder.mayDrain(channel, owner)) scheduleDrainPoll() else scheduleOpenInputPoll()
        if (request == null) {
            requestPlaybackUpgrade(channel)
            return
        }
        mainHandler.post {
            if (!playbackLease.accepts(request)) return@post
            val suspendedRecovery = playbackLease.isTransientlySuspended()
            val acquire = PlaybackFocusPolicy.shouldAcquire(playbackFocusMode, staticAudioFocus,
                enableAudioSink, true, selfDefeatingLatched, isLoopbackSession())
            var granted = false
            if (acquire) {
                // A new lease can invalidate a queued sleep release while the system focus
                // resource is still held. Reuse it instead of overwriting/leaking its identity,
                // unless probing whether Android grants focus after a transient suspension.
                if (holdingPlaybackFocus && !suspendedRecovery) granted = true
                else {
                    val previousAcquiredAt = focusAcquiredAtMs
                    focusAcquiredAtMs = SystemClock.elapsedRealtime()
                    try {
                        granted = requestPlaybackFocus(
                            channel, preserveExistingOnFailure = suspendedRecovery
                        )
                    } catch (e: Exception) {
                        AppLog.e("AapAudio: playback focus request failed", e)
                    }
                    if (suspendedRecovery && !granted) focusAcquiredAtMs = previousAcquiredAt
                }
            } else {
                playbackLease.clearTransientState()
                releasePlaybackFocus()
                AppLog.i("AapAudio: playback without system focus (${declineReason()})")
            }
            if (playbackLease.complete(request, granted = granted || !acquire)) {
                if (suspendedRecovery) {
                    if (granted) {
                        holdingPlaybackFocus = true
                        audioDecoder.discardBufferedPcm(decoderSession, Channel.ID_AUD)
                        val dropped = droppedSuspendedPackets.getAndSet(0)
                        AppLog.i(
                            "AapAudio: playback focus recovered from transient suspension " +
                                "(dropped $dropped packets)"
                        )
                        rescheduleDrainPoll()
                    }
                } else {
                    holdingPlaybackFocus = granted
                    // Media may share the lease, or have started while the request was in flight.
                    if (granted) upgradePlaybackFocusOnMain()
                }
            } else {
                // Teardown, quiet drain or timeout invalidated an in-flight Binder request.
                holdingPlaybackFocus = false
                releasePlaybackFocus()
            }
        }
    }

    private fun neededPlaybackGain() = PlaybackFocusPolicy.playbackGain(
        sessionConfig.duckForPrompts, playbackLease.snapshot().keys)

    /** Receive-path check: two volatile reads, and one queued Binder call at most. */
    private fun requestPlaybackUpgrade(channel: Int) {
        if (channel == Channel.ID_AU1 ||
            heldPlaybackGain != AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK ||
            playbackUpgradeTried) return
        if (!playbackUpgradeQueued.compareAndSet(false, true)) return
        mainHandler.post {
            playbackUpgradeQueued.set(false)
            upgradePlaybackFocusOnMain()
        }
    }

    /** A held quiet request must not serve media. Never asks during a transient interruption. */
    private fun upgradePlaybackFocusOnMain() {
        if (!playbackLease.isOpen() || !holdingPlaybackFocus || playbackLease.isTransientlySuspended() ||
            heldPlaybackGain != AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK ||
            playbackUpgradeTried || neededPlaybackGain() == heldPlaybackGain) return
        playbackUpgradeTried = true
        // Taken before the Binder call; a refusal keeps the acquisition time of the held focus.
        val requestedAtMs = SystemClock.elapsedRealtime()
        try {
            if (requestPlaybackFocus(Channel.ID_AUD, preserveExistingOnFailure = true))
                focusAcquiredAtMs = requestedAtMs
        } catch (e: Exception) { AppLog.e("AapAudio: playback focus upgrade failed", e) }
        if (!playbackLease.isOpen() || playbackLease.snapshot().isEmpty()) {
            holdingPlaybackFocus = false
            releasePlaybackFocus()
        }
    }

    /**
     * Stop diagnostics use the protocol clock; focus release waits for actual output progress.
     * Releasing on the last wire Stop can let the radio resume over buffered prompt tails.
     * The drain poll releases dynamic focus only after the current owners become quiescent;
     * stale owners cannot release a replacement channel's claim.
     */
    private fun onAudioPlaybackStopped(channel: Int) {
        if (staticAudioFocus || !enableAudioSink || !Channel.isAudio(channel)) return
        if (holdingPlaybackFocus && !playbackLease.isTransientlySuspended()) {
            noteStopWhileHoldingFocus(channel)
        }
        scheduleDrainPoll()
    }

    /**
     * Watches for the pathology AUTO is trying out: the media channel closing again almost as soon
     * as we took focus, because the phone stopped its own playback in response. Two of those in a
     * row and we stop asking for focus, so the session settles instead of cycling every few seconds.
     *
     * The answer is written to settings because it describes the head unit, not this connection.
     * Re-picking the focus mode clears it, which is the way back if the two stops were a coincidence.
     */
    private fun noteStopWhileHoldingFocus(channel: Int) {
        if (selfDefeatingLatched || focusAcquiredAtMs == 0L) return

        val elapsedMs = SystemClock.elapsedRealtime() - focusAcquiredAtMs
        if (!PlaybackFocusPolicy.countsAsSelfDefeating(channel == Channel.ID_AUD, elapsedMs)) {
            selfDefeatingStops = 0
            return
        }

        selfDefeatingStops++
        AppLog.d("AapAudio: media stopped ${elapsedMs}ms after taking audio focus " +
                "($selfDefeatingStops/${PlaybackFocusPolicy.SELF_DEFEATING_LIMIT})")
        if (selfDefeatingStops >= PlaybackFocusPolicy.SELF_DEFEATING_LIMIT) {
            selfDefeatingLatched = true
            settings.playbackFocusSelfDefeating = true
            AppLog.w("AapAudio: taking system audio focus is stopping the phone's own playback " +
                    "(the head unit is most likely its Bluetooth audio sink) - not acquiring it again, " +
                    "on this or a later connection, until the focus mode is re-picked")
        }
    }

    /** Records the codec the phone named for [channel] in its Media Sink Setup. */
    fun noteSinkCodec(channel: Int, setupType: Int) {
        if (!Channel.isAudio(channel)) return
        finishPcmTiming(channel, "Setup")
        val codec = requireNotNull(AudioSinkCodecPolicy.codecFor(setupType))
        // CSD belongs to Setup, not to a retained track from the preceding setup.
        pendingCsd.remove(channel)
        hasSourceTime[channel] = false
        sinkCodecs[channel] = codec
    }

    /** Select the exact advertised format before warming or accepting this Start's data. */
    internal fun selectFormat(channel: Int, format: Media.AudioConfiguration): Boolean {
        if (!Channel.isAudio(channel) || !GalAudioFormat.supported(format)) return false
        if (sinkFormats.put(channel, format) != format) finishPcmTiming(channel, "Format")
        precreateAudioTrack(channel)
        // The advertised format is valid even if a local sink failed and is draining its tail.
        // That sink stays unavailable without disconnecting the other projection channels.
        return true
    }

    internal fun applyGalBufferLimit(channel: Int, ms: Long?) {
        if (ms == null) galBufferLimits.remove(channel) else {
            require(ms >= 0)
            galBufferLimits[channel] = ms
        }
        audioDecoder.getTrack(channel, decoderSession)?.setGalBufferLimit(ms)
    }

    internal fun galPlaybackSample(channel: Int): GalPlaybackSample? =
        audioDecoder.galPlaybackSample(channel, decoderSession)

    /**
     * Build a sink when the phone sets it up, rather than on the first byte of audio.
     *
     * Both paths run on the transport's read thread, but setup happens before the phone streams
     * anything, where building an AudioTrack and, on the AAC path, a whole MediaCodec costs nobody
     * a gap. On the first byte of audio it cost the stream one. Setup is also the only point where
     * this sink's codec is known, so a track kept from a previous session is replaced here.
     *
     * A setup is not always the first of a session though, and a live sink is not replaced on one:
     * [AudioSinkSetupPolicy] carries what that cost.
     */
    fun precreateAudioTrack(channel: Int) {
        if (!Channel.isAudio(channel)) return
        val hasLiveTrack = audioDecoder.getTrack(channel, decoderSession) != null
        val format = sinkFormats[channel] ?: AudioConfigs.get(channel)
        if (builtFormats[channel] == format && !AudioSinkSetupPolicy.rebuilds(hasLiveTrack,
                audioDecoder.sinkCodecFor(channel, decoderSession), sinkCodecs[channel])) {
            AppLog.i("AapAudio: ${Channel.name(channel)} is already set up, keeping the sink it has")
            return
        }
        if (hasLiveTrack) audioDecoder.stop(channel, decoderSession)
        startAudioTrack(channel, announcePlayback = false)
    }

    /** The sink is ready at Setup; Start can warm its output before the first PCM arrives. */
    fun preparePlayback(channel: Int) {
        finishPcmTiming(channel, "Start")
        if (Channel.isAudio(channel)) hasSourceTime[channel] = false
        if (!enableAudioSink || !Channel.isAudio(channel)) return
        val recoverSuspended = channel == Channel.ID_AUD && playbackLease.isTransientlySuspended()
        // An explicit Media Start after external focus loss must re-acquire system focus even if
        // another channel has not finished draining yet, unless protocol focus already holds it.
        // While transiently suspended, a media Start probes focus again so units that never
        // deliver AUDIOFOCUS_GAIN can recover once Android grants focus.
        audioDecoder.preparePlayback(channel, decoderSession)?.let {
            onAudioPlaybackStarted(
                channel,
                it,
                forceAcquire = recoverSuspended || (!holdingPlaybackFocus && !holdingProtocolFocus),
                recoverSuspended = recoverSuspended,
            )
        }
    }

    private fun decode(channel: Int, start: Int, buf: ByteArray, len: Int) {
        if (PlaybackFocusPolicy.shouldDropPacketWhileSuspended(
                isMediaChannel = channel == Channel.ID_AUD,
                staticAudioFocus = staticAudioFocus,
                transientlySuspended = playbackLease.isTransientlySuspended(),
            )
        ) {
            val dropped = droppedSuspendedPackets.incrementAndGet()
            if (dropped == 1) {
                AppLog.i(
                    "AapAudio: dropping ${Channel.name(channel)} packets while playback " +
                        "focus is transiently suspended"
                )
            }
            val nowMs = SystemClock.elapsedRealtime()
            if (playbackLease.shouldProbeSuspended(nowMs)) {
                val owner = audioDecoder.getTrack(channel, decoderSession)
                    ?.takeIf { it.canAcceptAudioInput() }?.playbackOwner
                    ?: playbackLease.ownerFor(channel)
                if (owner != null) {
                    onAudioPlaybackStarted(
                        channel, owner, forceAcquire = true, recoverSuspended = true
                    )
                }
            }
            return
        }

        var length = len
        if (length > AUDIO_BUFS_SIZE) {
            AppLog.e("Error audio len: %d  aud_buf_BUFS_SIZE: %d", length, AUDIO_BUFS_SIZE)
            length = AUDIO_BUFS_SIZE
        }

        val track = audioDecoder.getTrack(channel, decoderSession)
        if (track == null) {
            startAudioTrack(channel)
        } else if (track.canAcceptAudioInput()) {
            // Cheap and already guarded: it returns at once unless this is the first channel to
            // carry audio. The track may have been built at setup, so this is where focus is taken.
            onAudioPlaybackStarted(channel, track.playbackOwner)
        }

        audioDecoder.decode(channel, buf, start, length, decoderSession, sourceTimestampUs(channel) ?: Long.MIN_VALUE)
    }

    fun updateGains() {
        val mediaGain = (1.0f + (settings.mediaVolumeOffset / 100.0f)).coerceIn(0.0f, 2.5f)
        val guidanceGain = (1.0f + (settings.guidanceVolumeOffset / 100.0f)).coerceIn(0.0f, 2.5f)
        val systemGain = (1.0f + (settings.systemVolumeOffset / 100.0f)).coerceIn(0.0f, 2.5f)

        audioDecoder.setGain(Channel.ID_AUD, mediaGain, decoderSession)
        audioDecoder.setGain(Channel.ID_AU1, guidanceGain, decoderSession)
        audioDecoder.setGain(Channel.ID_AU2, systemGain, decoderSession)
    }

    internal fun streamFor(channel: Int): Int = AudioConfigs.stream(
        channel, separateAudioStreams, mediaAudioStream, guidanceAudioStream, systemAudioStream
    )

    /**
     * The car usage [channel] plays as, or null to play on [streamFor] as before. Static focus mixes
     * every channel into one output under its permanent media focus, so that output is media.
     */
    internal fun carUsageFor(channel: Int): AudioRoutingPolicy.CarUsage? = when {
        !carAudioUsages -> null
        staticAudioFocus -> AudioRoutingPolicy.carOutput(Channel.ID_AUD)
        else -> AudioRoutingPolicy.carOutput(channel)
    }

    internal fun needsSessionRestart(): Boolean = keepAlive() != sessionKeepAlive ||
        sessionConfig != AudioSessionConfig.from(settings, sessionKeepAlive, duckForPrompts())

    fun restartAudio() {
        AppLog.i("AapAudio: Restarting all audio tracks")
        pcmTiming.keys.forEach { finishPcmTiming(it, "Restart") }
        invalidatePresentation()
        // sinkCodecs is kept: the phone sets a sink up once per session, and a restarted track
        // still carries the codec that setup named.
        audioDecoder.stop(decoderSession)
    }

    fun stopAudio(channel: Int) {
        finishPcmTiming(channel, "Stop")
        setPresentationGeneration(channel, null)
        AppLog.i("Audio Stop: " + Channel.name(channel))
        // The mixer drains buffered speech and controls media ducking on its render clock.
        // Keep the decoder/output alive for the next prompt or media resume.
        audioDecoder.pause(channel, decoderSession)
        onAudioPlaybackStopped(channel)
    }

    /**
     * Park all audio channels and release transient playback focus (e.g. device sleep).
     * Channels will resume cleanly when new audio packets arrive.
     */
    fun pauseAllAudio() {
        AppLog.i("AapAudio: Pausing all audio tracks for sleep")
        pcmTiming.keys.forEach { finishPcmTiming(it, "Sleep") }
        invalidatePresentation()
        audioDecoder.pauseAll(decoderSession)
        postPlaybackRelease(playbackLease.clear())
    }

    companion object {
        private const val AUDIO_BUFS_SIZE = 65536 * 4  // Up to 256 Kbytes
    }
}
