package com.andrerinas.openheadunit.connection.wifi.direct

import com.andrerinas.openheadunit.aap.LinkGapMonitor
import com.andrerinas.openheadunit.connection.wifi.direct.ScanStallPolicy.Harm
import com.andrerinas.openheadunit.connection.wifi.direct.ScanStallPolicy.State
import com.andrerinas.openheadunit.connection.wifi.direct.ScanStallPolicy.Step
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeStrategy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.math.ln
import kotlin.random.Random

class ScanStallPolicyTest {

    private companion object {
        const val SESSIONS = 300
    }

    private fun every(gapMs: Long, scans: Int) = List(scans) { it * gapMs }

    private val fast = every(4_000, 10)
    private val slow = every(30_000, 2)

    private fun window(
        state: State, scans: List<Long>, now: Long, quiet: Boolean = false, music: Boolean = true,
        harm: List<Long> = emptyList()
    ) = ScanStallPolicy.onWindow(state, scans, now, quiet, music, harm)

    /** [windows] link windows 30 s apart, each with the same scan stamps before its end. */
    private fun run(windows: Int, stamps: List<Long> = fast, quiet: Boolean = false, from: State = State()) =
        (1..windows).fold(ScanStallPolicy.Next(from)) { last, _ ->
            val now = last.state.windowMs + 60_000L
            window(last.state, stamps.map { now - stamps.last() + it }, now, quiet)
        }

    @Test
    fun `scans four seconds apart on a quiet link raise`() {
        val first = run(1, quiet = true)
        assertEquals(Step.RAISE, first.step)
        assertEquals("once for each session", Step.NONE, run(1, quiet = true, from = first.state).step)
    }

    @Test
    fun `scans thirty seconds apart do not raise on a quiet link`() {
        assertEquals(Step.NONE, run(1, stamps = every(30_000, 5), quiet = true).step)
        assertEquals(Step.NONE, run(1, stamps = slow, quiet = true).step)
        assertFalse("three gaps at least", ScanStallPolicy.fastScans(every(4_000, 3)))
        assertTrue(ScanStallPolicy.fastScans(every(10_000, 4)))
        assertFalse(ScanStallPolicy.fastScans(every(10_001, 4)))
    }

    @Test
    fun `fast scans older than 45 seconds do not raise on a quiet link`() {
        assertEquals(Step.NONE, window(State(), fast, 100_000L, quiet = true).step)
    }

    @Test
    fun `fast scans on a steady link do not raise`() {
        assertEquals(Step.NONE, run(1).step)
    }

    @Test
    fun `twenty clean windows with fast scans retire and nineteen do not`() {
        assertEquals(Step.NONE, run(19).step)
        assertEquals(Step.RETIRE, run(20).step)
        // One quiet window starts the count again. It raises nothing with slow scans.
        val broken = run(1, stamps = slow, quiet = true, from = run(19).state)
        assertEquals(Step.NONE, broken.step)
        assertEquals(0, broken.state.cleanRun)
        assertEquals(Step.NONE, run(19, from = broken.state).step)
        assertEquals(Step.RETIRE, run(20, from = broken.state).step)
    }

    @Test
    fun `a window without a new scan leaves the clean run as it is`() {
        val before = run(19)
        val old = listOf(before.state.windowMs - 100_000L)
        val none = window(before.state, old, before.state.windowMs + 30_000L)
        assertEquals(Step.NONE, none.step)
        assertEquals(19, none.state.cleanRun)
        assertEquals(Step.RETIRE, run(1, from = none.state).step)
    }

    private fun ms(vararg seconds: Int) = seconds.map { it * 1000L }

    private class Raise(val atS: Long, val eventS: Long, val hits: Int, val events: Int, val expected: String)

    private class Replay(val raise: Raise?, val harm: Harm, val steps: List<Step>)

    private fun twoPlaces(value: Double) = String.format(Locale.US, "%.2f", value)

