package com.andrerinas.openheadunit.view

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.net.wifi.SupplicantState
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.andrerinas.openheadunit.aap.InboundRateMonitor
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.Settings
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * The FPS / CPU / temperature / device HUD drawn over the projection. It owns its view, its one-second
 * sampling loop and the worker that reads /proc and /sys, so the activity only attaches it,
 * starts it and re-lifts it whenever something is added over the top.
 */
class PerformanceOverlay(
    private val settings: Settings,
    private val lastFrameRenderedMs: () -> Long,
    private val inboundTotals: () -> InboundRateMonitor.Totals?,
    private val inboundWindowEdge: () -> InboundRateMonitor.Totals?
) {
    private var textView: TextView? = null
    private var currentFps: Int? = null
    private var released = false
    private var fields = emptySet<PerformanceOverlayField>()
    private var sources = emptySet<PerformanceOverlaySource>()
    private var config = OverlayConfig(emptySet(), Settings.OverlayPosition.LEFT)
    private var order = PerformanceOverlayPolicy.DEFAULT_ORDER
    private var previousTotals: InboundRateMonitor.Totals? = null
    private var previousTotalsAtMs = 0L
    private var heldEdge: InboundRateMonitor.Totals? = null

    private val handler = Handler(Looper.getMainLooper())
    private val sampler = PerformanceSampler()
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "PerformanceSampler").apply {
            priority = Thread.MIN_PRIORITY
        }
    }
    private val sampleInFlight = AtomicBoolean(false)
    private val tick = object : Runnable {
        override fun run() {
            requestUpdate()
            handler.postDelayed(this, 1000L)
        }
    }

    val isAttached: Boolean get() = textView != null

    // Named rather than inline so a relaunched activity can tell this instance's listener apart
    // from its own before clearing it - lambdas have no usable identity across instances.
    val fpsListener: (Int) -> Unit = { fps -> currentFps = fps }

    fun attachTo(container: FrameLayout) {
        if (textView != null) return
        config = storedConfig()
        fields = config.fields
        order = config.order
        sources = PerformanceOverlayPolicy.sampling(fields)
        sampler.appContext = container.context.applicationContext
        logConfig()
        val view = newView(container.context, settings.hudMirroring)
        applyStyle(view, fields, order, config.textSizeSp)
        textView = view
        container.addView(view, layoutParamsFor(config.position))
        // The text width changes each second and the container can resize, so place on each layout.
        container.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            place(view, config.position, config.xPercent, config.yPercent)
        }
    }

    private fun storedConfig() = OverlayConfig(
        settings.overlayFields, settings.overlayPosition, settings.overlayOrder,
        settings.overlayXPercent, settings.overlayYPercent, settings.overlayTextSizeSp
    )

    private fun logConfig() {
        AppLog.i(
            "PerformanceOverlay: " + PerformanceOverlayPolicy.describe(
                config.fields, config.position, config.order, config.xPercent, config.yPercent, config.textSizeSp
            )
        )
    }

    /** Applies the stored lines and place to a built overlay; does nothing when they match. */
    fun reload() {
        val view = textView ?: return
        val stored = storedConfig()
        if (!PerformanceOverlayPolicy.needsReload(config, stored)) return
        config = stored
        fields = stored.fields
        order = stored.order
        sources = PerformanceOverlayPolicy.sampling(fields)
        logConfig()
        applyStyle(view, fields, order, stored.textSizeSp)
        // Requests a layout, which places a custom box.
        view.layoutParams = layoutParamsFor(stored.position)
        if (PerformanceOverlayPolicy.tickWanted(fields, view.visibility == View.VISIBLE)) start() else stop()
    }

    fun hide() {
        val view = textView ?: return
        if (view.visibility == View.VISIBLE) AppLog.i("PerformanceOverlay: hidden")
        view.visibility = View.GONE
        stop()
    }

    /**
     * Below API 21 nothing elevates the HUD and it is added before the projection view, so a
     * TextureView draws over it and a SurfaceView's hole punch erases it. Re-lift after every add.
     */
    fun bringToFront() {
        textView?.bringToFront()
    }

    fun setVisible(visible: Boolean) {
        textView?.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun setMirror(scaleX: Float) {
        textView?.scaleX = scaleX
    }

    fun start() {
        handler.removeCallbacks(tick)
        previousTotals = null
        heldEdge = null
        if (PerformanceOverlayPolicy.isEmpty(fields)) return
        tick.run()
    }

    fun stop() {
        handler.removeCallbacks(tick)
    }

    fun release() {
        stop()
        released = true
        executor.shutdownNow()
    }

    /** Main thread. The rate since the previous tick, and one log line per closed monitor window. */
    private fun readLinkRate(): LinkRate? {
        if (PerformanceOverlayField.BITRATE !in fields) return null
        val nowMs = SystemClock.elapsedRealtime()
        val current = inboundTotals()
        val rate = PerformanceOverlayPolicy.linkRate(previousTotals, current, nowMs - previousTotalsAtMs)
        previousTotals = current
        previousTotalsAtMs = nowMs
        val edge = inboundWindowEdge()
        val held = heldEdge
        if (edge != null && edge != held) {
            if (held != null) {
                AppLog.i(
                    "PerformanceOverlay: " + PerformanceOverlayPolicy.linkLogLine(
                        PerformanceOverlayPolicy.windowRate(held, edge), edge.atMs - held.atMs
                    )
                )
            }
            heldEdge = edge
        }
        return rate
    }

    private fun requestUpdate() {
        val linkSnapshot = readLinkRate()
        if (!sampleInFlight.compareAndSet(false, true)) return

        val fpsSnapshot = currentFps
        val lastFrameSnapshot = lastFrameRenderedMs()
        try {
            executor.execute {
                try {
                    val text = buildText(fpsSnapshot, lastFrameSnapshot, linkSnapshot)
                    handler.post {
                        if (!released && textView?.visibility == View.VISIBLE) {
                            textView?.text = text
                        }
                    }
                } catch (e: Exception) {
                    AppLog.w("PerformanceOverlay: update failed: ${e.message}")
                } finally {
                    sampleInFlight.set(false)
                }
            }
        } catch (e: RejectedExecutionException) {
            sampleInFlight.set(false)
        }
    }

    private fun buildText(fpsSnapshot: Int?, lastFrameSnapshot: Long, link: LinkRate?): String {
        val metrics = sampler.sample(sources)
        val frameAgeMs = if (lastFrameSnapshot > 0L) {
            SystemClock.elapsedRealtime() - lastFrameSnapshot
        } else {
            null
        }
        return PerformanceOverlayPolicy.format(
            fields, fpsSnapshot, metrics.appCpuPercent, metrics.totalCpuPercent,
            metrics.loadAverage, metrics.temperatureC, frameAgeMs, metrics.device, link, order,
            metrics.batteryTemperatureC
        )
    }

    /** The view and its placement, shared with the preview on the position screen. */
    companion object {
        fun newView(context: Context, mirrored: Boolean): TextView = TextView(context).apply {
            setTextColor(Color.YELLOW)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            // Lift it above everything. Only from API 21, which is why bringToFront exists.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                elevation = 100f
                translationZ = 100f
            }
            if (mirrored) {
                scaleX = -1.0f
            }
        }

        fun applyStyle(
            view: TextView,
            fields: Set<PerformanceOverlayField>,
            order: List<PerformanceOverlayField>,
            textSizeSp: Int = PerformanceOverlayPolicy.DEFAULT_TEXT_SIZE_SP
        ) {
            val size = PerformanceOverlayPolicy.clampTextSizeSp(textSizeSp)
            view.textSize = size.toFloat()
            val padH = (10f * size / PerformanceOverlayPolicy.DEFAULT_TEXT_SIZE_SP).roundToInt()
            val padV = (5f * size / PerformanceOverlayPolicy.DEFAULT_TEXT_SIZE_SP).roundToInt()
            view.setBackgroundColor(Color.parseColor("#80000000"))
            view.setPadding(padH, padV, padH, padV)
            view.text = PerformanceOverlayPolicy.format(fields, null, null, null, null, null, null, order = order)
            // An empty text view still draws its padding and background, so strip both.
            if (PerformanceOverlayPolicy.isEmpty(fields)) {
                view.setBackgroundColor(Color.TRANSPARENT)
                view.setPadding(0, 0, 0, 0)
            }
        }

        fun layoutParamsFor(position: Settings.OverlayPosition) = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            when (position) {
                Settings.OverlayPosition.LEFT -> {
                    gravity = Gravity.TOP or Gravity.START
                    setMargins(20, 20, 0, 0)
                }
                Settings.OverlayPosition.RIGHT -> {
                    gravity = Gravity.TOP or Gravity.END
                    setMargins(0, 20, 20, 0)
                }
                // Absolute left: place() measures X from that edge in every language.
                Settings.OverlayPosition.CUSTOM -> gravity = Gravity.TOP or Gravity.LEFT
            }
        }

        /** Call after a layout. Translation asks for no new layout, so this cannot loop. */
        fun place(view: View, position: Settings.OverlayPosition, xPercent: Int, yPercent: Int) {
            val parent = view.parent as? View ?: return
            val custom = position == Settings.OverlayPosition.CUSTOM
            view.translationX = if (!custom) 0f else PerformanceOverlayPolicy.placePx(
                xPercent, parent.width - parent.paddingLeft - parent.paddingRight, view.width
            ).toFloat()
            view.translationY = if (!custom) 0f else PerformanceOverlayPolicy.placePx(
                yPercent, parent.height - parent.paddingTop - parent.paddingBottom, view.height
            ).toFloat()
        }
    }

    private class PerformanceSampler {
        private data class TotalCpuSnapshot(
            val totalJiffies: Long,
            val idleJiffies: Long
        )

        data class Metrics(
            val appCpuPercent: Int?,
            val totalCpuPercent: Int?,
            val loadAverage: Double?,
            val temperatureC: Int?,
            val batteryTemperatureC: Int?,
            val device: DeviceReadings
        )

        @Volatile
        var appContext: Context? = null

        private val coreCount = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        private var previousTotalCpu: TotalCpuSnapshot? = null
        private var previousProcessCpuMs: Long? = null
        private var previousElapsedMs: Long? = null
        private val idleReader = CpuIdleReader()
        private val idleMeter = IdleCpuMeter()
        private var sourcesLogged = false
        private var samplesWithoutTotal = 0

        fun sample(sources: Set<PerformanceOverlaySource>): Metrics {
            var appCpu: Int? = null
            var totalCpu: Int? = null
            var load: Double? = null
            var cpuSource: String? = null
            if (PerformanceOverlaySource.CPU in sources) {
                val nowElapsedMs = SystemClock.elapsedRealtime()
                val nowProcessCpuMs = android.os.Process.getElapsedCpuTime()
                val previousProcess = previousProcessCpuMs
                val previousElapsed = previousElapsedMs
                previousProcessCpuMs = nowProcessCpuMs
                previousElapsedMs = nowElapsedMs

                if (previousProcess != null && previousElapsed != null) {
                    appCpu = PerformanceOverlayPolicy.appCpuPercent(
                        nowProcessCpuMs - previousProcess,
                        nowElapsedMs - previousElapsed,
                        coreCount
                    )
                }

                val currentTotalCpu = readTotalCpuSnapshot()
                val previousTotal = previousTotalCpu
                previousTotalCpu = currentTotalCpu
                if (currentTotalCpu != null && previousTotal != null) {
                    totalCpu = PerformanceOverlayPolicy.totalCpuPercent(
                        currentTotalCpu.totalJiffies - previousTotal.totalJiffies,
                        currentTotalCpu.idleJiffies - previousTotal.idleJiffies
                    )
                }
                // uptimeMillis, not elapsedRealtime: the idle counters stand still in suspend.
                if (currentTotalCpu == null) {
                    totalCpu = idleMeter.sample(idleReader.read(), SystemClock.uptimeMillis(), appCpu)
                }
                if (currentTotalCpu != null) cpuSource = "/proc/stat"
                else if (totalCpu != null) cpuSource = "idle time"
                if (totalCpu == null) load = readLoadAverage()
                // The first sample has no delta, so it cannot tell which source will answer.
                if (previousProcess == null) cpuSource = null
                // The idle meter can need a few samples, so the log waits before it names a lesser source.
                else if (cpuSource == null && ++samplesWithoutTotal > 10) cpuSource = if (load != null) "load average" else "none"
            }
            // One sticky read serves both the temperature fallback and the battery line.
            val battery by lazy { readBattery() }
            var temp: Int? = null
            var batteryTemp: Int? = null
            var tempSource: String? = null
            if (PerformanceOverlaySource.TEMP in sources) {
                temp = readTemperatureC()
                if (temp == null) {
                    batteryTemp = PerformanceOverlayPolicy.batteryTemperatureC(
                        battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
                    )
                }
                tempSource = if (temp != null) "sensors" else if (batteryTemp != null) "battery" else "none"
            }
            logSources(tempSource, cpuSource, PerformanceOverlaySource.CPU in sources)
            return Metrics(appCpu, totalCpu, load, temp, batteryTemp, readDevice(sources) { battery })
        }

        // Once, so a reporter's log shows where the two figures come from.
        private fun logSources(temperature: String?, cpu: String?, cpuWanted: Boolean) {
            if (sourcesLogged || (cpuWanted && cpu == null)) return
            val parts = listOfNotNull(temperature?.let { "temperature from $it" }, cpu?.let { "cpu from $it" })
            if (parts.isEmpty()) return
            sourcesLogged = true
            AppLog.i("PerformanceOverlay: ${parts.joinToString(", ")}")
        }

        // A null receiver only reads the sticky broadcast, so nothing is left registered.
        private fun readBattery(): Intent? = try {
            appContext?.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (e: Exception) {
            null
        }

        private fun readDevice(sources: Set<PerformanceOverlaySource>, readSticky: () -> Intent?): DeviceReadings {
            val context = appContext ?: return DeviceReadings()
            var percent: Int? = null
            var plugged = false
            if (PerformanceOverlaySource.BATTERY in sources) {
                val battery = readSticky()
                if (battery != null) {
                    percent = PerformanceOverlayPolicy.batteryPercent(
                        battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
                        battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                    )
                    plugged = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                }
            }
            val freeMb = if (PerformanceOverlaySource.MEMORY in sources) readFreeMemoryMb(context) else null
            val rssi = if (PerformanceOverlaySource.WIFI in sources) readStationRssi(context) else null
            return DeviceReadings(percent, plugged, freeMb, rssi)
        }

        private fun readFreeMemoryMb(context: Context): Long? = try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            PerformanceOverlayPolicy.megabytes(info.availMem)
        } catch (e: Exception) {
            null
        }

        @Suppress("DEPRECATION")
        private fun readStationRssi(context: Context): Int? = try {
            val wm = context.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val info = wm.connectionInfo
            if (info == null) null
            else PerformanceOverlayPolicy.stationRssi(info.rssi, info.supplicantState == SupplicantState.COMPLETED)
        } catch (e: Exception) {
            null
        }

        private val totalCpuRefusals = RefusalCount()

        private fun readTotalCpuSnapshot(): TotalCpuSnapshot? {
            if (totalCpuRefusals.closed) return null
            return try {
                val cpuLine = File("/proc/stat").useLines { lines ->
                    lines.firstOrNull { it.startsWith("cpu ") }
                }.also { totalCpuRefusals.read(false) } ?: return null
                val cpuValues = cpuLine.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
                if (cpuValues.size < 5) return null
                val idle = cpuValues.getOrElse(3) { 0L } + cpuValues.getOrElse(4) { 0L }
                val total = cpuValues.take(8).sum()
                TotalCpuSnapshot(total, idle)
            } catch (e: Exception) {
                totalCpuRefusals.read(true)
                null
            }
        }

        // A denied read writes an SELinux audit line every sample, which on a ROM that denies it
        // filled a third of a reporter's log; one failure means the next reads fail too.
        private var loadAverageReadable = true

        private fun readLoadAverage(): Double? {
            if (!loadAverageReadable) return null
            return try {
                File("/proc/loadavg")
                    .readText()
                    .trim()
                    .split(Regex("\\s+"))
                    .firstOrNull()
                    ?.toDoubleOrNull()
            } catch (e: Exception) {
                loadAverageReadable = false
                null
            }
        }

        // A zone's type does not change, so one good read lasts the sampler.
        private val zoneTypes = HashMap<String, String>()

        private fun zoneType(zone: File): String? = zoneTypes[zone.name] ?: try {
            zone.resolve("type").readText().trim().also { zoneTypes[zone.name] = it }
        } catch (e: Exception) {
            null
        }

        private val thermalRefusals = RefusalCount()

        // Each zone is read on its own: some SoCs register a zone whose temp answers EINVAL, and
        // one of those used to throw out of the scan and discard every zone that did answer.
        private fun readTemperatureC(): Int? {
            if (thermalRefusals.closed) return null
            return try {
                val listed = File("/sys/class/thermal").listFiles()
                var reads = 0
                var refused = 0
                val raw = listed.orEmpty()
                    .filter { it.name.startsWith("thermal_zone") }
                    .filter { PerformanceOverlayPolicy.isTemperatureZone(zoneType(it)) }
                    .map { zone ->
                        reads++
                        try {
                            zone.resolve("temp").readText().trim().toIntOrNull()
                        } catch (e: FileNotFoundException) {
                            // A refused open. A driver that answers EINVAL or EAGAIN is not closed.
                            refused++
                            null
                        } catch (e: Exception) {
                            null
                        }
                    }
                thermalRefusals.read(PerformanceOverlayPolicy.stopThermalScan(listed != null, reads, refused))
                PerformanceOverlayPolicy.temperatureC(raw)
            } catch (e: Exception) {
                null
            }
        }
    }
}
