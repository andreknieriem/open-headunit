package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.suding

import android.os.SystemClock
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.zjsocket.ZjSocketPolicy
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.ExternalBtPolicy
import java.io.File
import java.io.RandomAccessFile

/**
 * The reachability answer for Suding's `sdsdk816` stack (`/dev/rf_serial` +
 * `/dev/socket/goc_rfcom`).
 *
 * [answer] is the only read a UI path may make and never opens device nodes; [measure] verifies
 * that `/dev/socket/goc_rfcom` is present and accessible and that `/dev/rf_serial` opens cleanly
 * for read/write (proving `sdsdk816`'s devpts master is alive), running on the IO dispatcher at
 * bring-up. It deliberately does NOT connect-and-close `/dev/socket/goc_rfcom`: stock `sdsdk816`'s
 * IAP socket reader thread never exits on EOF (`read() == 0`), so closing a probe socket leaves it
 * spinning at 100% CPU until reboot.
 */
object SudingProbe {

    @Volatile private var verdict: ZjSocketPolicy.Verdict? = null
    @Volatile private var connectedPath: String? = null

    private fun exists(path: String): Boolean = try { File(path).exists() } catch (e: Exception) { false }

    private fun canAccessSocket(path: String): Boolean = try {
        val file = File(path)
        file.canRead() && file.canWrite()
    } catch (_: Exception) {
        false
    }

    /** False when the control node or socket file is absent, else the cached answer; null = unmeasured. */
    fun answer(): Boolean? {
        if (!exists(ExternalBtPolicy.SUDING_CONTROL_NODE) ||
            ExternalBtPolicy.SUDING_SOCKET_PATHS.none { exists(it) }
        ) {
            return false
        }
        return SudingPolicy.cachedAnswer(verdict, SystemClock.elapsedRealtime())
    }

    /** The socket the carrier dials: the one that probed reachable, else the first present, else the first. */
    fun path(): String = connectedPath
        ?: ExternalBtPolicy.SUDING_SOCKET_PATHS.firstOrNull { exists(it) }
        ?: ExternalBtPolicy.SUDING_SOCKET_PATHS.first()

    /** Verifies `/dev/rf_serial` + socket accessibility without dialing `/dev/socket/goc_rfcom`. */
    fun measure(): ZjSocketPolicy.Probe {
        var detail: String? = null
        val result = SudingPolicy.probe(
            controlNodeExists = exists(ExternalBtPolicy.SUDING_CONTROL_NODE),
            socketPaths = ExternalBtPolicy.SUDING_SOCKET_PATHS,
            exists = ::exists,
            probeControlNode = {
                try {
                    RandomAccessFile(ExternalBtPolicy.SUDING_CONTROL_NODE, "rw").use { }
                    ZjSocketPolicy.Outcome.CONNECTS
                } catch (e: Exception) {
                    detail = e.message
                    ZjSocketPolicy.failureOutcome(e.message)
                }
            },
            canAccessSocket = { path ->
                val accessible = canAccessSocket(path)
                if (!accessible) detail = "socket not readable/writable"
                accessible
            }
        )
        val connects = SudingPolicy.connects(result.outcome)
        verdict = ZjSocketPolicy.Verdict(connects, SystemClock.elapsedRealtime())
        connectedPath = result.path.takeIf { connects }
        val shown = result.path ?: ExternalBtPolicy.SUDING_RFCOMM_SOCKET
        AppLog.i("NativeAA: [Suding] probe $shown: ${result.outcome}" + (detail?.let { " ($it)" } ?: ""))
        return result
    }

    /** A fresh arming keeps a positive answer and asks a negative one again. */
    fun beginArming() {
        if (!SudingPolicy.keptAtArming(verdict)) forgetNegative()
    }

    fun forgetNegative() {
        if (verdict?.connects == false) verdict = null
    }
}
