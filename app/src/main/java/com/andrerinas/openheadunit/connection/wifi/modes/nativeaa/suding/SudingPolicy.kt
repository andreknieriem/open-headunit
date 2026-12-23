package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.suding

import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.JoinRefusalPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.zjsocket.ZjSocketPolicy

/**
 * Pure decision logic for probing and driving Suding's `sdsdk816` external Bluetooth stack
 * (`/dev/rf_serial` + `/dev/socket/goc_rfcom`).
 *
 * Unlike ZJ's daemon, stock `sdsdk816` must not be probed by connecting and closing
 * `/dev/socket/goc_rfcom`: its IAP client thread loops on `poll()`/`read()` without exiting on
 * EOF (`read() == 0`), pinning a CPU core at 100% until reboot. Opening the control PTY
 * (`/dev/rf_serial`, backed by `sdsdk816`'s devpts master) alongside verifying the socket file
 * proves the daemon is live and reachable without spawning a zombie socket thread.
 */
object SudingPolicy {

    /** A connect that never returns is not an answer; the carrier closes the socket after this. */
    const val CONNECT_DEADLINE_MS = ZjSocketPolicy.CONNECT_DEADLINE_MS

    /** A refusal can be a daemon still starting, so it is asked again once it is this old. */
    const val NEGATIVE_MAX_AGE_MS = ZjSocketPolicy.NEGATIVE_MAX_AGE_MS

    /** Gap between retries when nothing is wrong; refused connects double from it. */
    const val BASE_RETRY_MS = 3_000L

    /** Ceiling of the gap after refused connects. */
    const val CONNECT_BACKOFF_CAP_MS = 30_000L

    enum class Action { ATTACH, WAIT, STOP }

    fun connects(outcome: ZjSocketPolicy.Outcome): Boolean = ZjSocketPolicy.connects(outcome)

    /**
     * Walks [socketPaths] in order; requires the control node [controlNodeExists] so a stray
     * socket cannot masquerade as Suding, verifies socket permissions via [canAccessSocket], and
     * verifies the live daemon via [probeControlNode] without dialing the RFCOMM socket.
     */
    fun probe(
        controlNodeExists: Boolean,
        socketPaths: List<String>,
        exists: (String) -> Boolean,
        probeControlNode: () -> ZjSocketPolicy.Outcome,
        canAccessSocket: (String) -> Boolean = { true }
    ): ZjSocketPolicy.Probe {
        if (!controlNodeExists) return ZjSocketPolicy.Probe(null, ZjSocketPolicy.Outcome.MISSING)
        var last = ZjSocketPolicy.Probe(null, ZjSocketPolicy.Outcome.MISSING)
        var controlOutcome: ZjSocketPolicy.Outcome? = null
        for (path in socketPaths) {
            if (!exists(path)) continue
            if (!canAccessSocket(path)) {
                last = ZjSocketPolicy.Probe(path, ZjSocketPolicy.Outcome.DENIED)
                continue
            }
            val outcome = controlOutcome ?: probeControlNode().also { controlOutcome = it }
            if (connects(outcome)) return ZjSocketPolicy.Probe(path, outcome)
            last = ZjSocketPolicy.Probe(path, outcome)
        }
        return last
    }

    /** A positive answer holds for the process; a negative one until it is [NEGATIVE_MAX_AGE_MS] old. */
    fun cachedAnswer(prior: ZjSocketPolicy.Verdict?, nowMs: Long): Boolean? =
        ZjSocketPolicy.cachedAnswer(prior, nowMs)

    /** Whether a fresh arming keeps [prior]; only a positive survives it. */
    fun keptAtArming(prior: ZjSocketPolicy.Verdict?): Boolean =
        ZjSocketPolicy.keptAtArming(prior)

    /**
     * The carrier's next step.
     *
     * Unlike ZJ's raw socket, `sdsdk816` expects the connected phone's 12-hex MAC on
     * `/dev/socket/goc_rfcom` and falls back to initiating an outbound CarPlay iAP2 connection if
     * AA RFCOMM is not actually connected. Therefore the carrier only attaches once `/dev/rf_serial`
     * has reported `AA` and a valid peer MAC.
     */
    fun decide(
        running: Boolean,
        sessionUp: Boolean,
        handshakeInFlight: Boolean,
        settling: Boolean,
        mayServe: Boolean,
        aaChannelOpen: Boolean,
        peerAddressAvailable: Boolean
    ): Action = when {
        !running -> Action.STOP
        sessionUp || handshakeInFlight || settling || !mayServe || !aaChannelOpen || !peerAddressAvailable ->
            Action.WAIT
        else -> Action.ATTACH
    }

    /** A cancelled handshake ends the carrier only when the carrier itself was stopped or cancelled. */
    fun cancellationEndsCarrier(stopped: Boolean, carrierActive: Boolean): Boolean =
        stopped || !carrierActive

    /** Probed once on the first ZBT refusal so a Suding unit skips ZBT's 30 s retry window. */
    fun probesDuringZbtWait(refusals: Int, sudingAnswer: Boolean?): Boolean =
        refusals == 1 && sudingAnswer == null

    /** A Suding socket that connects makes a ZBT refusal final. */
    fun endsZbtWait(refusals: Int, sudingConnects: Boolean?): Boolean =
        refusals >= 1 && sudingConnects == true

    /** The gap before the next attach; [count] is the join refusals or refused connects in a row. */
    fun retryDelayMs(afterServed: Boolean, count: Int): Long =
        if (afterServed) JoinRefusalPolicy.retryDelayMs(count, BASE_RETRY_MS)
        else minOf(BASE_RETRY_MS shl (count - 1).coerceIn(0, 6), CONNECT_BACKOFF_CAP_MS)
}
