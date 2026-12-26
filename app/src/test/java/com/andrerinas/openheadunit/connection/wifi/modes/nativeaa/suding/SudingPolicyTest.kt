package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.suding

import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.JoinRefusalPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.suding.SudingPolicy.Action
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.zjsocket.ZjSocketPolicy
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.zjsocket.ZjSocketPolicy.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SudingPolicyTest {

    @Test
    fun `probe requires control node before checking socket or opening control PTY`() {
        var probedControl = false
        var checkedSocket = false
        val result = SudingPolicy.probe(
            controlNodeExists = false,
            socketPaths = listOf("/dev/socket/goc_rfcom"),
            exists = { true },
            probeControlNode = { probedControl = true; Outcome.CONNECTS },
            canAccessSocket = { checkedSocket = true; true }
        )
        assertFalse(probedControl)
        assertFalse(checkedSocket)
        assertEquals(ZjSocketPolicy.Probe(null, Outcome.MISSING), result)
    }

    @Test
    fun `probe succeeds via control PTY when socket exists and is accessible`() {
        var controlProbes = 0
        val result = SudingPolicy.probe(
            controlNodeExists = true,
            socketPaths = listOf("/dev/socket/goc_rfcom"),
            exists = { it == "/dev/socket/goc_rfcom" },
            probeControlNode = { controlProbes++; Outcome.CONNECTS },
            canAccessSocket = { it == "/dev/socket/goc_rfcom" }
        )
        assertEquals(1, controlProbes)
        assertEquals(ZjSocketPolicy.Probe("/dev/socket/goc_rfcom", Outcome.CONNECTS), result)
        assertTrue(SudingPolicy.connects(result.outcome))
    }

    @Test
    fun `probe skips control PTY open when no socket file exists`() {
        var probedControl = false
        val result = SudingPolicy.probe(
            controlNodeExists = true,
            socketPaths = listOf("/dev/socket/goc_rfcom"),
            exists = { false },
            probeControlNode = { probedControl = true; Outcome.CONNECTS }
        )
        assertFalse(probedControl)
        assertEquals(ZjSocketPolicy.Probe(null, Outcome.MISSING), result)
    }

    @Test
    fun `probe reports denied when socket file is not accessible without opening control PTY`() {
        var probedControl = false
        val result = SudingPolicy.probe(
            controlNodeExists = true,
            socketPaths = listOf("/dev/socket/goc_rfcom"),
            exists = { true },
            probeControlNode = { probedControl = true; Outcome.CONNECTS },
            canAccessSocket = { false }
        )
        assertFalse(probedControl)
        assertEquals(ZjSocketPolicy.Probe("/dev/socket/goc_rfcom", Outcome.DENIED), result)
        assertFalse(SudingPolicy.connects(result.outcome))
    }

    @Test
    fun `probe propagates control PTY failure and only opens control PTY once across paths`() {
        var controlProbes = 0
        val result = SudingPolicy.probe(
            controlNodeExists = true,
            socketPaths = listOf("/dev/socket/goc_rfcom", "/dev/socket/goc_rfcom_alt"),
            exists = { true },
            probeControlNode = { controlProbes++; Outcome.REFUSED },
            canAccessSocket = { true }
        )
        assertEquals(1, controlProbes)
        assertEquals(ZjSocketPolicy.Probe("/dev/socket/goc_rfcom_alt", Outcome.REFUSED), result)
        assertFalse(SudingPolicy.connects(result.outcome))
    }

    @Test
    fun `probe falls back to next accessible socket path when first is denied`() {
        var controlProbes = 0
        val result = SudingPolicy.probe(
            controlNodeExists = true,
            socketPaths = listOf("/dev/socket/denied", "/dev/socket/goc_rfcom"),
            exists = { true },
            probeControlNode = { controlProbes++; Outcome.CONNECTS },
            canAccessSocket = { it == "/dev/socket/goc_rfcom" }
        )
        assertEquals(1, controlProbes)
        assertEquals(ZjSocketPolicy.Probe("/dev/socket/goc_rfcom", Outcome.CONNECTS), result)
        assertTrue(SudingPolicy.connects(result.outcome))
    }

    private fun decide(
        running: Boolean = true,
        sessionUp: Boolean = false,
        handshakeInFlight: Boolean = false,
        settling: Boolean = false,
        mayServe: Boolean = true,
        aaChannelOpen: Boolean = true,
        peerAddressAvailable: Boolean = true
    ) = SudingPolicy.decide(running, sessionUp, handshakeInFlight, settling, mayServe, aaChannelOpen, peerAddressAvailable)

    @Test
    fun `carrier attaches only when AA channel is open and peer MAC is known`() {
        assertEquals(Action.ATTACH, decide())
        assertEquals(Action.WAIT, decide(aaChannelOpen = false))
        assertEquals(Action.WAIT, decide(peerAddressAvailable = false))
        assertEquals(Action.WAIT, decide(sessionUp = true))
        assertEquals(Action.WAIT, decide(handshakeInFlight = true))
        assertEquals(Action.WAIT, decide(settling = true))
        assertEquals(Action.WAIT, decide(mayServe = false))
        assertEquals(Action.STOP, decide(running = false))
    }

    @Test
    fun `suding socket probes once at first ZBT refusal and ends wait on connect`() {
        assertTrue(SudingPolicy.probesDuringZbtWait(refusals = 1, sudingAnswer = null))
        assertFalse(SudingPolicy.probesDuringZbtWait(refusals = 2, sudingAnswer = null))
        assertFalse(SudingPolicy.probesDuringZbtWait(refusals = 1, sudingAnswer = false))
        assertFalse(SudingPolicy.probesDuringZbtWait(refusals = 1, sudingAnswer = true))

        assertTrue(SudingPolicy.endsZbtWait(refusals = 1, sudingConnects = true))
        assertFalse(SudingPolicy.endsZbtWait(refusals = 0, sudingConnects = true))
        assertFalse(SudingPolicy.endsZbtWait(refusals = 1, sudingConnects = false))
        assertFalse(SudingPolicy.endsZbtWait(refusals = 1, sudingConnects = null))
    }

    @Test
    fun `retry backoff matches join refusals after serving and doubles on refused connects`() {
        for (refusals in 0..5) {
            assertEquals(
                JoinRefusalPolicy.retryDelayMs(refusals, SudingPolicy.BASE_RETRY_MS),
                SudingPolicy.retryDelayMs(afterServed = true, count = refusals)
            )
        }
        assertEquals(3_000L, SudingPolicy.retryDelayMs(afterServed = false, count = 1))
        assertEquals(6_000L, SudingPolicy.retryDelayMs(afterServed = false, count = 2))
        assertEquals(12_000L, SudingPolicy.retryDelayMs(afterServed = false, count = 3))
        assertEquals(24_000L, SudingPolicy.retryDelayMs(afterServed = false, count = 4))
        assertEquals(SudingPolicy.CONNECT_BACKOFF_CAP_MS, SudingPolicy.retryDelayMs(afterServed = false, count = 5))
    }

    @Test
    fun `cancellation ends carrier only when stopped or inactive`() {
        assertFalse(SudingPolicy.cancellationEndsCarrier(stopped = false, carrierActive = true))
        assertTrue(SudingPolicy.cancellationEndsCarrier(stopped = true, carrierActive = true))
        assertTrue(SudingPolicy.cancellationEndsCarrier(stopped = false, carrierActive = false))
    }

    @Test
    fun `carrier connect failures invalidate cached probe once threshold is reached`() {
        assertFalse(SudingPolicy.invalidatesProbeOnFailures(0))
        assertFalse(SudingPolicy.invalidatesProbeOnFailures(1))
        assertFalse(
            SudingPolicy.invalidatesProbeOnFailures(
                SudingPolicy.CARRIER_REFUSALS_BEFORE_INVALIDATE - 1
            )
        )
        assertTrue(
            SudingPolicy.invalidatesProbeOnFailures(SudingPolicy.CARRIER_REFUSALS_BEFORE_INVALIDATE)
        )
        assertTrue(
            SudingPolicy.invalidatesProbeOnFailures(
                SudingPolicy.CARRIER_REFUSALS_BEFORE_INVALIDATE + 1
            )
        )
    }

    @Test
    fun `carrier denial holds cached answer false across armings while transient refusal expires`() {
        val refused = ZjSocketPolicy.Verdict(connects = false, atMs = 1_000L)
        assertEquals(false, SudingPolicy.cachedAnswer(refused, nowMs = 2_000L))
        assertEquals(
            null,
            SudingPolicy.cachedAnswer(refused, nowMs = 1_000L + SudingPolicy.NEGATIVE_MAX_AGE_MS),
        )
        assertFalse(SudingPolicy.keptAtArming(refused))

        val positive = ZjSocketPolicy.Verdict(connects = true, atMs = 1_000L)
        assertEquals(
            false,
            SudingPolicy.cachedAnswer(
                positive,
                nowMs = 1_000L + SudingPolicy.NEGATIVE_MAX_AGE_MS,
                carrierDenied = true,
            ),
        )
        assertTrue(SudingPolicy.keptAtArming(refused, carrierDenied = true))
    }
}
