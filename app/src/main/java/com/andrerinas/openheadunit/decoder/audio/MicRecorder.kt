package com.andrerinas.openheadunit.decoder.audio

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRouting
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Process
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.content.PermissionChecker
import com.andrerinas.openheadunit.aap.protocol.MicCaptureFormat
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.Settings

class MicRecorder(
    private val context: Context,
    private val enqueueLifecycle: (() -> Unit) -> Unit = ::postLifecycle
) {

    private var audioRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var agc: AutomaticGainControl? = null
    private val settings = Settings(context)

    /**
     * What the hardware is opened at. Normally [MicCaptureFormat.SAMPLE_RATE_HZ], which is also the
     * only rate the phone is ever told about; a device that refuses it captures higher and is
     * decimated by its capture worker before anything leaves here.
     */
    private val captureRateHz: Int
    private val micBufferSize: Int

    private val decimationFactor: Int

    // Indicates whether mic recording is available on this device
    val isAvailable: Boolean

    init {
        val decision = MicCaptureRatePolicy.decide(settings.micSampleRate) { rate ->
            AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        }
        if (decision == null) {
            // Named in the user's terms because it is the one situation the rate setting exists for,
            // and because no reporter log has ever shown it.
            AppLog.w("MicRecorder: this device will not open ${MicCaptureFormat.SAMPLE_RATE_HZ} Hz " +
                "mono capture, which is the only rate Android Auto accepts, and no whole multiple " +
                "of it either. The microphone is unavailable")
            captureRateHz = MicCaptureFormat.SAMPLE_RATE_HZ
            micBufferSize = 0
            decimationFactor = 1
            isAvailable = false
        } else {
            captureRateHz = decision.captureRateHz
            // Room for two whole messages, so assembling one never becomes the reason a read
            // overruns. The minimum the device asks for is often less than half of that.
            val twoChunks = 2 * MicCaptureFormat.CHUNK_BYTES * decision.decimationFactor
            micBufferSize = maxOf(decision.minBufferSize, twoChunks)
            decimationFactor = decision.decimationFactor
            if (!decision.isDirect) {
                AppLog.w("MicRecorder: capturing at $captureRateHz Hz and converting ${decimationFactor}:1")
            }
            isAvailable = true
        }
    }

    /** Everything a late read or conversion can mutate belongs to its capture run. */
    private class CaptureRun(val record: AudioRecord, val source: Int, size: Int,
                             factor: Int, val listener: Listener?) {
        val buffer = ByteArray(size)
        val converter = if (factor == 1) null else MicPcmDecimator(factor)
        val wireBuffer = converter?.let { ByteArray(it.outputCapacity(size)) } ?: ByteArray(0)
        lateinit var thread: Thread
        val startedMs = SystemClock.elapsedRealtime()
        var bytes = 0L
        var emptyReads = 0
        var peak = 0
    }
    @Volatile private var activeCapture: CaptureRun? = null
    var listener: Listener? = null
    private var claimedForeground: ForegroundMicrophoneClaim? = null

    // Tracks whether this instance started Bluetooth SCO / communication routing so we can clean it up on stop()
    private var bluetoothScoStarted = false
    private var ownedCommunicationMode = false
    private var ownedCallMode = false
    private var scoReceiver: BroadcastReceiver? = null
    private var routingChangedListener: Any? = null
    private var modeLog: MicModeLog? = null
    private var voiceLink: MicVoiceLink? = null

    companion object {
        // One hardware lifecycle FIFO also spans transport replacement: old cleanup precedes reopen.
        private val lifecycle = java.util.concurrent.Executors.newSingleThreadExecutor { job ->
            Thread(job, "mic_lifecycle").apply { isDaemon = true }
        }
        internal fun postLifecycle(job: () -> Unit) { lifecycle.execute(job) }

        // Sentinel value stored in settings to indicate Bluetooth SCO mode
        const val SOURCE_BLUETOOTH_SCO = 100

        /** Bluetooth capture over a voice recognition link (API 31+). Older APIs treat it as SCO. */
        const val SOURCE_BLUETOOTH_VOICE = 101

        /**
         * Bluetooth capture that takes the audio mode as call screening (API 31+). Older APIs treat it as SCO.
         * While we hold this mode, Telecom may not report a ringing call through the audio mode.
         */
        const val SOURCE_BLUETOOTH_CALL = 102

        // Audio modes newer than our minSdk.
        private const val MODE_CALL_SCREENING = 4
        private const val MODE_COMMUNICATION_REDIRECT = 6

        /** The audio mode the uplink holds: 3 (legacy SCO), 4 (102), or normal for none. */
        @Volatile
        private var heldMode = AudioManager.MODE_NORMAL

        /**
         * True when [mode] is our own capture's and no call. Asked per mode, because a call can set 3
         * while we hold 4. A held 3 also covers its redirected form, 6.
         */
        fun holdsAudioMode(mode: Int): Boolean = when (heldMode) {
            AudioManager.MODE_IN_COMMUNICATION ->
                mode == AudioManager.MODE_IN_COMMUNICATION || mode == MODE_COMMUNICATION_REDIRECT
            MODE_CALL_SCREENING -> mode == MODE_CALL_SCREENING
            else -> false
        }

        /** RECORD_AUDIO is missing, or a ROM has revoked its app-op. */
        const val ERROR_NO_PERMISSION = -3

        /** No usable capture configuration on this device. */
        const val ERROR_UNAVAILABLE = -4

        /** AudioRecord would not initialise or start. */
        const val ERROR_RECORDER_FAILED = -5

        /** The foreground service could not claim the microphone type, so capture must not open. */
        const val ERROR_NO_FOREGROUND_TYPE = -6

        /** The user disabled capture after the phone's request was accepted. */
        const val ERROR_DISABLED = -7

        /**
         * How capture asks for the microphone foreground-service type, which Android 14 will not
         * grant at service start.
         *
         * Held here rather than passed in because the service is a singleton and a [MicRecorder]
         * is not: transports come and go within one service. Null outside a running service, when
         * queued capture must decline even if transport teardown has not retired its Open yet.
         */
        @Volatile
        @JvmStatic
        var foregroundClaim: ForegroundMicrophoneClaim? = null
    }

    /** Implemented by the foreground service, which is the only thing that can call startForeground. */
    interface ForegroundMicrophoneClaim {

        /** Adds the microphone type. False means it was refused and capture must not open. */
        fun claim(): Boolean

        /** Drops it again, so it is held only while capture is running. */
        fun release()
    }

    interface Listener {
        /**
         * One read from the microphone. [peak] is this read's loudest sample, already measured
         * here so the transport does not scan the same bytes a second time.
         */
        fun onMicDataAvailable(mic_buf: ByteArray, mic_audio_len: Int, peak: Int)
        /** Bound to the original logical session; a late failure must never close its replacement. */
        fun onMicCaptureFailed(error: Int) {}
        fun isCurrent(): Boolean = true
    }

    /** Called only by the microphone lifecycle worker; poll-side DATA retirement happens first. */
    fun stop() {
        val run = activeCapture
        activeCapture = null
        run?.thread?.interrupt()
        if (run != null) logCaptureSummary(run)
        val record = audioRecord
        audioRecord = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && run != null) {
            logRoutedDevice(record, label = "final routed input device")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            unregisterRoutingListener(record)
        }
        cleanup("AudioRecord stop") { record?.stop() }
        cleanup("AudioRecord release") { record?.release() }
        val oldAec = aec; aec = null
        val oldNs = ns; ns = null
        val oldAgc = agc; agc = null
        cleanup("AEC") { oldAec?.release() }
        cleanup("NS") { oldNs?.release() }
        cleanup("AGC") { oldAgc?.release() }
        // Before cleanupSco() clears the device, so the close line reads what the capture had.
        modeLog?.close()
        modeLog = null
        releaseVoiceLink()
        // Receiver ownership can precede a failed startBluetoothSco/setCommunicationDevice call.
        cleanupSco()
        val claim = claimedForeground
        claimedForeground = null
        cleanup("foreground claim") { claim?.release() }
    }

    private fun releaseVoiceLink() {
        val link = voiceLink
        voiceLink = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            cleanup("voice recognition link") { link?.release() }
        }
    }

    private inline fun cleanup(name: String, release: () -> Unit) {
        try { release() } catch (e: Exception) { AppLog.e("MicRecorder: Error releasing $name", e) }
    }

    /**
     * A successful AudioRecord.read can return silence, so read success alone cannot explain
     * an assistant that hears nothing. Peak zero across a real run points toward input routing;
     * bytes far below the expected capture rate point toward starved reads instead. Compare
     * this with the transport's uplink summary to separate capture from sending failures.
     * Peak is measured after conversion, on the PCM offered to the phone, while bytes/rate
     * describe hardware capture. Keep those quantities distinct when changing capture rates.
     */
    private fun logCaptureSummary(run: CaptureRun) {
        val elapsedMs = SystemClock.elapsedRealtime() - run.startedMs
        val expectedBytes = captureRateHz.toLong() * 2L * elapsedMs / 1000L
        val percent = if (expectedBytes > 0) run.bytes * 100L / expectedBytes else -1L
        AppLog.i("MicRecorder: capture summary | source=${getAudioSourceName(run.source)} (${run.source}) " +
            "rate=$captureRateHz elapsed=${elapsedMs}ms bytes=${run.bytes} " +
            "($percent% of expected) emptyReads=${run.emptyReads} peak=${run.peak}/32767")
    }

    private fun cleanupSco() {
        val receiver = scoReceiver
        scoReceiver = null // Invalidate callbacks even when unregister or route cleanup throws.
        val ownedRouting = bluetoothScoStarted
        val restoreCommMode = ownedCommunicationMode
        bluetoothScoStarted = false
        ownedCommunicationMode = false
        cleanup("SCO receiver") { receiver?.let { context.unregisterReceiver(it) } }
        if (!ownedRouting) {
            restoreCallMode() // A refused device owns no routing but still holds the mode.
            return
        }
        cleanup("SCO routing") {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                cleanup("communication device") { audioManager.clearCommunicationDevice() }
            } else {
                cleanup("Bluetooth SCO") { audioManager.stopBluetoothSco() }
                cleanup("SCO routing flag") {
                    @Suppress("DEPRECATION")
                    audioManager.isBluetoothScoOn = false
                }
            }
            if (restoreCommMode) {
                cleanup("audio mode") { audioManager.mode = AudioManager.MODE_NORMAL }
                heldMode = AudioManager.MODE_NORMAL
            }
        }
        restoreCallMode()
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.S)
    private fun takeCallMode(audioManager: AudioManager) {
        var supported = false
        try {
            supported = audioManager.isCallScreeningModeSupported
            if (supported) {
                // Owned before the set: a mode left at 4 breaks the phone's audio.
                ownedCallMode = true
                heldMode = AudioManager.MODE_CALL_SCREENING
                audioManager.mode = AudioManager.MODE_CALL_SCREENING
            }
        } catch (e: Exception) {
            heldMode = AudioManager.MODE_NORMAL
            AppLog.e("MicRecorder: call mode failed", e)
        }
        AppLog.i("MicRecorder: call mode: asked=${AudioManager.MODE_CALL_SCREENING} supported=$supported " +
            "mode=${runCatching { audioManager.mode }.getOrDefault(-1)}")
    }

    private fun restoreCallMode() {
        if (!ownedCallMode) return
        ownedCallMode = false
        cleanup("call mode") {
            (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode = AudioManager.MODE_NORMAL
        }
        heldMode = AudioManager.MODE_NORMAL
    }

    private fun micAudioRead(run: CaptureRun): Int {
        val len = run.record.read(run.buffer, 0, run.buffer.size)
        if (activeCapture !== run) return 0
        if (len <= 0) {
            if (len == 0) run.emptyReads++
            return len
        }
        run.bytes += len
        val converter = run.converter
        val bytes = if (converter == null) run.buffer else run.wireBuffer
        val wireLen = converter?.decimate(run.buffer, len, bytes) ?: len
        if (wireLen > 0) {
            val peak = peakAmplitude(bytes, wireLen)
            run.peak = maxOf(run.peak, peak)
            run.listener?.onMicDataAvailable(bytes, wireLen, peak)
        }
        return len
    }

    /**
     * Loudest sample in this read, as a 16-bit magnitude.
     *
     * What separates a microphone routed nowhere from a working one: both deliver bytes at the
     * expected rate, but a dead input delivers zeros. Scanned every fourth frame, since this runs
     * on the capture thread and a peak survives that.
     */
    private fun peakAmplitude(buf: ByteArray, len: Int): Int {
        var peak = 0
        var i = 0
        while (i + 1 < len) {
            val sample = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort().toInt()
            val magnitude = if (sample == Short.MIN_VALUE.toInt()) Short.MAX_VALUE.toInt() else kotlin.math.abs(sample)
            if (magnitude > peak) peak = magnitude
            i += 8
        }
        return peak
    }

    private fun getAudioSource(index: Int): Int {
        return when (index) {
            0 -> MediaRecorder.AudioSource.DEFAULT
            1 -> MediaRecorder.AudioSource.MIC
            2 -> MediaRecorder.AudioSource.VOICE_RECOGNITION
            3 -> MediaRecorder.AudioSource.VOICE_COMMUNICATION
            4, SOURCE_BLUETOOTH_SCO -> SOURCE_BLUETOOTH_SCO
            SOURCE_BLUETOOTH_VOICE, SOURCE_BLUETOOTH_CALL ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) index else SOURCE_BLUETOOTH_SCO
            else -> MediaRecorder.AudioSource.DEFAULT
        }
    }

    fun start(): Int {
        // The poll-side policy may have accepted Open before this lifecycle job ran.
        if (!settings.useHeadUnitMicrophone) return ERROR_DISABLED
        if (!isAvailable) {
            AppLog.w("MicRecorder: Cannot start, mic not available on this device")
            return ERROR_UNAVAILABLE
        }

        // Which of the two failed matters: a denied permission is fixable in this app's settings,
        // a revoked app-op is not and lives in the ROM's own privacy screen. One reporter chased a
        // granted permission for weeks because this line named only the first.
        val permission = PermissionChecker.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
        if (permission != PermissionChecker.PERMISSION_GRANTED) {
            if (permission == PermissionChecker.PERMISSION_DENIED_APP_OP) {
                AppLog.e("MicRecorder: RECORD_AUDIO is granted but this ROM has revoked the " +
                    "microphone app-op; it has to be re-enabled in the system's own privacy settings")
            } else {
                AppLog.e("MicRecorder: No RECORD_AUDIO permission")
            }
            return ERROR_NO_PERMISSION
        }

        // Android 14 refuses the microphone foreground-service type to a service started in the
        // background, so it is claimed here instead, where the projection is on screen. Declining
        // the phone's request is the right answer to a refusal; capturing without the type is not.
        val claim = foregroundClaim ?: return ERROR_NO_FOREGROUND_TYPE
        if (!claim.claim()) return ERROR_NO_FOREGROUND_TYPE
        claimedForeground = claim

        val configuredSource = getAudioSource(settings.micInputSource)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && settings.micPreferredDevice.isNotEmpty()) {
            return startWithPreferredDevice(configuredSource)
        }

        return if (isBluetoothSource(configuredSource)) {
            startBluetooth(configuredSource)
        } else {
            startRecording(configuredSource, preferredInput = null)
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.M)
    private fun startWithPreferredDevice(configuredSource: Int): Int {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val rawInputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).toList() }
            .getOrDefault(emptyList())
        val mapped = rawInputs.map { it.toPolicyDevice() }
        return when (val res = MicInputDevicePolicy.resolve(settings.micPreferredDevice, mapped)) {
            MicInputDevicePolicy.Resolution.SystemDefault -> {
                if (isBluetoothSource(configuredSource)) startBluetooth(configuredSource)
                else startRecording(configuredSource, preferredInput = null)
            }
            is MicInputDevicePolicy.Resolution.FallbackToDefault -> {
                val label = res.missing.productName.ifEmpty { "type ${res.missing.type}" }
                AppLog.i("MicRecorder: preferred mic '$label' is not connected; falling back to system default microphone")
                val fallbackSource = if (isBluetoothSource(configuredSource)) MediaRecorder.AudioSource.DEFAULT else configuredSource
                startRecording(fallbackSource, preferredInput = null)
            }
            is MicInputDevicePolicy.Resolution.Selected -> {
                val targetInfo = rawInputs.firstOrNull { it.id == res.device.id }
                AppLog.i("MicRecorder: using preferred mic '${res.device.productName}' (type=${res.device.type}, id=${res.device.id})")
                if (MicInputDevicePolicy.needsBluetoothRouting(res.device.type) || isBluetoothSource(configuredSource)) {
                    startBluetooth(configuredSource, preferredInput = targetInfo, preferredPolicyDevice = res.device)
                } else {
                    startRecording(configuredSource, preferredInput = targetInfo)
                }
            }
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.M)
    private fun AudioDeviceInfo.toPolicyDevice(): MicInputDevicePolicy.Device {
        val addr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { address }.getOrDefault("")
        } else ""
        return MicInputDevicePolicy.Device(
            id = id,
            type = type,
            productName = productName?.toString().orEmpty(),
            address = addr,
        )
    }

    private fun isBluetoothSource(source: Int) =
        source == SOURCE_BLUETOOTH_SCO || source == SOURCE_BLUETOOTH_VOICE || source == SOURCE_BLUETOOTH_CALL

    /** A picked device that is not Bluetooth keeps the SCO choice's behaviour under either choice. */
    private fun startBluetooth(
        source: Int,
        preferredInput: Any? = null,
        preferredPolicyDevice: MicInputDevicePolicy.Device? = null,
    ): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && source == SOURCE_BLUETOOTH_VOICE &&
        (preferredPolicyDevice == null || MicInputDevicePolicy.needsBluetoothRouting(preferredPolicyDevice.type))
    ) {
        startVoiceLinkAndRecord(preferredInput, preferredPolicyDevice)
    } else {
        // The mode step needs a communication device, which a picked non-Bluetooth input never gets.
        startScoAndRecord(preferredInput, preferredPolicyDevice, callMode = source == SOURCE_BLUETOOTH_CALL)
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.S)
    private fun startVoiceLinkAndRecord(
        preferredInput: Any?,
        preferredPolicyDevice: MicInputDevicePolicy.Device?,
    ): Int {
        if (voiceLink != null) return 0 // Already linked; a second one would never be stopped.
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val link = MicVoiceLink(context)
        var log: MicModeLog? = null
        var failure = link.open(preferredPolicyDevice)
        if (failure == null) {
            modeLog?.close()
            log = runCatching { MicModeWatch.open(audioManager) }.getOrNull()
            modeLog = log
            failure = link.start()
        }
        if (failure != null) {
            log?.close()
            link.release()
            AppLog.i("MicRecorder: voice recognition link: fallback to SCO routing, $failure")
            return startScoAndRecord(preferredInput, preferredPolicyDevice)
        }
        voiceLink = link
        // No wait for the link: capture has to be open while the request is still fresh.
        val result = startRecording(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            preferredInput = preferredInput ?: bluetoothInput(audioManager),
        )
        if (result == 0) {
            log?.started()
        } else {
            log?.close()
            releaseVoiceLink()
        }
        return result
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.S)
    private fun bluetoothInput(audioManager: AudioManager): AudioDeviceInfo? = runCatching {
        audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }
    }.getOrNull()

    private fun startScoAndRecord(
        preferredInput: Any? = null,
        preferredPolicyDevice: MicInputDevicePolicy.Device? = null,
        callMode: Boolean = false,
    ): Int {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

        // Check for BLUETOOTH_CONNECT permission on Android 12+ (API 31+)
        val hasBluetoothPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PermissionChecker.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PermissionChecker.PERMISSION_GRANTED
        } else {
            true
        }

        val attemptListener = listener

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && hasBluetoothPermission) {
            AppLog.i("MicRecorder: API 31+. Using setCommunicationDevice for Bluetooth routing (no global MODE_IN_COMMUNICATION).")
            val commDevices = runCatching { audioManager.availableCommunicationDevices }.getOrDefault(emptyList())
            val bluetoothDevice = if (preferredPolicyDevice != null) {
                val sinkPolicy = MicInputDevicePolicy.findCommunicationSink(
                    preferredPolicyDevice,
                    commDevices.map { it.toPolicyDevice() },
                )
                sinkPolicy?.let { sp -> commDevices.firstOrNull { it.id == sp.id } }
            } else {
                commDevices.find {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
            }
            if (bluetoothDevice != null) {
                bluetoothScoStarted = true
                modeLog?.close()
                val log = runCatching { MicModeWatch.open(audioManager) }.getOrNull()
                modeLog = log
                if (callMode) takeCallMode(audioManager)
                val success = runCatching { audioManager.setCommunicationDevice(bluetoothDevice) }
                    .onFailure { AppLog.e("MicRecorder: setCommunicationDevice failed", it) }
                    .getOrDefault(false)
                AppLog.i("MicRecorder: setCommunicationDevice result: $success for device: ${bluetoothDevice.productName} (${bluetoothDevice.type})")
                if (!success) {
                    bluetoothScoStarted = false
                }
                val inputTarget = preferredInput ?: bluetoothInput(audioManager)
                val result = startRecording(MediaRecorder.AudioSource.VOICE_COMMUNICATION, preferredInput = inputTarget)
                // Not every caller stops after a failed start, so a failure closes the log here.
                if (result == 0) {
                    log?.started()
                } else {
                    log?.close()
                    restoreCallMode()
                }
                return result
            } else {
                AppLog.w("MicRecorder: No Bluetooth SCO/BLE headset found in available communication devices; falling back to default mic.")
                return startRecording(MediaRecorder.AudioSource.DEFAULT, preferredInput = null)
            }
        } else {
            // Own cleanup before the first external mutation, including partially failed setup.
            bluetoothScoStarted = true
            if (MicInputDevicePolicy.shouldSetCommunicationMode(Build.VERSION.SDK_INT)) {
                try {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                    ownedCommunicationMode = true
                    heldMode = AudioManager.MODE_IN_COMMUNICATION
                } catch (e: Exception) {
                    AppLog.e("MicRecorder: Failed to set audio mode to MODE_IN_COMMUNICATION", e)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasBluetoothPermission) {
                AppLog.w("MicRecorder: Missing BLUETOOTH_CONNECT permission on API 31+. Falling back to legacy SCO.")
            }
            // Legacy path (API < 31 or missing BLUETOOTH_CONNECT permission on API 31+)
            // 1. Listen for SCO connection state
            scoReceiver = object : BroadcastReceiver() {
                private var connectingOrConnected = false
                override fun onReceive(context: Context, intent: Intent) {
                    val receiver = this
                    val state = intent.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, -1)
                    enqueueLifecycle {
                        if (scoReceiver !== receiver || attemptListener?.isCurrent() == false) return@enqueueLifecycle
                        when (state) {
                            AudioManager.SCO_AUDIO_STATE_CONNECTING -> connectingOrConnected = true
                            AudioManager.SCO_AUDIO_STATE_CONNECTED -> {
                                connectingOrConnected = true
                                val result = startRecording(MediaRecorder.AudioSource.MIC, preferredInput = preferredInput)
                                if (result != 0) attemptListener?.onMicCaptureFailed(result)
                            }
                            AudioManager.SCO_AUDIO_STATE_DISCONNECTED -> {
                                // Registration may deliver the initial sticky DISCONNECTED state.
                                if (connectingOrConnected) {
                                    attemptListener?.onMicCaptureFailed(ERROR_RECORDER_FAILED)
                                }
                            }
                        }
                    }
                }
            }

            ContextCompat.registerReceiver(context, scoReceiver, IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED), ContextCompat.RECEIVER_EXPORTED)

            // 2. Start SCO
            AppLog.i("MicRecorder: Starting Bluetooth SCO...")
            audioManager.startBluetoothSco()
            @Suppress("DEPRECATION")
            audioManager.isBluetoothScoOn = true
            // Capture starts inside the receiver once SCO connects, so all this path can report is
            // that the link was asked for.
            return 0
        }
    }

    /** Returns 0 once capture is running, or [ERROR_RECORDER_FAILED] if it never started. */
    private fun startRecording(source: Int, preferredInput: Any? = null): Int {
        try {
            // Legacy SCO can connect much later than Open and the foreground claim.
            if (!settings.useHeadUnitMicrophone) return ERROR_DISABLED
            if (audioRecord != null) return 0 // Already recording
            
            AppLog.i("MicRecorder: Initializing AudioRecord with source: ${getAudioSourceName(source)} ($source), SampleRate: $captureRateHz, BufferSize: $micBufferSize")
            audioRecord = AudioRecord(source, captureRateHz, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, micBufferSize)
            
            if (audioRecord?.state != AudioRecord.STATE_INITIALIZED) {
                AppLog.e("MicRecorder: Failed to initialize AudioRecord")
                return ERROR_RECORDER_FAILED
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && preferredInput != null) {
                applyPreferredDevice(audioRecord, preferredInput)
            }
            
            val audioSessionId = audioRecord?.audioSessionId ?: 0
            if (audioSessionId != 0) {
                try {
                    if (settings.micNoiseSuppressor && NoiseSuppressor.isAvailable()) {
                        ns = NoiseSuppressor.create(audioSessionId)
                        ns?.enabled = true
                        AppLog.i("MicRecorder: NoiseSuppressor: ${if (ns?.enabled == true) "ON" else "failed"}")
                    } else if (settings.micNoiseSuppressor) {
                        AppLog.i("MicRecorder: NoiseSuppressor: Unsupported on this device")
                    }
                    
                    if (settings.micAutoGainControl && AutomaticGainControl.isAvailable()) {
                        agc = AutomaticGainControl.create(audioSessionId)
                        agc?.enabled = true
                        AppLog.i("MicRecorder: AutomaticGainControl: ${if (agc?.enabled == true) "ON" else "failed"}")
                    } else if (settings.micAutoGainControl) {
                        AppLog.i("MicRecorder: AutomaticGainControl: Unsupported on this device")
                    }
                    
                    if (settings.micEchoCanceler && AcousticEchoCanceler.isAvailable()) {
                        aec = AcousticEchoCanceler.create(audioSessionId)
                        aec?.enabled = true
                        AppLog.i("MicRecorder: AcousticEchoCanceler: ${if (aec?.enabled == true) "ON" else "failed"}")
                    } else if (settings.micEchoCanceler) {
                        AppLog.i("MicRecorder: AcousticEchoCanceler: Unsupported on this device")
                    }
                } catch (e: Exception) {
                    AppLog.e("MicRecorder: Error initializing AudioFX", e)
                }
            }
            
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                registerRoutingListener(audioRecord)
            }
            audioRecord?.startRecording()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                logRoutedDevice(audioRecord)
            }

            val run = CaptureRun(audioRecord!!, source, micBufferSize, decimationFactor, listener)
            run.thread = Thread({
                requestAudioThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
                try {
                    while (activeCapture === run && run.listener?.isCurrent() != false) {
                        val result = micAudioRead(run)
                        if (result < 0) {
                            if (activeCapture === run) {
                                AppLog.e("MicRecorder: terminal capture read error $result")
                                run.listener?.onMicCaptureFailed(result)
                            }
                            break
                        }
                    }
                } catch (e: Exception) {
                    if (activeCapture === run) {
                        AppLog.e("MicRecorder: capture read failed", e)
                        run.listener?.onMicCaptureFailed(ERROR_RECORDER_FAILED)
                    }
                }
            }, "mic_audio")
            activeCapture = run
            run.thread.start()

            return 0
        } catch (e: Exception) {
            AppLog.e("MicRecorder: Error during startRecording", e)
            return ERROR_RECORDER_FAILED
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.N)
    private fun registerRoutingListener(record: AudioRecord?) {
        val target = record ?: return
        val listener = AudioRouting.OnRoutingChangedListener { routing ->
            val routed = runCatching { routing?.routedDevice }.getOrNull() ?: return@OnRoutingChangedListener
            AppLog.i("MicRecorder: routing changed -> '${routed.productName}' (type=${routed.type}, id=${routed.id})")
        }
        routingChangedListener = listener
        runCatching { target.addOnRoutingChangedListener(listener, null) }
            .onFailure { AppLog.w("MicRecorder: failed to add routing listener: ${it.message}") }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.N)
    private fun unregisterRoutingListener(record: AudioRecord?) {
        val listener = routingChangedListener as? AudioRouting.OnRoutingChangedListener ?: return
        routingChangedListener = null
        cleanup("routing listener") { record?.removeOnRoutingChangedListener(listener) }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.M)
    private fun applyPreferredDevice(record: AudioRecord?, deviceObj: Any) {
        val device = deviceObj as? AudioDeviceInfo ?: return
        val routed = runCatching { record?.setPreferredDevice(device) == true }.getOrDefault(false)
        AppLog.i("MicRecorder: setPreferredDevice('${device.productName}', type=${device.type}) -> $routed")
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.M)
    private fun logRoutedDevice(record: AudioRecord?, label: String = "active routed input device") {
        val routed = runCatching { record?.routedDevice }.getOrNull() ?: return
        AppLog.i("MicRecorder: $label: '${routed.productName}' (type=${routed.type}, id=${routed.id})")
    }

    private fun getAudioSourceName(source: Int): String {
        return when (source) {
            MediaRecorder.AudioSource.DEFAULT -> "DEFAULT"
            MediaRecorder.AudioSource.MIC -> "MIC"
            MediaRecorder.AudioSource.VOICE_UPLINK -> "VOICE_UPLINK"
            MediaRecorder.AudioSource.VOICE_DOWNLINK -> "VOICE_DOWNLINK"
            MediaRecorder.AudioSource.VOICE_CALL -> "VOICE_CALL"
            MediaRecorder.AudioSource.CAMCORDER -> "CAMCORDER"
            MediaRecorder.AudioSource.VOICE_RECOGNITION -> "VOICE_RECOGNITION"
            MediaRecorder.AudioSource.VOICE_COMMUNICATION -> "VOICE_COMMUNICATION"
            MediaRecorder.AudioSource.REMOTE_SUBMIX -> "REMOTE_SUBMIX"
            MediaRecorder.AudioSource.UNPROCESSED -> "UNPROCESSED"
            SOURCE_BLUETOOTH_SCO -> "BLUETOOTH_SCO"
            SOURCE_BLUETOOTH_VOICE -> "BLUETOOTH_VOICE"
            SOURCE_BLUETOOTH_CALL -> "BLUETOOTH_CALL"
            else -> "UNKNOWN ($source)"
        }
    }
}
