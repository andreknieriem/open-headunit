package com.andrerinas.openheadunit.connection.wifi.direct

import android.content.Context
import android.os.Build
import com.andrerinas.openheadunit.connection.wifi.WifiLauncherMode
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.ConnectionIssue
import com.andrerinas.openheadunit.utils.ConnectionIssues
import com.andrerinas.openheadunit.utils.Settings
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue

/** One per session: joins the scans of this unit with the harm and link windows of [ScanStallPolicy]. */
class ScanStallWatch {

    private var quiet = false
    private var music = false
    private var state = ScanStallPolicy.State()

    /** The mixer thread and the poll thread both add here. */
    private val dropped = ConcurrentLinkedQueue<Long>()

    /** Each inbound message, with the silence it ends: null on the session's first one. */
    fun noteMessage(nowMs: Long, quietMs: Long?, musicChannel: Boolean) {
        if (quietMs == null) state = ScanStallPolicy.watchFrom(state, nowMs)
        if (musicChannel) music = true
        ScanStallPolicy.gapStartMs(nowMs, quietMs)?.let { dropped.add(it) }
    }

    /** A PCM starvation. [atMs] is `elapsedRealtime`, like the scan stamps. */
    fun noteDropout(atMs: Long) {
        dropped.add(atMs)
    }

    /** The inbound link reported a gap in its window. */
    fun noteQuiet() {
        quiet = true
    }

    /** A link window closed. All stamps are `elapsedRealtime`. */
    fun onLinkWindow(context: Context, settings: Settings, wirelessSession: Boolean, nowMs: Long) {
        val wentQuiet = quiet
        val heard = music
        quiet = false
        music = false
        val harmed = generateSequence { dropped.poll() }.toList()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !wirelessSession ||
            settings.wifiConnectionMode != WifiLauncherMode.NATIVE
        ) {
            // Not watched, so the harm rule starts again from here.
            state = ScanStallPolicy.watchFrom(state, nowMs)
            return
        }
        val kept = keptScans(nowMs)
        val next = ScanStallPolicy.onWindow(state, kept, nowMs, wentQuiet, heard, harmed)
        state = next.state
        when (next.step) {
            ScanStallPolicy.Step.RAISE -> {
                val recent = kept.filter { nowMs - it <= ScanStallPolicy.SCAN_WINDOW_MS }
                val median = (ScanStallPolicy.medianGapMs(recent) ?: 0L) / 1000
                AppLog.w("ScanStallWatch: scans stall the link, median gap ${median}s over ${recent.size - 1} gaps")
                ConnectionIssues.raise(context, ConnectionIssue.STATION_SCANS_STALL_LINK)
            }
            ScanStallPolicy.Step.RAISE_HARM -> state.harm?.let {
                val numbers = String.format(Locale.US, "%.1f expected, score %.1f", it.expected, ScanStallPolicy.score(it))
                AppLog.w("ScanStallWatch: dropouts fall on scans, ${it.hits} hits, ${it.events} events, $numbers")
                ConnectionIssues.raise(context, ConnectionIssue.STATION_SCANS_STALL_LINK)
            }
            ScanStallPolicy.Step.RETIRE -> {
                if (ConnectionIssues.standing(context).none { it.issue == ConnectionIssue.STATION_SCANS_STALL_LINK }) return
                AppLog.i("ScanStallWatch: the link holds with scans, record retired")
                ConnectionIssues.clear(context, ConnectionIssue.STATION_SCANS_STALL_LINK)
            }
            ScanStallPolicy.Step.NONE -> Unit
        }
    }

    companion object {
        private val scans = ArrayList<Long>()

        /** [StationScanMonitor] saw a scan. */
        fun noteScan(nowMs: Long) {
            synchronized(scans) {
                scans.add(nowMs)
                scans.removeAll { nowMs - it > ScanStallPolicy.SCAN_KEEP_MS }
            }
        }

        private fun keptScans(nowMs: Long): List<Long> =
            synchronized(scans) { scans.filter { nowMs - it <= ScanStallPolicy.SCAN_KEEP_MS } }
    }
}