    /**
     * Link windows from a session start at zero to the end, past any raise. [late] is a link gap, keyed
     * by its start, with the time its end makes it known.
     */
    private fun replay(
        endS: Int, events: List<Long>, scans: List<Long>, stepS: Int = 30, from: State = State(),
        late: Map<Long, Long> = emptyMap(), phaseS: Int = 0, music: (Int) -> Boolean = { true }
    ): Replay {
        var state = ScanStallPolicy.watchFrom(from, 0L)
        var waiting = events
        var raise: Raise? = null
        val steps = mutableListOf<Step>()
        for (nowS in ((stepS + phaseS until endS step stepS) + endS)) {
            val now = nowS * 1000L
            val (fresh, rest) = waiting.partition { (late[it] ?: it) <= now }
            waiting = rest
            val seen = scans.filter { it <= now && now - it <= ScanStallPolicy.SCAN_KEEP_MS }
            val next = window(state, seen, now, music = music(nowS), harm = fresh)
            state = next.state
            steps.add(next.step)
            if (next.step == Step.RAISE_HARM) state.harm!!.let {
                raise = Raise(nowS.toLong(), it.lastHarmMs!! / 1000, it.hits, it.events, twoPlaces(it.expected))
            }
        }
        return Replay(raise, state.harm!!, steps)
    }

    /** The record stands at the end: one raise, and no retire after it. */
    private fun assertStands(steps: List<Step>) {
        val after = steps.dropWhile { it != Step.RAISE && it != Step.RAISE_HARM }
        assertEquals(1, after.count { it == Step.RAISE || it == Step.RAISE_HARM })
        assertFalse(Step.RETIRE in after)
    }

    private fun assertRaise(
        endS: Int, events: List<Long>, scans: List<Long>, eventS: Long, hits: Int, count: Int, expected: String
    ) {
        for (stepS in listOf(1, 30)) {
            val replay = replay(endS, events, scans, stepS)
            val raise = replay.raise!!
            assertEquals(
                listOf(eventS, hits, count, expected),
                listOf(raise.eventS, raise.hits, raise.events, raise.expected)
            )
            // Judged once the scans of the 60 s after it are all known.
            if (stepS == 1) assertEquals(eventS + 66, raise.atS)
            assertStands(replay.steps)
        }
    }

    private fun assertSilent(replay: Replay, hits: Int, events: Int, expected: String) {
        assertEquals(null, replay.raise?.atS)
        assertEquals(
            listOf(hits, events, expected),
            listOf(replay.harm.hits, replay.harm.events, twoPlaces(replay.harm.expected))
        )
    }

    // The rows below are offsets in seconds taken from field logs.

    @Test
    fun `row 1493 first log with scans thirty seconds apart raises`() {
        val events = ms(137, 266, 358, 419, 450, 513, 542)
        val scans = ms(3, 9, 25, 104, 107, 137, 168, 264, 267, 298, 329, 359, 390, 420, 424, 451, 481, 512, 543,
            574, 584, 605, 635, 666)
        assertRaise(679, events, scans, eventS = 419, hits = 4, count = 4, expected = "0.83")
    }

    @Test
    fun `row 1493 second log raises`() {
        val events = ms(47, 80, 111, 529, 560)
        val scans = ms(19, 48, 52, 80, 110, 140, 213, 216, 247, 276, 372, 376, 406, 437, 467, 498, 529, 532,
            559, 589, 619)
        assertRaise(636, events, scans, eventS = 560, hits = 5, count = 5, expected = "1.22")
    }

    @Test
    fun `row POCO with scans 160 seconds apart raises`() {
        val events = ms(117, 517, 583, 681, 1239, 1265, 1480)
        val scans = ms(59, 80, 120, 200, 360, 520, 682, 842, 1002, 1162, 1320, 1480, 1640)
        assertRaise(1697, events, scans, eventS = 681, hits = 3, count = 4, expected = "0.26")
    }

    @Test
    fun `row 1009 with three scans raises`() {
        assertRaise(255, ms(0, 5, 40, 45, 120, 121), ms(4, 45, 124), eventS = 120, hits = 3, count = 3,
            expected = "0.38")
    }

