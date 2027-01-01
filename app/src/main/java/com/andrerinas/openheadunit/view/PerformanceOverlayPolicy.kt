package com.andrerinas.openheadunit.view

import com.andrerinas.openheadunit.aap.InboundRateMonitor
import com.andrerinas.openheadunit.utils.Settings
import java.util.Locale
import kotlin.math.roundToInt

/** One overlay line each. Declaration order is the print order; the bit is the stored flag. */
enum class PerformanceOverlayField(val bit: Int) {
    FPS(1), CPU(2), TEMP(4), FRAME(8), BATTERY(16), MEMORY(32), WIFI(64), BITRATE(128)
}

/** What the sampler must read for the chosen lines. */
enum class PerformanceOverlaySource { CPU, TEMP, BATTERY, MEMORY, WIFI }

/** The head unit's own state. Null is a value that could not be read and prints as dashes. */
data class DeviceReadings(
    val batteryPercent: Int? = null,
    val pluggedIn: Boolean = false,
    val freeMemoryMb: Long? = null,
    val stationRssiDbm: Int? = null
)

/** Inbound payload rate over one interval, in decimal Mbps. */
data class LinkRate(val totalMbps: Double, val videoMbps: Double, val audioMbps: Double)

/**
 * The system CPU figure from cpuidle. The kernel adds idle time only at a wake, so a core's share is
 * taken between samples where its counters moved, at least five seconds apart to even out the lumps.
 */
class IdleCpuMeter {
    private class Entry(val atMs: Long, val idle: CoreIdle, val isFirst: Boolean)

    private class Core {
        val entries = ArrayList<Entry>()
        var share: Double? = null
    }

    private val cores = HashMap<Int, Core>()
    private var sampledAtMs = 0L

    /** [nowMs] must stand still in suspend, as the counters do. The figure is never below [appPercent]. */
    fun sample(present: List<CoreIdle>, nowMs: Long, appPercent: Int?): Int? {
        // A hidden overlay takes no samples, so what it last held is old. A full load also delays them, by seconds.
        if (nowMs - sampledAtMs > MAX_GAP_MS) cores.clear()
        sampledAtMs = nowMs
        cores.keys.retainAll(present.map { it.core }.toSet())
        present.forEach { share(it, nowMs) }
        // A still core is asleep or fully busy. With every core that wakes busy, a sleeping one would get work.
        val (still, waking) = cores.values.partition { nowMs - it.entries.last().atMs >= WINDOW_MS }
        if (waking.all { (it.share ?: 0.0) >= BUSY_SHARE }) {
            still.filter { it.entries.last().idle.usage > 0 }.forEach { it.share = 1.0 }
        }
        val shares = present.mapNotNull { share(it, nowMs) }
        if (shares.isEmpty()) return null
        // One core can leave 0..1 when a lump lands, and the excess cancels across cores and samples.
        return maxOf((shares.average() * 100.0).roundToInt().coerceIn(0, 100), appPercent ?: 0)
    }

    private fun share(now: CoreIdle, nowMs: Long): Double? {
        var core = cores.getOrPut(now.core) { Core() }
        val newest = core.entries.lastOrNull()?.idle
        if (newest != null && (now.timeUs < newest.timeUs || now.usage < newest.usage)) {
            core = Core()
            cores[now.core] = core
        }
        val entries = core.entries
        val last = entries.lastOrNull()?.idle
        if (last == null || last.timeUs != now.timeUs || last.usage != now.usage) {
            entries.add(Entry(nowMs, now, last == null))
        }
        val startIndex = entries.indexOfLast { nowMs - it.atMs >= WINDOW_MS }.coerceAtLeast(0)
        entries.subList(0, startIndex).clear()
        // The first sample is not a wake, so the first change can credit idle time from before it.
        val head = entries.first()
        val tail = entries.last()
        if (head.isFirst && tail.idle.timeUs - head.idle.timeUs > (tail.atMs - head.atMs) * 1000) {
            entries.removeAt(0)
            core.share = null
        }
        val start = entries.first()
        val end = entries.last()
        if (end.atMs <= start.atMs) return core.share?.coerceIn(0.0, 1.0)
        val share = 1.0 - (end.idle.timeUs - start.idle.timeUs) / ((end.atMs - start.atMs) * 1000.0)
        core.share = share
        return share
    }

    private companion object {
        const val WINDOW_MS = 5000L
        const val MAX_GAP_MS = 30_000L
        const val BUSY_SHARE = 0.9
    }
}

/** One moment with no free file handle refuses a read, so only three in a row close a source. */
class RefusalCount {
    private var inARow = 0
    val closed: Boolean get() = inARow >= 3

