package com.andrerinas.openheadunit.connection.wifi.direct

/**
 * Turns the times this unit's WiFi scanned into one line a reporter can attach to an issue.
 *
 * A scan takes a single radio off the group's channel for tens to hundreds of milliseconds per
 * channel, and nothing in the framework suppresses one for a projection session. That is the
 * standing theory behind the periodic outages, and it has never been testable: `LogExporter` scopes
 * logcat to this app's own process, so no `WifiScanner` or `WifiConnectivityManager` line can ever
 * reach a reporter log at any level. A broadcast we receive ourselves is the only way the evidence
 * gets into one.
 *
 * A summary rather than a line per scan, so a unit whose scans are the problem cannot flood the log
 * it is meant to be diagnosed from. Pure, so the arithmetic is a unit test.
 */
object StationScanCadencePolicy {

    /** How often to summarise. Matches the throughput instruments so windows line up by eye. */
    const val WINDOW_MS = 30_000L

    /** How many earlier scans a line places in time, so a flood still prints one bounded line. */
    const val MAX_PLACED = 10

    /**
     * Snapshot of Android scan sources observed on this unit when a scan summary is emitted.
     *
     * Because `LogExporter` only captures this app's process, Google Play Services `WifiScanner`
     * requests never appear in reporter logs. Including these flags lets one line distinguish
     * framework auto-join scans from Google Location Accuracy (`NETWORK_PROVIDER`) or background
     * Wi-Fi scanning.
     */
    data class ScanSourceContext(
        val networkLocationEnabled: Boolean? = null,
        val wifiScanAlwaysAvailable: Boolean? = null,
        val scanControlActive: Boolean? = null
    )

    /**
     * One line about the scans in this window, or null when there were none.
     *
     * @param scanTimesMs when each scan result landed, oldest first; the last is the one that
     *   prints the line, so the others are placed relative to it
     * @param windowMs how long the window actually was, which is not exactly [WINDOW_MS]
     * @param station what the bring-up did to this unit's own association. A disconnected station
     *   is the state that scans, so a cadence read without it attributes nothing; the deciding
     *   lines rotate out of a head unit's buffer long before a stutter is noticed.
     * @param joinedNow the association as this line is written: a drive leaves the network behind
     * @param sources observed Android scan-source flags, or all-null to omit the clause
     */
    fun summarise(
        scanTimesMs: List<Long>,
        windowMs: Long,
        station: StationStandDownOutcome = StationStandDownOutcome.UNKNOWN,
        sources: ScanSourceContext = ScanSourceContext(),
        joinedNow: Boolean? = null
    ): String? {
        if (scanTimesMs.isEmpty()) return null

        val gaps = scanTimesMs.zipWithNext { a, b -> b - a }
        val cadence = when {
            gaps.isEmpty() -> "one scan, so no cadence yet"
            else -> {
                val sorted = gaps.sorted()
                val median = sorted[sorted.size / 2]
                "every ${format(median)}s (shortest ${format(sorted.first())}s, " +
                    "longest ${format(sorted.last())}s)" + placed(scanTimesMs)
            }
        }
        val now = joinedNow?.let { if (it) " It is joined now." else " It is not joined now." } ?: ""
        val whose = station.scanClause?.let { " $it$now" } ?: ""
        val sourceNotes = sourceClause(sources)?.let { " $it" } ?: ""
        return "station scans: ${scanTimesMs.size} in ${windowMs}ms, $cadence. Each one takes the " +
            "radio off the group's channel.$whose$sourceNotes"
    }

    internal fun sourceClause(sources: ScanSourceContext): String? {
        val parts = mutableListOf<String>()
        val active = mutableListOf<String>()
        if (sources.networkLocationEnabled == true) active.add("network location")
        if (sources.wifiScanAlwaysAvailable == true) active.add("Wi-Fi scanning")
        when {
            active.isNotEmpty() -> parts.add("Active scan sources: ${active.joinToString(", ")}.")
            sources.networkLocationEnabled == false && sources.wifiScanAlwaysAvailable == false ->
                parts.add("Network location and Wi-Fi scanning are off.")
            sources.networkLocationEnabled == false -> parts.add("Network location is off.")
            sources.wifiScanAlwaysAvailable == false -> parts.add("Wi-Fi scanning is off.")
        }
        if (sources.scanControlActive == true) {
            parts.add("Shizuku scan control is active.")
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    // Only the line's own scan carries a log timestamp; a stutter is matched to the others by these.
    private fun placed(scanTimesMs: List<Long>): String {
        val last = scanTimesMs.last()
        val earlier = scanTimesMs.dropLast(1).takeLast(MAX_PLACED)
        return ", the earlier ones ${earlier.joinToString("s, ") { format(last - it) }}s before this line"
    }

    private fun format(ms: Long): String = String.format(java.util.Locale.US, "%.1f", ms / 1000.0)
}