    @Test
    fun `row POCO drive has two scans with a dropout and stays silent`() {
        val scans = ms(140, 160, 200, 280, 440, 600, 760, 920, 1080, 1240, 1400, 1560, 1720)
        assertSilent(replay(1802, ms(274, 278, 1237), scans, stepS = 1), hits = 2, events = 2, expected = "0.12")
    }

    @Test
    fun `row 1479 with dropouts far from its four scans stays silent`() {
        val events = ms(7, 13, 15, 108, 321, 381, 388, 583, 609, 612, 842, 961, 995, 1029, 1063, 1131, 1434,
            1557, 1591)
        val scans = ms(17844, 21203, 21212, 21220, 21229)
        assertSilent(replay(21229, events, scans, stepS = 1), hits = 0, events = 15, expected = "0.00")
    }

    @Test
    fun `rig rows with fast scans stay silent`() {
        assertSilent(replay(91, ms(2, 33, 37, 41, 81), ms(30, 37, 42, 49, 54), stepS = 1),
            hits = 0, events = 1, expected = "0.50")
        assertSilent(replay(110, ms(3), ms(29, 36, 41, 48, 53, 83, 90, 95, 102, 107), stepS = 1),
            hits = 0, events = 1, expected = "0.49")
    }

    @Test
    fun `rows 1099 and 1492 with many fast scans and no harm stay silent`() {
        for (gap in listOf(5_000L, 10_000L)) {
            assertSilent(replay(900, emptyList(), every(gap, (900_000 / gap).toInt()), stepS = 1),
                hits = 0, events = 0, expected = "0.00")
        }
    }

    @Test
    fun `two dropouts in one scan are one event and two events do not raise`() {
        assertSilent(replay(900, ms(96, 99, 396, 399), ms(100, 400, 700)), hits = 2, events = 2, expected = "0.12")
        assertRaise(900, ms(99, 399, 699), ms(100, 400, 700), eventS = 699, hits = 3, count = 3, expected = "0.18")
    }

    @Test
    fun `a burst within seven seconds of its first harm is one event`() {
        assertEquals(1, replay(200, listOf(94_000L, 101_000L), ms(100)).harm.events)
        assertEquals(2, replay(200, listOf(94_000L, 101_001L), ms(100)).harm.events)
        // Each harm extends the burst, also across link windows.
        assertEquals(1, replay(200, ms(80, 86, 92, 98, 104), ms(100)).harm.events)
    }

    @Test
    fun `fast scans with random dropouts stay silent`() {
        val events = ms(17, 61, 118, 160, 233, 301, 340, 422, 477, 555)
        assertEquals(null, replay(700, events, every(5_000, 130), stepS = 1).raise?.atS)
    }

    @Test
    fun `old dropouts do not raise when nothing new happens`() {
        val replay = replay(3600, ms(10, 24, 38, 52, 66), every(7_000, 13))
        assertEquals(null, replay.raise?.atS)
        assertEquals(5, replay.harm.events)
    }

    @Test
    fun `a gap that starts before the scan window is no hit`() {
        for (lengthS in listOf(6, 8)) {
            // Each starts 8 s before a scan and ends in its window.
            val starts = ms(92, 212, 332, 452)
            val replay = replay(900, starts, every(30_000, 30).map { it + 10_000 },
                late = starts.associateWith { it + lengthS * 1000L })
            assertSilent(replay, hits = 0, events = 4, expected = "0.93")
        }
    }

    @Test
    fun `a scan window runs from six seconds before the stamp to one after`() {
        for ((at, hits) in listOf(93_999L to 0, 94_000L to 1, 101_000L to 1, 101_001L to 0)) {
            assertEquals("harm at $at", hits, replay(200, listOf(at), ms(100)).harm.hits)
        }
    }

    @Test
    fun `two bad moments on two pairs of scans are two hits and do not raise`() {
        val apart = replay(900, listOf(98_500L, 100_200L, 398_500L, 400_200L),
            listOf(99_000L, 106_100L, 399_000L, 406_100L))
        val close = replay(900, ms(100, 103, 400, 403), ms(101, 104, 401, 404))
        for (replay in listOf(apart, close)) {
            assertEquals(null, replay.raise?.atS)
            assertEquals(listOf(2, 2), listOf(replay.harm.hits, replay.harm.events))
        }
    }

