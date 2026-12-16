package com.andrerinas.openheadunit.device

import android.os.SystemClock
import com.andrerinas.openheadunit.utils.AppLog

internal interface TengshiReverseSource {
    /** [onReading] gets the reverse state, or null when MainUI did not answer, with its time. */
    fun start(onReading: (Int?, Long) -> Unit)
    fun stop()
    /** Asks MainUI to show its stock screen again. Never blocks the caller. */
    fun askStockScreen()
}

/** Holds our screens behind the rear camera while com.ts.MainUI reports reverse. */
internal class TengshiReverseCameraHack(
    private val video: ProjectionVideoControl,
    private val source: TengshiReverseSource,
    private val hold: ReverseCameraHold = ReverseCameraHold.process,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
) : DeviceHack {
    override val id = ID
    private var active = false
    private var stopped = false
    private var wasHolding = false
    // The camera covers us only after the first reading of 1, so only a return after a departure counts.
    private var leftFront = false
    private var stockAsked = false
    private var suppression: VideoSuppression? = null

    override fun start() {
        check(!stopped) { "Stopped Tengshi hack cannot be restarted" }
        if (active) return
        active = true
        stockAsked = false
        hold.arm(clock())
        wasHolding = true
        source.start(::onReading)
    }

    override fun stop() {
        if (stopped) return
        active = false
        stopped = true
        hold.disarm()
        wasHolding = false
        try {
            source.stop()
        } finally {
            suppression?.release()
            suppression = null
        }
    }

    private fun onReading(value: Int?, atMs: Long) {
        if (!active) return
        if (value != null) {
            if (hold.lastValue != value) {
                AppLog.i("TengshiReverse: MainUI reverse state ${hold.lastValue ?: "?"} -> $value")
            }
            if (value == 0) {
                leftFront = false
                stockAsked = false
            }
            hold.record(value, atMs)
        }
        val holding = hold.holds(atMs)
        val inFront = hold.projectionInFront?.invoke() == true
        val reverse = holding && hold.lastValue == 1
        if (reverse && !inFront) leftFront = true
        if (reverse && inFront && leftFront) {
            leftFront = false
            val cause = hold.returnCause(atMs)
            AppLog.i("TengshiReverse: the projection came back while reverse reads 1 ($cause)")
            if (asksStockScreen(cause, stockAsked)) {
                stockAsked = true
                AppLog.i("TengshiReverse: the camera closed in reverse with no start of ours, asking MainUI for its stock screen")
                hold.markOwed(opensProjection = true)
                source.askStockScreen()
            }
        }
        if (reverse && !inFront) {
            if (suppression == null) suppression = video.acquireSuppression("Tengshi reverse camera")
        } else {
            suppression?.release()
            suppression = null
        }
        if (wasHolding && !holding) {
            val owed = hold.takeOwed()
            if (owed != ReverseCameraHold.Owed.NONE) hold.onRaiseOwed?.invoke(owed, causeOfRelease())
        }
        wasHolding = holding
    }

    private fun causeOfRelease(): String = when (hold.lastValue) {
        0 -> "reverse read 0"
        1 -> "MainUI silent for ${ReverseCameraHold.STALE_MS / 1000} s"
        else -> "MainUI silent for ${ReverseCameraHold.FIRST_READING_LIMIT_MS / 1000} s"
    }

    companion object {
        const val ID = "tengshi_mainui.reverse_camera_hold"
        // Work mode 12 (EXD) is what TSBenz units report; GotoExdMode shows their camera.
        const val STOCK_SCREEN_MODE = 12

        fun asksStockScreen(cause: ReverseCameraHold.ReturnCause, askedThisReverse: Boolean): Boolean =
            cause == ReverseCameraHold.ReturnCause.UNIT && !askedThisReverse

        /** Mode 0 counts too when our own sound switch replaced the stock screen's mode with it. */
        fun stockScreenAllowed(workMode: Int?, replacedMode: Int?): Boolean =
            workMode == STOCK_SCREEN_MODE || (workMode == 0 && replacedMode == STOCK_SCREEN_MODE)
    }
}
