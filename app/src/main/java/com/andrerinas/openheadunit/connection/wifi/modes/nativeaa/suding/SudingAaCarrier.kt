package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.suding

import android.net.LocalSocket
import android.os.SystemClock
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.ExternalModuleCarrier
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.HandshakeLink
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.hct.HctLocalSocket
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.zjsocket.ZjSocketConnector
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.zjsocket.ZjSocketPolicy
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.ExternalBtPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.RandomAccessFile

/**
 * Runs the Android Auto wireless handshake over Suding's `sdsdk816` Bluetooth stack
 * (`/dev/rf_serial` for AT state events + `/dev/socket/goc_rfcom` for raw RFCOMM frames).
 *
 * Lifecycle on Suding `sdsdk816` hardware (`/dev/ttyHS1`):
 * 1. Open `/dev/rf_serial` (`-> /dev/pts/N`), drain any stale buffered lines accumulated while no
 *    reader was attached, then query `AT#VE\r\n` (local BT MAC), `AT#QI\r\n` (current phone and
 *    AA RFCOMM state — answered only when AA or iAP2 RFCOMM is already active), and `AT#QV\r\n`
 *    (module firmware version for diagnostics) as separate writes.
 * 2. When `/dev/rf_serial` reports `JH<12 hex>` + `AA` (either from `AT#QI` or unsolicited when
 *    the phone connects), connect `/dev/socket/goc_rfcom`, write the 12-byte uppercase hex phone
 *    MAC preamble, pause briefly so `sdsdk816` reads the 12-byte command cleanly before WPP frames
 *    arrive, and hand the resulting transparent RFCOMM stream to [serve].
 */
