package com.andrerinas.openheadunit.secondscreen.rtp

/**
 * When the RTP push asks the phone for a fresh keyframe. A pushed stream gets no word back from its
 * receiver, so a lost packet freezes it until the next IDR, and the phone's own GOP is about a minute.
 *
 * The interval is in milliseconds. 0 is off, 100 ms (0.1 s) is the fastest offered option.
 */
object RtpRefreshPolicy {

    /** The choices of the setting, in milliseconds; 0 is off. */
    val INTERVALS_MS = longArrayOf(0, 100, 1000, 2000, 5000, 10_000, 30_000)
    const val DEFAULT_INTERVAL_MS = 10_000L

    /** At or above this interval each request gets its own log line; below it the report count says enough. */
    const val LOG_EACH_REQUEST_FROM_MS = 5_000L

    fun logsEachRequest(intervalMs: Long): Boolean = intervalMs >= LOG_EACH_REQUEST_FROM_MS

    fun intervalOrDefault(ms: Long): Long = if (ms in INTERVALS_MS) ms else DEFAULT_INTERVAL_MS

    /** Extra wait after an ask with no keyframe yet, so a slow phone is not cycled again before its IDR. */
    const val PENDING_GRACE_MS = 2_000L

    /** True once [intervalMs] has passed with no keyframe sent and no request made, plus the grace while one is pending. */
    fun shouldRequest(nowMs: Long, lastKeyframeMs: Long, lastRequestMs: Long, intervalMs: Long): Boolean {
        if (intervalMs <= 0 || nowMs - lastKeyframeMs < intervalMs) return false
        val pending = lastKeyframeMs < lastRequestMs
        return nowMs - lastRequestMs >= if (pending) intervalMs + PENDING_GRACE_MS else intervalMs
    }
}
