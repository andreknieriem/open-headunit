package com.andrerinas.openheadunit.connection.bluetooth.goc

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.ConnectionIssue
import com.andrerinas.openheadunit.utils.ConnectionIssues

/** Listens to `com.bt.bc03`'s broadcasts for as long as the service runs. */
object VendorBtWatch {

    private const val VENDOR_PACKAGE = "com.bt.bc03"
    private var receiver: BroadcastReceiver? = null
    @Volatile private var calls: VendorCallState? = null

    fun start(context: Context) {
        if (receiver != null || !isVendorInstalled(context)) return
        val state = VendorCallState()
        calls = state
        val detector = VendorBtRetryLoopDetector()
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val now = SystemClock.elapsedRealtime()
                val wasUp = state.isUp(now)
                state.onAction(intent.action, now)
                val up = state.isUp(now)
                if (up != wasUp) AppLog.i("VendorBtWatch: vendor call ${if (up) "up" else "down"}")
                val verdict = when (intent.action) {
                    VendorBtRetryLoopDetector.ACTION_HFP_RELEASE -> detector.onRelease(now)
                    VendorBtRetryLoopDetector.ACTION_CONNECTION_CHANGE ->
                        detector.onConnectionChange(intent.getIntExtra(VendorBtRetryLoopDetector.EXTRA_CONNECTION_EVENT, -1), now)
                    else -> VendorBtRetryLoopDetector.Verdict.NONE
                }
                when (verdict) {
                    VendorBtRetryLoopDetector.Verdict.RAISE -> {
                        AppLog.w("VendorBtWatch: the unit's Bluetooth keeps paging a paired phone that never connects; WiFi loses airtime on each try.")
                        ConnectionIssues.raiseOnce(c, ConnectionIssue.UNIT_BLUETOOTH_RETRY_LOOP)
                    }
                    VendorBtRetryLoopDetector.Verdict.CLEAR ->
                        ConnectionIssues.clear(c, ConnectionIssue.UNIT_BLUETOOTH_RETRY_LOOP)
                    VendorBtRetryLoopDetector.Verdict.NONE -> {}
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(VendorCallState.ACTION_INCOMING)
            addAction(VendorCallState.ACTION_OUTGOING)
            addAction(VendorCallState.ACTION_ONLINE)
            addAction(VendorCallState.ACTION_END)
            addAction(VendorCallState.ACTION_HFP_ESTABLISHED)
            addAction(VendorCallState.ACTION_HFP_RELEASE)
            addAction(VendorBtRetryLoopDetector.ACTION_CONNECTION_CHANGE)
        }
        ContextCompat.registerReceiver(context, r, filter, ContextCompat.RECEIVER_EXPORTED)
        receiver = r
    }

    fun stop(context: Context) {
        val r = receiver ?: return
        receiver = null
        calls = null
        try { context.unregisterReceiver(r) } catch (_: Exception) {}
    }

    fun isCallUp(): Boolean = calls?.isUp(SystemClock.elapsedRealtime()) == true

    private fun isVendorInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(VENDOR_PACKAGE, 0)
        true
    } catch (e: Exception) {
        false
    }
}