    @Test
    fun `dropouts every two seconds over five scans are one event`() {
        val replay = replay(600, List(18) { 96_000L + it * 2_000L }, ms(100, 107, 114, 121, 128))
        assertEquals(null, replay.raise?.atS)
        assertEquals(1, replay.harm.events)
    }

    @Test
    fun `two hits do not raise even where the score is enough`() {
        // The watch starts with the first scan, so its chance is small.
        assertSilent(replay(600, ms(1, 200), ms(1, 200)), hits = 2, events = 2, expected = "0.09")
    }

    @Test
    fun `fewer hits than chance do not raise`() {
        // Scans 8 s apart leave 1 s holes: three events hit, nine fall in a hole.
        val events = ms(80, 96, 112) + List(9) { 129_500L + it * 16_000L }
        val replay = replay(600, events, every(8_000, 70))
        assertEquals(null, replay.raise?.atS)
        assertEquals(listOf(3, 12), listOf(replay.harm.hits, replay.harm.events))
    }

    @Test
    fun `a record from an earlier drive outlasts the second 1493 log at each window phase`() {
        val scans = ms(19, 48, 52, 80, 110, 140, 213, 216, 247, 276, 372, 376, 406, 437, 467, 498, 529, 532,
            559, 589, 619)
        for (phaseS in 0..25 step 5) {
            val replay = replay(636, ms(47, 80, 111, 529, 560), scans, phaseS = phaseS)
            assertFalse("first window at ${30 + phaseS} s", Step.RETIRE in replay.steps)
        }
    }

    @Test
    fun `an event waits until the scans of the 60 s after it are known`() {
        val start = ScanStallPolicy.watchFrom(State(), 0L)
        val early = window(start, ms(100), 164_999L, harm = ms(99))
        assertEquals(0, early.state.harm!!.events)
        val due = window(early.state, ms(100), 165_000L)
        val counted = due.state.harm!!
        assertEquals(listOf(1, 1), listOf(counted.events, counted.hits))
        assertTrue(counted.pendingMs.isEmpty())
    }

    @Test
    fun `an event judged too late for its scans is dropped`() {
        val start = ScanStallPolicy.watchFrom(State(), 0L)
        val late = window(start, emptyList(), 3_600_000L, harm = ms(99))
        val counted = late.state.harm!!
        assertEquals(0, counted.events)
        assertTrue(counted.pendingMs.isEmpty())
    }

    @Test
    fun `the harm rule raises once for each session`() {
        val events = ms(99, 399, 699)
        val already = replay(900, events, ms(100, 400, 700), from = State(raised = true))
        assertEquals(null, already.raise?.atS)
        assertTrue("nothing left to keep", already.harm.pendingMs.isEmpty())
    }

    @Test
    fun `twenty clean windows retire with slow scans and with fast ones, and nineteen do not`() {
        for (gap in listOf(30_000L, 5_000L)) {
            val scans = every(gap, (600_000 / gap).toInt()).map { it + 10_000 }
            assertFalse(Step.RETIRE in replay(570, emptyList(), scans).steps)
            assertTrue(Step.RETIRE in replay(600, emptyList(), scans).steps)
        }
    }

    @Test
    fun `harm starts the clean count again`() {
        val scans = every(30_000, 30).map { it + 10_000 }
        assertFalse(Step.RETIRE in replay(720, ms(149), scans).steps)
        assertTrue(Step.RETIRE in replay(750, ms(149), scans).steps)
    }

    @Test
    fun `scans with no music playing do not retire a record`() {
        val scans = every(30_000, 30).map { it + 10_000 }
        assertFalse(Step.RETIRE in replay(900, emptyList(), scans, music = { false }).steps)
        // Silent windows leave the count: nineteen with music, five without, then the twentieth.
        val paused = replay(750, emptyList(), scans, music = { it <= 570 || it > 720 })
        assertEquals(Step.RETIRE, paused.steps.last())
        assertEquals(1, paused.steps.count { it == Step.RETIRE })
    }

