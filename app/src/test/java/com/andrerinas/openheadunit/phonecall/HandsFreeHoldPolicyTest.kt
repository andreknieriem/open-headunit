package com.andrerinas.openheadunit.phonecall

import com.andrerinas.openheadunit.phonecall.HandsFreeHoldPolicy.Refusal
import com.andrerinas.openheadunit.phonecall.HandsFreeHoldPolicy.Source
import com.andrerinas.openheadunit.phonecall.HandsFreeHoldPolicy.Step
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeHandoffPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandsFreeHoldPolicyTest {

    private val phone = "AA:BB:CC:DD:EE:01"
    private val other = "AA:BB:CC:DD:EE:02"

    // decide

    @Test
    fun `off refuses`() {
        assertEquals(Refusal.OFF, HandsFreeHoldPolicy.decide(enabled = false, selfMode = false, canConnect = true))
    }

    @Test
    fun `self mode refuses because the phone is this device`() {
        assertEquals(Refusal.SELF_MODE, HandsFreeHoldPolicy.decide(enabled = true, selfMode = true, canConnect = true))
    }

    @Test
    fun `no bluetooth permission or adapter refuses`() {
        assertEquals(Refusal.NO_BLUETOOTH, HandsFreeHoldPolicy.decide(enabled = true, selfMode = false, canConnect = false))
    }

    @Test
    fun `on with everything allows`() {
        assertNull(HandsFreeHoldPolicy.decide(enabled = true, selfMode = false, canConnect = true))
    }

    // target

    @Test
    fun `a bonded handshake peer is the target`() {
        val t = HandsFreeHoldPolicy.target(phone, null, setOf(phone))
        assertEquals(phone, t.address)
        assertEquals(Source.HANDSHAKE_PEER, t.source)
        assertNull(t.refusal)
    }

    @Test
    fun `an unbonded handshake peer is refused`() {
        val t = HandsFreeHoldPolicy.target(phone, setOf(phone), setOf(other))
        assertNull(t.address)
        assertEquals(Refusal.NOT_BONDED, t.refusal)
    }

    @Test
    fun `no peer and one hands-free phone targets that phone`() {
        val t = HandsFreeHoldPolicy.target(null, setOf(phone), setOf(phone))
        assertEquals(phone, t.address)
        assertEquals(Source.HANDS_FREE_LINK, t.source)
    }

    @Test
    fun `no peer and two hands-free phones is refused`() {
        val t = HandsFreeHoldPolicy.target(null, setOf(phone, other), setOf(phone, other))
        assertNull(t.address)
        assertEquals(Refusal.SEVERAL_PHONES, t.refusal)
    }

    @Test
    fun `no peer and an unreadable list is refused`() {
        val t = HandsFreeHoldPolicy.target(null, null, setOf(phone))
        assertEquals(Refusal.LINK_UNREADABLE, t.refusal)
    }

    @Test
    fun `no peer and an empty list has no address`() {
        val t = HandsFreeHoldPolicy.target(null, emptySet(), setOf(phone))
        assertEquals(Refusal.NO_ADDRESS, t.refusal)
    }

    @Test
    fun `the peer wins over a different single hands-free phone`() {
        val t = HandsFreeHoldPolicy.target(phone, setOf(other), setOf(phone, other))
        assertEquals(phone, t.address)
        assertEquals(Source.HANDSHAKE_PEER, t.source)
    }

    @Test
    fun `a masked peer is not an address and falls back to the link`() {
        val t = HandsFreeHoldPolicy.target("02:00:00:00:00:00", setOf(phone), setOf(phone))
        assertEquals(phone, t.address)
        assertEquals(Source.HANDS_FREE_LINK, t.source)
    }

    @Test
    fun `a lower-case peer matches an upper-case bond`() {
        val t = HandsFreeHoldPolicy.target(phone.lowercase(), null, setOf(phone))
        assertEquals(phone, t.address)
    }

    @Test
    fun `a single hands-free phone that is not bonded is refused`() {
        val t = HandsFreeHoldPolicy.target(null, setOf(phone), emptySet())
        assertEquals(Refusal.NOT_BONDED, t.refusal)
    }

    // afterConnectFailed

    @Test
    fun `the first two connect failures retry after 5 s then 15 s`() {
        assertEquals(Step.Dial(5_000), HandsFreeHoldPolicy.afterConnectFailed(1, 1))
        assertEquals(Step.Dial(15_000), HandsFreeHoldPolicy.afterConnectFailed(2, 2))
    }

    @Test
    fun `the third failure in a row stops`() {
        assertTrue(HandsFreeHoldPolicy.afterConnectFailed(3, 3) is Step.Stop)
    }

    @Test
    fun `the tenth connect stops whatever the failures`() {
        assertTrue(HandsFreeHoldPolicy.afterConnectFailed(1, HandsFreeHoldPolicy.MAX_CONNECTS) is Step.Stop)
    }

    // afterClientBack

    @Test
    fun `a hold under 60 s counts short and a hold of 60 s resets`() {
        assertEquals(1, HandsFreeHoldPolicy.shortHoldsAfter(59_999, 0))
        assertEquals(3, HandsFreeHoldPolicy.shortHoldsAfter(1_000, 2))
        assertEquals(0, HandsFreeHoldPolicy.shortHoldsAfter(60_000, 2))
    }

    @Test
    fun `a client back after a long hold dials again at once`() {
        assertEquals(Step.Dial(0), HandsFreeHoldPolicy.afterClientBack(60_000, 2, 4))
    }

    @Test
    fun `a client back after a short hold dials again until three in a row`() {
        assertEquals(Step.Dial(0), HandsFreeHoldPolicy.afterClientBack(59_000, 0, 1))
        assertEquals(Step.Dial(0), HandsFreeHoldPolicy.afterClientBack(59_000, 1, 2))
        assertTrue(HandsFreeHoldPolicy.afterClientBack(59_000, 2, 3) is Step.Stop)
    }

    @Test
    fun `the tenth connect stops a client-back dial`() {
        assertTrue(HandsFreeHoldPolicy.afterClientBack(120_000, 0, HandsFreeHoldPolicy.MAX_CONNECTS) is Step.Stop)
    }

    // calls

    @Test
    fun `no dial while the audio mode shows a call`() {
        for (mode in listOf(2, 3, 4, 5, 6)) {
            assertFalse("mode $mode", HandsFreeHoldPolicy.mayDial(mode, appHoldsCommunicationMode = false))
        }
    }

    @Test
    fun `a dial runs in the normal, ringtone and unknown modes`() {
        for (mode in listOf(-2, -1, 0, 1, 7)) {
            assertTrue("mode $mode", HandsFreeHoldPolicy.mayDial(mode, appHoldsCommunicationMode = false))
        }
    }

    @Test
    fun `our own microphone mode is not a call`() {
        assertTrue(HandsFreeHoldPolicy.mayDial(3, appHoldsCommunicationMode = true))
        assertFalse(HandsFreeHoldPolicy.mayDial(2, appHoldsCommunicationMode = true))
        assertTrue(HandsFreeHoldPolicy.mayDial(4, appHoldsCommunicationMode = true))
        assertFalse(HandsFreeHoldPolicy.mayDial(5, appHoldsCommunicationMode = true))
    }

    @Test
    fun `a retry due during a call waits and runs once the mode is normal`() {
        val step = HandsFreeHoldPolicy.afterConnectFailed(1, 1)
        assertFalse(HandsFreeHoldPolicy.mayDial(2, false))
        assertTrue(HandsFreeHoldPolicy.CALL_WAIT_MS > 0)
        // The wait takes no input from the counters, so the same step is still due afterwards.
        assertTrue(HandsFreeHoldPolicy.mayDial(0, false))
        assertEquals(step, HandsFreeHoldPolicy.afterConnectFailed(1, 1))
    }

    // counters

    @Test
    fun `fresh counters equal what end restores`() {
        val used = HoldCounters(connects = 4, shortHolds = 2, failuresInARow = 1, lastConnectAt = 9_000L)
        assertNotEquals(HoldCounters.fresh(), used)
        assertEquals(HoldCounters.fresh(), HoldCounters(0, 0, 0, 0L))
    }

    // handoff peer record

    @Test
    fun `a fresh handoff record names the session phone`() {
        assertEquals(phone, HandsFreeHoldPolicy.peerForSession(PeerRecord(phone, 1_000L), 1_000L + 60_000L, true))
    }

    @Test
    fun `a record older than the settle cap names nobody`() {
        assertNull(HandsFreeHoldPolicy.peerForSession(PeerRecord(phone, 1_000L), 1_000L + 90_001L, true))
    }

    @Test
    fun `a record from the future or no record names nobody`() {
        assertNull(HandsFreeHoldPolicy.peerForSession(PeerRecord(phone, 5_000L), 1_000L, true))
        assertNull(HandsFreeHoldPolicy.peerForSession(null, 1_000L, true))
    }

    // session identity

    @Test
    fun `a new connect serial is a new session even when no Disconnected was seen`() {
        assertTrue(HandsFreeHoldPolicy.isNewSession(3L, 4L))
        assertFalse(HandsFreeHoldPolicy.isNewSession(4L, 4L))
    }

    @Test
    fun `an ended hold has no session serial`() {
        assertTrue(HandsFreeHoldPolicy.isNewSession(HandsFreeHoldPolicy.NO_SESSION, 0L))
    }

    // stale and foreign records

    @Test
    fun `a session of another transport reads no record`() {
        assertNull(HandsFreeHoldPolicy.peerForSession(PeerRecord(phone, 1_000L), 2_000L, false))
    }

    @Test
    fun `a disconnect without SSL keeps the record`() {
        val rec = PeerRecord(phone, 1L)
        assertEquals(rec, HandsFreeHoldPolicy.recordAfterDisconnect(rec, false, 10L))
        assertNull(HandsFreeHoldPolicy.recordAfterDisconnect(null, true, 10L))
    }

    @Test
    fun `a late disconnect clears an older record and keeps a newer one`() {
        assertNull(HandsFreeHoldPolicy.recordAfterDisconnect(PeerRecord(phone, 5L), true, 10L))
        val newer = PeerRecord(phone, 15L)
        assertEquals(newer, HandsFreeHoldPolicy.recordAfterDisconnect(newer, true, 10L))
    }

    @Test
    fun `a disconnect with no known session start keeps the record`() {
        val rec = PeerRecord(phone, 0L)
        assertEquals(rec, HandsFreeHoldPolicy.recordAfterDisconnect(rec, true, HandsFreeHoldPolicy.NO_SESSION))
    }

    @Test
    fun `a Native wireless session takes the record once`() {
        assertNull(HandsFreeHoldPolicy.recordAfterTake(PeerRecord(phone, 1L), true))
        assertNull(HandsFreeHoldPolicy.recordAfterTake(null, true))
    }

    @Test
    fun `a session of another transport leaves the record`() {
        val rec = PeerRecord(phone, 1L)
        assertEquals(rec, HandsFreeHoldPolicy.recordAfterTake(rec, false))
    }

    @Test
    fun `a record past the settle limit is not used`() {
        val rec = PeerRecord(phone, 1_000L)
        assertEquals(phone, HandsFreeHoldPolicy.peerForSession(rec, 1_000L + NativeHandoffPolicy.MAX_SETTLE_MS, true))
        assertNull(HandsFreeHoldPolicy.peerForSession(rec, 1_001L + NativeHandoffPolicy.MAX_SETTLE_MS, true))
    }
}