class SudingAaCarrier(
    private val controlNodePath: String = ExternalBtPolicy.SUDING_CONTROL_NODE,
    private val socketPath: String = ExternalBtPolicy.SUDING_RFCOMM_SOCKET,
    private val serve: suspend (HandshakeLink) -> Unit,
    private val isRunning: () -> Boolean,
    private val isSessionConnected: () -> Boolean,
    private val isHandshakeInFlight: () -> Boolean,
    private val isSettling: () -> Boolean,
    private val mayServeHandshake: () -> Boolean,
    private val onPhoneEvidence: () -> Unit,
    private val onLocalAddress: (String) -> Unit,
    private val servedRefusals: () -> Int,
    private val stockSpeedPlayEnabled: () -> Boolean = { false },
    private val onConnectFailuresExhausted: (ZjSocketPolicy.Outcome) -> Unit = {
        SudingProbe.noteCarrierConnectFailed(it)
    },
) : ExternalModuleCarrier {

    companion object {
        private const val POLL_INTERVAL_MS = 250L
        private const val WAKE_CHECK_MS = 250L
        private const val INITIAL_DRAIN_MS = 300L
        private const val AT_COMMAND_GAP_MS = 150L
        private const val ATTACH_SETTLE_MS = 100L
        private const val CONTROL_REOPEN_DELAY_MS = 3_000L
    }

    @Volatile private var stopped = false
    @Volatile private var carrierJob: Job? = null
    @Volatile private var activeSocket: LocalSocket? = null
    @Volatile private var controlFile: RandomAccessFile? = null
    @Volatile private var controlOut: OutputStream? = null
    private val controlWriteLock = Any()

    @Volatile private var phoneAddress: String? = null
    @Volatile private var phoneRawHex: String? = null
    @Volatile private var phoneName: String? = null
    @Volatile private var aaChannelOpen = false
    @Volatile private var dialNow = false
    @Volatile private var wakeNoteLogged = false

    private var attempts = 0
    private var refusedConnects = 0
    private var probeInvalidated = false

    /** `sdsdk816` advertises the AA RFCOMM UUID on its own; `requestWake` only re-queries `AT#QI`. */
    override val sendsWake: Boolean get() = false

    override val rearmsWithoutAndroidRadio: Boolean get() = true

    override fun requestWake(userAsked: Boolean) {
        if (!wakeNoteLogged) {
            wakeNoteLogged = true
            AppLog.i(
                "NativeAA: [Suding] the module brings the phone's AA RFCOMM link up by itself; " +
                    "querying current status."
            )
        }
        if (userAsked) {
            dialNow = true
            Thread({ sendAtCommand(SudingAtLine.CMD_QUERY_INFO) }, "NativeAa-SudingQuery").apply {
                isDaemon = true
                start()
            }
        }
    }

    suspend fun run() {
        carrierJob = currentCoroutineContext()[Job]
        AppLog.i("NativeAA: [Suding] Carrier started (control=$controlNodePath, socket=$socketPath)")
        if (stockSpeedPlayEnabled()) {
            AppLog.w(
                "NativeAA: [Suding] com.suding.speedplay is enabled; if it runs at the same time it may " +
                    "read the same $controlNodePath channel. Disable or stop SpeedPlay/AutoKit if handshakes stall."
            )
        }
        val controlThread = Thread({ runControlLoop() }, "NativeAa-SudingControl").apply {
            isDaemon = true
            start()
        }
        try {
            serveUntilStopped()
        } finally {
            closeControlChannel()
            controlThread.interrupt()
            AppLog.i("NativeAA: [Suding] Carrier stopped after $attempts handshake attempt(s).")
        }
    }

    private fun runControlLoop() {
        var missingLogged = false
        while (running()) {
            if (!File(controlNodePath).exists()) {
                if (!missingLogged) {
                    AppLog.w(
                        "NativeAA: [Suding] Control node $controlNodePath does not exist yet. Waiting..."
                    )
                    missingLogged = true
                }
                sleepQuietly(CONTROL_REOPEN_DELAY_MS)
                continue
            }
            missingLogged = false
            var rf: RandomAccessFile? = null
            try {
                rf = RandomAccessFile(controlNodePath, "rw")
                controlFile = rf
                val rfIn = FileInputStream(rf.fd)
                val rfOut = FileOutputStream(rf.fd)
                controlOut = rfOut

                drainStaleBytes(rfIn)
                // Send AT#VE, AT#QI, and AT#QV as separate writes: sdsdk816 parses one command per read().
                // Query AT#QV last so an already-open AA RFCOMM session replies to AT#QI without extra delay.
                sendAtCommand(SudingAtLine.CMD_QUERY_LOCAL_ADDRESS)
                sleepQuietly(AT_COMMAND_GAP_MS)
                if (!running()) break
                sendAtCommand(SudingAtLine.CMD_QUERY_INFO)
                sleepQuietly(AT_COMMAND_GAP_MS)
                if (!running()) break
                sendAtCommand(SudingAtLine.CMD_QUERY_VERSION)

                val reader = BufferedReader(InputStreamReader(rfIn, Charsets.US_ASCII))
                while (running()) {
                    val line = reader.readLine() ?: break
                    handleControlLine(line)
                }
            } catch (e: Exception) {
                if (running()) {
                    AppLog.w(
                        "NativeAA: [Suding] Control loop on $controlNodePath ended: " +
                            "${e.javaClass.simpleName}: ${e.message}"
                    )
                }
            } finally {
                controlOut = null
                if (controlFile === rf) controlFile = null
                try { rf?.close() } catch (_: Exception) {}
                aaChannelOpen = false
                activeSocket?.let { HctLocalSocket.close(it) }
            }
            if (running()) sleepQuietly(CONTROL_REOPEN_DELAY_MS)
        }
    }

    private fun drainStaleBytes(rfIn: FileInputStream) {
        val until = SystemClock.elapsedRealtime() + INITIAL_DRAIN_MS
        val buf = ByteArray(4096)
        var drained = 0
        while (running() && SystemClock.elapsedRealtime() < until) {
            val avail = try { rfIn.available() } catch (_: Exception) { 0 }
            if (avail > 0) {
                val n = try { rfIn.read(buf, 0, minOf(buf.size, avail)) } catch (_: Exception) { -1 }
                if (n <= 0) break
                drained += n
            } else {
                sleepQuietly(20L)
            }
        }
        if (drained > 0) {
            AppLog.d("NativeAA: [Suding] Drained $drained stale byte(s) from $controlNodePath.")
        }
    }

    private fun handleControlLine(line: String) {
        when (val event = SudingAtLine.parse(line)) {
            SudingAtLine.Event.BluetoothConnected -> {
                AppLog.d("NativeAA: [Suding] Phone Bluetooth connected (IB).")
            }
            SudingAtLine.Event.BluetoothDisconnected -> {
                AppLog.i("NativeAA: [Suding] Phone Bluetooth disconnected (IA).")
                aaChannelOpen = false
                phoneAddress = null
                phoneRawHex = null
                phoneName = null
                activeSocket?.let { HctLocalSocket.close(it) }
            }
            is SudingAtLine.Event.PhoneLinked -> {
                phoneAddress = event.address
                phoneRawHex = event.rawHex
                AppLog.i("NativeAA: [Suding] Phone linked on module: ${event.address}")
            }
            is SudingAtLine.Event.PhoneName -> {
                phoneName = event.name
                AppLog.d("NativeAA: [Suding] Phone name: ${event.name}")
            }
            is SudingAtLine.Event.LocalAddress -> {
                AppLog.i("NativeAA: [Suding] Local module Bluetooth address: ${event.address}")
                onLocalAddress(event.address)
            }
            is SudingAtLine.Event.LocalName -> {
                AppLog.d("NativeAA: [Suding] Local module Bluetooth name: ${event.name}")
            }
            is SudingAtLine.Event.FirmwareVersion -> {
                AppLog.i("NativeAA: [Suding] Module firmware version: ${event.version}")
            }
            SudingAtLine.Event.ChannelOpened -> {
                AppLog.i("NativeAA: [Suding] Phone opened Wireless Android Auto RFCOMM channel (AA).")
                activeSocket?.let { HctLocalSocket.close(it) }
                aaChannelOpen = true
                dialNow = true
                onPhoneEvidence()
            }
            SudingAtLine.Event.ChannelClosed -> {
                AppLog.i("NativeAA: [Suding] Phone closed Wireless Android Auto RFCOMM channel (SS).")
                aaChannelOpen = false
                activeSocket?.let { HctLocalSocket.close(it) }
            }
            SudingAtLine.Event.IapConnected -> {
                AppLog.d("NativeAA: [Suding] Module reported iAP2 channel opened (SV).")
            }
            SudingAtLine.Event.SdpUuidFrame,
            SudingAtLine.Event.DataEcho -> Unit
            is SudingAtLine.Event.Other -> {
                if (event.line.isNotEmpty()) AppLog.d("NativeAA: [Suding] [RX] ${event.line}")
            }
        }
    }

    private fun sendAtCommand(command: String) {
        synchronized(controlWriteLock) {
            val out = controlOut ?: return
            try {
                out.write(command.toByteArray(Charsets.US_ASCII))
                out.flush()
            } catch (e: Exception) {
                AppLog.d("NativeAA: [Suding] AT write (${command.trim()}) failed: ${e.message}")
            }
        }
    }

    private suspend fun serveUntilStopped() {
        var socketMissingLogged = false
        while (true) {
            val currentHex = phoneRawHex
            when (
                SudingPolicy.decide(
                    running = running(),
                    sessionUp = isSessionConnected(),
                    handshakeInFlight = isHandshakeInFlight(),
                    settling = isSettling(),
                    mayServe = mayServeHandshake(),
                    aaChannelOpen = aaChannelOpen,
                    peerAddressAvailable = SudingAtLine.formatAttachPreamble(currentHex) != null
                )
            ) {
                SudingPolicy.Action.STOP -> break
                SudingPolicy.Action.WAIT -> {
                    delay(POLL_INTERVAL_MS)
                    continue
                }
                SudingPolicy.Action.ATTACH -> Unit
            }
            dialNow = false
            val preamble = SudingAtLine.formatAttachPreamble(phoneRawHex) ?: continue
            if (!File(socketPath).exists()) {
                if (!socketMissingLogged) {
                    AppLog.w("NativeAA: [Suding] Socket $socketPath does not exist yet. Waiting...")
                    socketMissingLogged = true
                }
                delay(POLL_INTERVAL_MS)
                continue
            }
            socketMissingLogged = false

            val attempt = ZjSocketConnector.connect(socketPath, SudingPolicy.CONNECT_DEADLINE_MS)
            val socket = attempt.socket
            if (socket == null) {
                refusedConnects++
                if (SudingPolicy.invalidatesProbeOnFailures(refusedConnects) && !probeInvalidated) {
                    probeInvalidated = true
                    onConnectFailuresExhausted(attempt.outcome)
                }
                val gap = SudingPolicy.retryDelayMs(afterServed = false, count = refusedConnects)
                val line = "NativeAA: [Suding] connect to $socketPath failed " +
                    "(${attempt.outcome}: ${attempt.detail}); next try in ${gap}ms"
                if (refusedConnects == 1) AppLog.i(line) else AppLog.d(line)
                pause(gap)
                continue
            }
            refusedConnects = 0
            probeInvalidated = false
            attempts++
            activeSocket = socket
            val peerAddr = phoneAddress
            val peerLabel = phoneName
            try {
                socket.outputStream.write(preamble)
                socket.outputStream.flush()
                // Let sdsdk816 read the 12-byte MAC command on its own before WPP frames follow.
                delay(ATTACH_SETTLE_MS)
                if (!running() || !aaChannelOpen) continue
                AppLog.i(
                    "NativeAA: [Suding] Attached $socketPath for ${peerLabel ?: "phone"}" +
                        "${peerAddr?.let { " ($it)" } ?: ""} (attempt #$attempts)"
                )
                serve(SudingHandshakeLink(socket, peerLabel, peerAddr))
            } catch (e: CancellationException) {
                if (SudingPolicy.cancellationEndsCarrier(stopped, currentCoroutineContext().isActive)) throw e
                AppLog.i(
                    "NativeAA: [Suding] handshake was cancelled; the carrier keeps watching for the next drive."
                )
            } catch (e: Exception) {
                AppLog.w("NativeAA: [Suding] handshake ended with ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                HctLocalSocket.close(socket)
                if (activeSocket === socket) activeSocket = null
            }
            pause(SudingPolicy.retryDelayMs(afterServed = true, count = servedRefusals()))
        }
    }

    private fun closeControlChannel() {
        controlOut = null
        val rf = controlFile
        controlFile = null
        try { rf?.close() } catch (_: Exception) {}
    }

    override fun close() {
        stopped = true
        aaChannelOpen = false
        activeSocket?.let { HctLocalSocket.close(it) }
        closeControlChannel()
    }

    private fun running(): Boolean = !stopped && isRunning() && carrierJob?.isActive != false

    private fun sleepQuietly(ms: Long) {
        try { Thread.sleep(ms) } catch (_: InterruptedException) {}
    }

    private suspend fun pause(ms: Long) {
        val until = SystemClock.elapsedRealtime() + ms
        while (running() && !dialNow && SystemClock.elapsedRealtime() < until) {
            delay(minOf(WAKE_CHECK_MS, maxOf(1L, until - SystemClock.elapsedRealtime())))
        }
    }
}
