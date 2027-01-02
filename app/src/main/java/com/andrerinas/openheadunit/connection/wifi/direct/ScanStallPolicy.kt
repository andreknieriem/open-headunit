package com.andrerinas.openheadunit.connection.wifi.direct

import com.andrerinas.openheadunit.aap.LinkGapMonitor
import com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.NativeStrategy
import kotlin.math.ln

/**
 * Whether this unit's own WiFi scans stall the link: scans seconds apart on a quiet link, or harm
 * (a dropout, or the start of a link gap) that falls on scans far more often than chance.
 * [ScanStallWatch] feeds it at each link window.
 */
object ScanStallPolicy {

    /** Longer than a link window, because the scan and link windows do not start together. */
    const val SCAN_WINDOW_MS = 45_000L
    const val MIN_GAPS = 3
    /** Measured: 4 s apart cost the picture, 30 s apart did not. */
    const val MAX_MEDIAN_GAP_MS = 10_000L
    /** Ten minutes with scans and music and no harm: clean spells of seven minutes are measured. */
    const val CLEAN_WINDOWS_TO_RETIRE = 20

    /** A scan is stamped at its end, so its harm comes mostly before the stamp. */
    const val HARM_BEFORE_SCAN_MS = 6_000L
    const val HARM_AFTER_SCAN_MS = 1_000L
    /** The chance of an event comes from the scans this long before and after it, not the whole session. */
    const val LOCAL_MS = 60_000L
    const val MIN_HITS = 3
    /** An upper limit on the odds of chance: e^-6 is 1 in 400. */
    const val MIN_SCORE = 6.0
    /** 60 s before an event, 60 s after it, one late link window and a margin. */
    const val SCAN_KEEP_MS = 3 * 60_000L

    /** The harm count of one session. Stamps are `elapsedRealtime`. */
    data class Harm(
        val fromMs: Long,
        val pendingMs: List<Long> = emptyList(),
        val lastHarmMs: Long? = null,
        val events: Int = 0,
        val hits: Int = 0,
        val expected: Double = 0.0
    )

    data class State(val raised: Boolean = false, val cleanRun: Int = 0, val windowMs: Long = 0, val harm: Harm? = null)

    enum class Step { NONE, RAISE, RAISE_HARM, RETIRE }

    data class Next(val state: State, val step: Step = Step.NONE)

    fun watchFrom(state: State, startMs: Long): State = state.copy(windowMs = startMs, harm = Harm(startMs))

    /** The start of the silence that the message at [nowMs] ends, if it is a gap. Only a start can hit a scan. */
    fun gapStartMs(nowMs: Long, quietMs: Long?): Long? =
        quietMs?.takeIf { it > LinkGapMonitor.GAP_THRESHOLD_MS }?.let { nowMs - it }

    /**
     * One closed link window. [scansMs] are the kept scans in order, [harmMs] the harm reported since the
     * last window, [music] whether any came in. A session that raised never retires its record.
     */
    fun onWindow(
        state: State, scansMs: List<Long>, nowMs: Long, quiet: Boolean, music: Boolean, harmMs: List<Long> = emptyList()
    ): Next {
        val judged = state.harm?.takeUnless { state.raised }
            ?.let { judge(it.copy(pendingMs = it.pendingMs + harmMs), scansMs, nowMs) }
        val step = when {
            state.raised -> Step.NONE
            stalls(scansMs.filter { nowMs - it <= SCAN_WINDOW_MS }, quiet) -> Step.RAISE
            judged != null && enough(judged) -> Step.RAISE_HARM
            else -> Step.NONE
        }
        val raised = state.raised || step != Step.NONE
        val clean = when {
            raised || quiet || harmMs.isNotEmpty() -> 0
            // With no scan or no music, nothing could go wrong.
            !music || scansMs.none { it > state.windowMs } -> state.cleanRun
            else -> state.cleanRun + 1
        }
        val retire = clean >= CLEAN_WINDOWS_TO_RETIRE
        val next = State(raised, if (retire) 0 else clean, nowMs, judged ?: state.harm)
        return Next(next, if (retire) Step.RETIRE else step)
    }

    /** Judges each event that is old enough, in time order, and stops at the one that raises. */
    private fun judge(harm: Harm, scansMs: List<Long>, nowMs: Long): Harm {
        // A scan is known only at its stamp, up to 6 s after the time it covers.
        val (due, waiting) = harm.pendingMs.partition { nowMs - it >= LOCAL_MS + HARM_BEFORE_SCAN_MS }
        var next = harm.copy(pendingMs = waiting)
        for (at in due.sorted()) {
            // Before the watch began, or so late that its scans are gone.
            if (at < harm.fromMs || nowMs - at > SCAN_KEEP_MS - LOCAL_MS) continue
            // Harm this close to the harm before it has the same cause: one bad moment is one event.
            val last = next.lastHarmMs
            next = next.copy(lastHarmMs = maxOf(at, last ?: at))
            if (last != null && at - last <= HARM_BEFORE_SCAN_MS + HARM_AFTER_SCAN_MS) continue
            val hit = scansMs.any { at in it - HARM_BEFORE_SCAN_MS..it + HARM_AFTER_SCAN_MS }
            next = next.copy(
                events = next.events + 1, hits = next.hits + if (hit) 1 else 0,
                expected = next.expected + chance(at, harm.fromMs, scansMs)
            )
            if (enough(next)) break
        }
        return next
    }

    /** The part of the watched time around [atMs] that lies in a scan window. */
    private fun chance(atMs: Long, watchedFromMs: Long, scansMs: List<Long>): Double {
        val from = maxOf(watchedFromMs, atMs - LOCAL_MS)
        val to = atMs + LOCAL_MS
        var cursor = from
        var covered = 0L
        for (scan in scansMs) {
            val start = maxOf(scan - HARM_BEFORE_SCAN_MS, cursor)
            val end = minOf(scan + HARM_AFTER_SCAN_MS, to)
            if (end <= start) continue
            covered += end - start
            cursor = end
        }
        return covered.toDouble() / (to - from)
    }

    /** How far the hits lie above chance: events times the divergence of the hit share from the chance. */
    fun score(harm: Harm): Double {
        if (harm.events == 0) return 0.0
        val q = harm.hits.toDouble() / harm.events
        val p = harm.expected / harm.events
        if (q <= p) return 0.0
        val misses = if (q < 1) (1 - q) * ln((1 - q) / (1 - p)) else 0.0
        return harm.events * (q * ln(q / p) + misses)
    }

    private fun enough(harm: Harm): Boolean = harm.hits >= MIN_HITS && score(harm) >= MIN_SCORE

    /** The middle gap between scans, or null with fewer than [MIN_GAPS]. */
    fun medianGapMs(stampsMs: List<Long>): Long? {
        val gaps = stampsMs.zipWithNext { a, b -> b - a }.sorted()
        return if (gaps.size < MIN_GAPS) null else gaps[gaps.size / 2]
    }

    fun fastScans(stampsMs: List<Long>): Boolean = medianGapMs(stampsMs)?.let { it <= MAX_MEDIAN_GAP_MS } == true

    fun stalls(stampsMs: List<Long>, quiet: Boolean): Boolean = quiet && fastScans(stampsMs)

    /** A user already on the system hotspot keeps it, and its band. */
    fun useSystemHotspotAfterRemedy(from: NativeStrategy, useSystemHotspot: Boolean): Boolean =
        from != NativeStrategy.WIFI_DIRECT && useSystemHotspot
}