    fun read(refused: Boolean) {
        inARow = if (refused) inARow + 1 else 0
    }
}

/** What a built overlay shows: the lines, their order and the place. A stored config that differs needs a reload. */
data class OverlayConfig(
    val fields: Set<PerformanceOverlayField>,
    val position: Settings.OverlayPosition,
    val order: List<PerformanceOverlayField> = PerformanceOverlayPolicy.DEFAULT_ORDER,
    val xPercent: Int = 0,
    val yPercent: Int = 0,
    val textSizeSp: Int = PerformanceOverlayPolicy.DEFAULT_TEXT_SIZE_SP
)

/**
 * The decidable half of the projection performance overlay: which lines print, what they say, what
 * must be sampled for them, the CPU figures and the temperature it picks out of the thermal zones.
 */
object PerformanceOverlayPolicy {

    const val DEFAULT_BITS = 0b1111
    const val DEFAULT_TEXT_SIZE_SP = 12
    const val MIN_TEXT_SIZE_SP = 8
    const val MAX_TEXT_SIZE_SP = 28

    fun clampTextSizeSp(sp: Int): Int = sp.coerceIn(MIN_TEXT_SIZE_SP, MAX_TEXT_SIZE_SP)

    val DEFAULT_ORDER: List<PerformanceOverlayField> = PerformanceOverlayField.values().toList()

    /** Stored names in order; unknown and repeated names drop out and missing ones follow in declaration order. */
    fun normalizeOrder(stored: String?): List<PerformanceOverlayField> {
        val named = stored.orEmpty().split(",").mapNotNull { name ->
            PerformanceOverlayField.values().firstOrNull { it.name == name.trim() }
        }.distinct()
        return named + DEFAULT_ORDER.filter { it !in named }
    }

    /** A new list with one item moved; an index out of range returns the input. */
    fun <T> moved(order: List<T>, from: Int, to: Int): List<T> {
        if (from !in order.indices || to !in order.indices) return order
        val list = order.toMutableList()
        list.add(to, list.removeAt(from))
        return list
    }

    /** The items of [order] that have a row, in order. */
    fun <T> rowsWithLine(order: List<T>, withLine: Set<T>): List<T> = order.filter { it in withLine }

    /** Moves one row, [from] and [to] index the rows; an item with no row keeps its slot in [order]. */
    fun <T> movedAmong(order: List<T>, withLine: Set<T>, from: Int, to: Int): List<T> {
        val rows = rowsWithLine(order, withLine)
        val next = moved(rows, from, to)
        if (next == rows) return order
        val rowIt = next.iterator()
        return order.map { if (it in withLine) rowIt.next() else it }
    }

    fun orderToSave(
        pending: List<PerformanceOverlayField>,
        current: List<PerformanceOverlayField>
    ): List<PerformanceOverlayField>? = if (pending == current) null else pending

    fun toBits(fields: Set<PerformanceOverlayField>): Int = fields.fold(0) { acc, f -> acc or f.bit }

    fun fromBits(bits: Int): Set<PerformanceOverlayField> =
        PerformanceOverlayField.values().filter { bits and it.bit != 0 }.toSet()

    fun isEmpty(fields: Set<PerformanceOverlayField>): Boolean = fields.isEmpty()

    fun format(
        fields: Set<PerformanceOverlayField>,
        fps: Int?,
        appCpu: Int?,
        totalCpu: Int?,
        loadAverage: Double?,
        tempC: Int?,
        frameAgeMs: Long?,
        device: DeviceReadings = DeviceReadings(),
        link: LinkRate? = null,
        order: List<PerformanceOverlayField> = DEFAULT_ORDER,
        batteryTempC: Int? = null
    ): String = order.filter { it in fields }.joinToString("\n") { field ->
        when (field) {
            PerformanceOverlayField.FPS -> "FPS: ${fps?.toString() ?: "--"}"
            PerformanceOverlayField.CPU -> {
                val app = appCpu?.let { "$it%" } ?: "--"
                val sys = totalCpu?.let { "$it%" }
                    ?: loadAverage?.let { String.format(Locale.US, "%.2f load", it) }
                    ?: "--"
                "CPU: app $app / sys $sys"
            }
            PerformanceOverlayField.TEMP ->
                "Temp: ${tempC?.let { "${it}C" } ?: batteryTempC?.let { "${it}C batt" } ?: "--"}"
            PerformanceOverlayField.FRAME -> "Frame: ${frameAgeMs?.let { "${it}ms" } ?: "--"}"
            PerformanceOverlayField.BATTERY -> {
                val level = device.batteryPercent?.let { "$it%" } ?: "--"
                // The mark says the car is feeding the unit, which a full battery alone does not.
                if (device.batteryPercent != null && device.pluggedIn) "Batt: $level +" else "Batt: $level"
            }
            PerformanceOverlayField.MEMORY -> "Mem: ${device.freeMemoryMb?.let { "${it}MB" } ?: "--"}"
            PerformanceOverlayField.WIFI -> "RSSI: ${device.stationRssiDbm?.let { "${it}dBm" } ?: "--"}"
            PerformanceOverlayField.BITRATE -> if (link == null) "Link: --" else String.format(
                Locale.US, "Link: %.1f Mbps (V %.1f / A %.1f)", link.totalMbps, link.videoMbps, link.audioMbps
            )
        }
    }

