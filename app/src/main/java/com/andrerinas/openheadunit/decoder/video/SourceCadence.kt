package com.andrerinas.openheadunit.decoder.video

/**
 * Release times for a direct-display surface taken from the sender's frame times, so pictures reach
 * the screen spaced as they were captured rather than as each one finished decoding.
 *
 * The first frame maps to now plus [marginNs]. A frame that decodes after its slot is released at
 * once and leaves the mapping alone, so one slow decode costs one frame, not the cadence. Once per
 * [window] frames the mapping moves forward by the worst lateness of the window, or back by half of
 * whatever slack every frame of the window had beyond the margin.
 * Pure and clock-free: the caller passes the time.
 */
internal class SourceCadence(
    private val marginNs: Long = DEFAULT_MARGIN_NS,
    private val window: Int = DEFAULT_WINDOW,
    private val capacity: Int = DEFAULT_CAPACITY,
) {
    /** Frames paced since the last [takeStats], how many of them were late, and their slack: the wait pacing added. */
    class Stats(
        val frames: Int, val late: Int, val minSlackMs: Long, val meanSlackMs: Long, val maxSlackMs: Long,
        /** Sender frame steps under 25 ms, 25 to 42 ms, and longer. */
        val shortSteps: Int, val frameSteps: Int, val longSteps: Int,
    ) {
        override fun toString() =
            "paced=$frames late=$late slack=${minSlackMs}/${meanSlackMs}/${maxSlackMs}ms senderSteps=$shortSteps/$frameSteps/$longSteps"
    }

    private val inputPts = LongArray(capacity) { NONE }
    private val sourceUs = LongArray(capacity)
    private var next = 0
    private var baseNs = NONE
    private var windowMinSlackNs = Long.MAX_VALUE
    private var seen = 0

    private var statFrames = 0
    private var statLate = 0
    private var statMinNs = Long.MAX_VALUE
    private var statMaxNs = Long.MIN_VALUE
    private var statWaitNs = 0L
    private val statSteps = IntArray(3)
    private var lastSourceNs = NONE

    /** Records the sender time of the input queued with codec timestamp [pts]. */
    @Synchronized fun register(pts: Long, sourceTimeUs: Long) {
        if (sourceTimeUs == NONE) return
        inputPts[next] = pts
        sourceUs[next] = sourceTimeUs
        next = (next + 1) % capacity
    }

    /** The release time for the output with codec timestamp [pts], or 0 when its input carried no sender time. */
    @Synchronized fun deadline(pts: Long, nowNs: Long): Long {
        var slot = -1
        for (i in 0 until capacity) if (inputPts[i] == pts) { slot = i; break }
        if (slot < 0) return 0L
        inputPts[slot] = NONE
        val sourceNs = sourceUs[slot] * 1000
        if (baseNs == NONE || baseNs + sourceNs - nowNs !in -MAX_JUMP_NS..MAX_JUMP_NS) {
            baseNs = nowNs + marginNs - sourceNs
            windowMinSlackNs = Long.MAX_VALUE
            seen = 0
        }
        val target = baseNs + sourceNs
        val slack = target - nowNs
        statFrames++
        if (lastSourceNs != NONE && sourceNs > lastSourceNs) {
            val step = sourceNs - lastSourceNs
            statSteps[if (step < 25_000_000L) 0 else if (step <= 42_000_000L) 1 else 2]++
        }
        lastSourceNs = sourceNs
        if (slack < 0) statLate++ else statWaitNs += slack
        statMinNs = minOf(statMinNs, slack)
        statMaxNs = maxOf(statMaxNs, slack)
        windowMinSlackNs = minOf(windowMinSlackNs, slack)
        if (++seen >= window) {
            if (windowMinSlackNs < 0) baseNs -= windowMinSlackNs
            else if (windowMinSlackNs > marginNs) baseNs -= (windowMinSlackNs - marginNs) / 2
            windowMinSlackNs = Long.MAX_VALUE
            seen = 0
        }
        return maxOf(target, nowNs)
    }

    @Synchronized fun takeStats(): Stats? {
        if (statFrames == 0) return null
        val s = Stats(statFrames, statLate, statMinNs / 1_000_000, statWaitNs / statFrames / 1_000_000, statMaxNs / 1_000_000, statSteps[0], statSteps[1], statSteps[2])
        statFrames = 0; statLate = 0; statMinNs = Long.MAX_VALUE; statMaxNs = Long.MIN_VALUE; statWaitNs = 0L; statSteps.fill(0)
        return s
    }

    @Synchronized fun reset() {
        inputPts.fill(NONE)
        baseNs = NONE
        lastSourceNs = NONE
        windowMinSlackNs = Long.MAX_VALUE
        seen = 0
    }

    companion object {
        const val NONE = Long.MIN_VALUE
        const val DEFAULT_MARGIN_NS = 20_000_000L
        const val DEFAULT_WINDOW = 30
        const val DEFAULT_CAPACITY = 64
        /** A frame further than this from its slot means the sender's clock jumped; start over. */
        const val MAX_JUMP_NS = 500_000_000L
    }
}