    @Test
    fun `a session that raised does not retire when the scans turn fast`() {
        // Every second scan cuts the sound, and the link has no gap.
        val later = List(70) { 900_000L + it * 9_000L }
        val events = ms(99, 399, 699) + later.filterIndexed { i, _ -> i % 2 == 0 }.map { it - 1_000 }
        val replay = replay(1500, events, ms(100, 400, 700) + later)
        assertEquals(699L, replay.raise?.eventS)
        assertStands(replay.steps)
        val fastRaise = run(1, quiet = true)
        assertEquals(Step.NONE, run(20, from = fastRaise.state).step)
    }

    /** One hour with scans [gapS] apart, dropouts at random, and a dropout on [onScans] of the scans. */
    private fun raisedSessions(gapS: Int, meanS: Int, onScans: Double, seed: Int): Int {
        val random = Random(seed)
        return (1..SESSIONS).count {
            var t = random.nextDouble() * gapS
            val scans = mutableListOf<Long>()
            while (t < 3600) {
                scans.add((t * 1000).toLong() + 1)
                t += gapS * (0.93 + 0.14 * random.nextDouble())
            }
            val events = scans.filter { random.nextDouble() < onScans }
                .map { it - (random.nextDouble() * 5000).toLong() }.toMutableList()
            var d = 0.0
            while (true) {
                d -= meanS * ln(1 - random.nextDouble())
                if (d >= 3600) break
                events.add((d * 1000).toLong())
            }
            replay(3600, events, scans).raise != null
        }
    }

    @Test
    fun `random dropouts raise in at most one session in a hundred`() {
        for (gapS in listOf(15, 30, 80)) for (meanS in listOf(60, 300)) {
            val raised = raisedSessions(gapS, meanS, onScans = 0.0, seed = 1)
            assertTrue("scans ${gapS}s, dropouts ${meanS}s: $raised", raised <= SESSIONS / 100)
        }
    }

    @Test
    fun `dropouts on three scans in ten raise in nine sessions of ten`() {
        val raised = raisedSessions(30, meanS = 900, onScans = 0.3, seed = 2)
        assertTrue("$raised", raised >= SESSIONS * 9 / 10)
    }

    @Test
    fun `one bad moment on a cluster of scans raises in at most one session in a hundred`() {
        val random = Random(3)
        val raised = (1..SESSIONS).count {
            val start = random.nextDouble() * 30
            val scans = (0 until 30).flatMap { n -> listOf(0, 7, 14).map { ((start + n * 120 + it) * 1000).toLong() } }
                .filter { it < 3_600_000L }
            val events = mutableListOf<Long>()
            var moment = 0.0
            while (true) {
                moment -= 300 * ln(1 - random.nextDouble())
                if (moment >= 3600) break
                var at = moment
                while (at <= moment + 20) {
                    events.add((at * 1000).toLong())
                    at += 1 + 3 * random.nextDouble()
                }
            }
            replay(3600, events, scans).raise != null
        }
        assertTrue("$raised", raised <= SESSIONS / 100)
    }

    @Test
    fun `a pause between messages is not a link gap`() {
        assertEquals(null, ScanStallPolicy.gapStartMs(50_000, null))
        assertEquals(null, ScanStallPolicy.gapStartMs(50_000, 1_000))
        assertEquals(null, ScanStallPolicy.gapStartMs(50_000, LinkGapMonitor.GAP_THRESHOLD_MS))
        assertEquals(43_000L, ScanStallPolicy.gapStartMs(50_000, 7_000))
    }

    @Test
    fun `only a move from Wi-Fi Direct picks the local hotspot`() {
        assertFalse(ScanStallPolicy.useSystemHotspotAfterRemedy(NativeStrategy.WIFI_DIRECT, useSystemHotspot = true))
        assertTrue(ScanStallPolicy.useSystemHotspotAfterRemedy(NativeStrategy.HOTSPOT, useSystemHotspot = true))
        assertFalse(ScanStallPolicy.useSystemHotspotAfterRemedy(NativeStrategy.HOTSPOT, useSystemHotspot = false))
    }
}