    /** Null on a missing snapshot, a session change, a backwards count or no elapsed time. */
    fun linkRate(
        previous: InboundRateMonitor.Totals?,
        current: InboundRateMonitor.Totals?,
        elapsedMs: Long
    ): LinkRate? {
        if (previous == null || current == null || previous.session != current.session || elapsedMs <= 0L) return null
        val video = current.video - previous.video
        val audio = current.audio - previous.audio
        val other = current.other - previous.other
        val aux = current.auxVideo - previous.auxVideo
        if (video < 0L || audio < 0L || other < 0L || aux < 0L) return null
        fun mbps(bytes: Long) = bytes * 8 / (elapsedMs * 1000.0)
        return LinkRate(mbps(video + audio + other + aux), mbps(video), mbps(audio))
    }

    /** The rate of exactly one monitor window: two consecutive edges of one session. */
    fun windowRate(previousEdge: InboundRateMonitor.Totals?, edge: InboundRateMonitor.Totals?): LinkRate? {
        if (previousEdge == null || edge == null || previousEdge.session != edge.session ||
            edge.windows != previousEdge.windows + 1
        ) return null
        return linkRate(previousEdge, edge, edge.atMs - previousEdge.atMs)
    }

    fun linkLogLine(rate: LinkRate?, windowMs: Long): String =
        if (rate == null) "link --" else String.format(
            Locale.US, "link over %dms total %.1f V %.1f A %.1f Mbps",
            windowMs, rate.totalMbps, rate.videoMbps, rate.audioMbps
        )

    fun sampling(fields: Set<PerformanceOverlayField>): Set<PerformanceOverlaySource> {
        val sources = mutableSetOf<PerformanceOverlaySource>()
        if (PerformanceOverlayField.CPU in fields) sources.add(PerformanceOverlaySource.CPU)
        if (PerformanceOverlayField.TEMP in fields) sources.add(PerformanceOverlaySource.TEMP)
        if (PerformanceOverlayField.BATTERY in fields) sources.add(PerformanceOverlaySource.BATTERY)
        if (PerformanceOverlayField.MEMORY in fields) sources.add(PerformanceOverlaySource.MEMORY)
        if (PerformanceOverlayField.WIFI in fields) sources.add(PerformanceOverlaySource.WIFI)
        return sources
    }

    /** The settings row's value: the chosen lines and the side, or [off] while the overlay is off. */
    fun entrySummary(
        show: Boolean,
        fields: Set<PerformanceOverlayField>,
        labels: Map<PerformanceOverlayField, String>,
        off: String,
        none: String,
        side: String,
        order: List<PerformanceOverlayField> = DEFAULT_ORDER
    ): String {
        if (!show) return off
        val names = order.filter { it in fields }
            .joinToString(", ") { labels[it] ?: it.name }
        return "${names.ifEmpty { none }} ($side)"
    }

    fun needsReload(cached: OverlayConfig, stored: OverlayConfig): Boolean = cached != stored

    /** The one-second tick runs only for a visible overlay with at least one line. */
    fun tickWanted(fields: Set<PerformanceOverlayField>, visible: Boolean): Boolean =
        visible && !isEmpty(fields)

    fun describe(
        fields: Set<PerformanceOverlayField>,
        position: Settings.OverlayPosition = Settings.OverlayPosition.LEFT,
        order: List<PerformanceOverlayField> = DEFAULT_ORDER,
        xPercent: Int = 0,
        yPercent: Int = 0,
        textSizeSp: Int = DEFAULT_TEXT_SIZE_SP
    ): String {
        val names = order.filter { it in fields }.joinToString(",") { it.name }
        val sources = PerformanceOverlaySource.values().filter { it in sampling(fields) }
            .joinToString(",") { it.name.lowercase(Locale.US) }
        val sizePart = if (textSizeSp != DEFAULT_TEXT_SIZE_SP) " size=${textSizeSp}sp" else ""
        return "fields=${names.ifEmpty { "none" }} sources=${sources.ifEmpty { "none" }} " +
            "side=${position.name.lowercase(Locale.US)}" +
            (if (position == Settings.OverlayPosition.CUSTOM) " x=$xPercent% y=$yPercent%" else "") +
            sizePart
    }

