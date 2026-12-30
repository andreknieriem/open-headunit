package com.andrerinas.openheadunit.phonecall

import com.andrerinas.openheadunit.connection.wifi.MacAddressPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeHandoffPolicy

/** What a hold has counted this session. [HandsFreeHold.begin] and [HandsFreeHold.end] both set [fresh]. */
data class HoldCounters(
    val connects: Int,
    val shortHolds: Int,
    val failuresInARow: Int,
    val lastConnectAt: Long
) {
    companion object {
        fun fresh() = HoldCounters(connects = 0, shortHolds = 0, failuresInARow = 0, lastConnectAt = 0L)
    }
}

/** The phone that took the credentials, and when ([SystemClock.elapsedRealtime]). */
data class PeerRecord(val address: String, val at: Long)

/**
 * Decisions for [HandsFreeHold]: whether to hold the phone's hands-free link, which phone, and
 * when to dial again. Pure, so the I/O class keeps no rule.
 */
object HandsFreeHoldPolicy {

    const val TICK_MS = 15_000L
    const val SHORT_HOLD_MS = 60_000L
    const val MAX_SHORT_HOLDS = 3
    const val MAX_CONNECTS = 10
    const val MAX_CONNECT_FAILURES = 3
    const val CALL_WAIT_MS = 2_000L
    private val CONNECT_RETRY_MS = longArrayOf(5_000L, 15_000L)

    const val NO_SESSION = -1L
    private const val MODE_IN_CALL = 2
    private const val MODE_IN_COMMUNICATION = 3
    private const val MODE_CALL_SCREENING = 4
    private const val MODE_CALL_REDIRECT_MAX = 6

    enum class Refusal(val text: String) {
        OFF("the setting is off"),
        SELF_MODE("this session runs on the unit itself"),
        NO_BLUETOOTH("Bluetooth is off or the app has no Bluetooth permission"),
        NO_ADDRESS("no phone address is known yet"),
        SEVERAL_PHONES("more than one phone has a hands-free link to this unit"),
        LINK_UNREADABLE("the hands-free links cannot be read"),
        NOT_BONDED("the phone is not paired with this unit")
    }

    enum class Source(val text: String) {
        NONE("no source"),
        HANDSHAKE_PEER("the Android Auto handshake"),
        HANDS_FREE_LINK("the hands-free link")
    }

    data class Target(val address: String?, val source: Source, val refusal: Refusal?)

    sealed class Step {
        data class Dial(val afterMs: Long) : Step()
        data class Stop(val reason: String) : Step()
    }

    fun decide(enabled: Boolean, selfMode: Boolean, canConnect: Boolean): Refusal? = when {
        !enabled -> Refusal.OFF
        selfMode -> Refusal.SELF_MODE
        !canConnect -> Refusal.NO_BLUETOOTH
        else -> null
    }

    /** The handshake peer when this session has one, else the one phone with a hands-free link. */
    fun target(sessionPeer: String?, handsFreePhones: Set<String>?, bonded: Set<String>): Target {
        val bondedSet = bonded.mapNotNull { MacAddressPolicy.parse(it, allowBare = true) }.toSet()
        val peer = MacAddressPolicy.parse(sessionPeer, allowBare = true)
        if (peer != null) return bondedTarget(peer, Source.HANDSHAKE_PEER, bondedSet)
        if (handsFreePhones == null) return refused(Refusal.LINK_UNREADABLE)
        val phones = handsFreePhones.mapNotNull { MacAddressPolicy.parse(it, allowBare = true) }.toSet()
        return when {
            phones.isEmpty() -> refused(Refusal.NO_ADDRESS)
            phones.size > 1 -> refused(Refusal.SEVERAL_PHONES)
            else -> bondedTarget(phones.first(), Source.HANDS_FREE_LINK, bondedSet)
        }
    }

    /** Only a Native wireless session reads the record, and only while the session it started can still form. */
    fun peerForSession(record: PeerRecord?, now: Long, nativeWireless: Boolean): String? =
        if (!nativeWireless) null
        else record?.takeIf { now - it.at in 0..NativeHandoffPolicy.MAX_SETTLE_MS }?.address

    /** Only a record older than the session that ended goes: a newer handshake made the rest. */
    fun recordAfterDisconnect(current: PeerRecord?, reachedSsl: Boolean, sessionStartedAt: Long): PeerRecord? =
        if (reachedSsl && current != null && current.at < sessionStartedAt) null else current

    /** A Native wireless session takes the record once; a session of another transport leaves it. */
    fun recordAfterTake(current: PeerRecord?, nativeWireless: Boolean): PeerRecord? =
        if (nativeWireless) null else current

    /** A conflated Connected, Disconnected, Connected still shows a new serial: the old hold must end. */
    fun isNewSession(heldSerial: Long, currentSerial: Long): Boolean = heldSerial != currentSerial

    private fun bondedTarget(address: String, source: Source, bonded: Set<String>) =
        // A connect to an unpaired device asks the user to pair.
        if (address in bonded) Target(address, source, null) else refused(Refusal.NOT_BONDED)

    private fun refused(refusal: Refusal) = Target(null, Source.NONE, refusal)

    /** [failuresInARow] and [connects] both count the attempt that just failed. */
    fun afterConnectFailed(failuresInARow: Int, connects: Int): Step = when {
        connects >= MAX_CONNECTS -> Step.Stop("the limit was reached")
        failuresInARow >= MAX_CONNECT_FAILURES -> Step.Stop("the connection failed $failuresInARow times in a row")
        else -> Step.Dial(CONNECT_RETRY_MS[(failuresInARow - 1).coerceIn(0, CONNECT_RETRY_MS.lastIndex)])
    }

    /** The short-hold count after a hold of [heldMs] ended: a hold of 60 s or more resets it. */
    fun shortHoldsAfter(heldMs: Long, shortHolds: Int): Int =
        if (heldMs < SHORT_HOLD_MS) shortHolds + 1 else 0

    /** [shortHolds] is the count before this event. */
    fun afterClientBack(heldMs: Long, shortHolds: Int, connects: Int): Step = when {
        connects >= MAX_CONNECTS -> Step.Stop("the limit was reached")
        shortHoldsAfter(heldMs, shortHolds) >= MAX_SHORT_HOLDS ->
            Step.Stop("this unit took the phone back $MAX_SHORT_HOLDS times in a row")
        else -> Step.Dial(0)
    }

    /**
     * False while the audio mode shows a call (2 to 6): a dial then could move the call's audio.
     * Mode 3 or 4 is no call when our own microphone holds it.
     */
    fun mayDial(audioMode: Int, appHoldsCommunicationMode: Boolean): Boolean = when (audioMode) {
        MODE_IN_COMMUNICATION, MODE_CALL_SCREENING -> appHoldsCommunicationMode
        in MODE_IN_CALL..MODE_CALL_REDIRECT_MAX -> false
        else -> true
    }
}