    /** The offset of a custom place: a share of the room left beside the box, never below 0. */
    fun placePx(percent: Int, containerPx: Int, viewPx: Int): Int =
        (percent.coerceIn(0, 100) * (containerPx - viewPx).coerceAtLeast(0) / 100.0).roundToInt()

    /** The inverse of [placePx], for a drag. */
    fun percentFromPx(px: Float, containerPx: Int, viewPx: Int): Int {
        val room = containerPx - viewPx
        return if (room <= 0) 0 else (px * 100f / room).roundToInt().coerceIn(0, 100)
    }

    /** X when Custom is picked: until one was chosen, it stays on the side the box was on. */
    fun customStartX(from: Settings.OverlayPosition, current: Int, chosen: Boolean): Int = when {
        chosen || from == Settings.OverlayPosition.CUSTOM -> current
        from == Settings.OverlayPosition.RIGHT -> 100
        else -> 0
    }

    /**
     * Process CPU time sums every thread, so on a multi-core unit it can exceed the wall clock it
     * is measured over. Divided by the core count it reads on the same 0-100 scale as the system
     * figure printed next to it, and the clamp covers a unit that hotplugs cores offline.
     */
    fun appCpuPercent(cpuDeltaMs: Long, elapsedDeltaMs: Long, coreCount: Int): Int {
        val elapsed = elapsedDeltaMs.coerceAtLeast(1L)
        val cpu = cpuDeltaMs.coerceAtLeast(0L)
        val cores = coreCount.coerceAtLeast(1)
        return ((cpu.toDouble() / (elapsed * cores)) * 100.0).toInt().coerceIn(0, 100)
    }

    /** Busy share of /proc/stat's aggregate cpu line, which already sums every core. */
    fun totalCpuPercent(totalDelta: Long, idleDelta: Long): Int {
        val total = totalDelta.coerceAtLeast(1L)
        val idle = idleDelta.coerceAtLeast(0L)
        return (((total - idle).toDouble() / total) * 100.0).toInt().coerceIn(0, 100)
    }

    /**
     * The hottest zone that answered. A zone that could not be read is a null entry and is skipped:
     * one EINVAL zone used to discard the whole scan, including the seventeen that read fine.
     */
    fun temperatureC(rawZoneValues: List<Int?>): Int? {
        // A cold milli-degree zone can read 1200, so tenths need a scan with no larger value.
        val tenths = rawZoneValues.none { it != null && it in 1251..125000 }
        return rawZoneValues.mapNotNull { raw ->
            when {
                raw == null -> null
                raw in 10000..125000 -> raw / 1000
                raw in 10..125 -> raw
                tenths && raw in 126..1250 -> raw / 10
                else -> null
            }
        }.maxOrNull()
    }

    /**
     * Qualcomm kernels list battery charge, current and voltage as zones, and lmh, a fixed throttle limit.
     * A battery zone can be a fixed placeholder, so the battery figure comes from the broadcast alone.
     */
    fun isTemperatureZone(type: String?): Boolean =
        type == null || (type != "soc" && NOT_TEMPERATURE.none { type.contains(it, ignoreCase = true) })

    private val NOT_TEMPERATURE = listOf("ibat", "vbat", "bcl", "lmh", "battery")

    /** The battery broadcast's tenths of a degree; 0 is the placeholder some ROMs send. */
    fun batteryTemperatureC(tenths: Int?): Int? =
        if (tenths == null || tenths == 0 || tenths !in -300..1000) null else tenths / 10

    /** True for a refused scan: no listing, or no zone that opens. */
    fun stopThermalScan(listed: Boolean, reads: Int, refused: Int): Boolean =
        !listed || (reads > 0 && refused == reads)

    /** The sticky battery broadcast reports -1 for a missing extra; a scale of 0 is a broken ROM. */
    fun batteryPercent(level: Int, scale: Int): Int? =
        if (level < 0 || scale <= 0) null else (level * 100 / scale).coerceIn(0, 100)

    fun megabytes(bytes: Long): Long? = if (bytes < 0L) null else bytes / (1024L * 1024L)

    /**
     * Only a station that finished association has a signal. A disconnected one reports -127 or
     * an older platform's -200, and P2P groups have no public RSSI at all, so those print dashes.
     */
    fun stationRssi(rssi: Int, associated: Boolean): Int? =
        if (associated && rssi in -126..-1) rssi else null
}
