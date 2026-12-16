package com.andrerinas.openheadunit.app

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.os.SystemClock
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.ConnectionIssue
import com.andrerinas.openheadunit.utils.ConnectionIssues
import com.andrerinas.openheadunit.utils.Settings
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The Android half of [FrameworkRestartPolicy]: keeps the mark, and raises or retires the record. */
object FrameworkRestartWatch {

    @Volatile private var survival: Job? = null

    /** New on every kernel boot, and unchanged when only the Android framework restarts. */
    private val bootId: String? by lazy {
        try {
            File("/proc/sys/kernel/random/boot_id").readText().trim().ifEmpty { null }
        } catch (e: Exception) {
            AppLog.d("FrameworkRestartWatch: no kernel boot id, so a restart cannot be told apart: ${e.message}")
            null
        }
    }

    /** Call when a phone gets our group's credentials. Blocks on the write. */
    fun phoneOnGroup(context: Context) {
        val boot = bootId ?: return
        val stored = PhoneOnGroupMark.decode(Settings.getPhoneOnGroupMark(context))
        if (FrameworkRestartPolicy.awaitsVerdict(stored, boot, Process.myPid(), SystemClock.elapsedRealtime())) return
        Settings.setPhoneOnGroupMark(
            context, PhoneOnGroupMark(boot, Process.myPid(), SystemClock.elapsedRealtime()).encode()
        )
    }

    /**
     * Marks the session, and retires the record once it has run for longer than any restart took.
     * Timed in the session, as many drives end in a power cut. The delay does not run in sleep.
     */
    fun sessionStarted(
        context: Context,
        scope: CoroutineScope = CoroutineScope(Dispatchers.IO),
        retire: () -> Unit = { ConnectionIssues.clear(context, ConnectionIssue.WIFI_DIRECT_RESTARTS_UNIT) },
        isLive: () -> Boolean
    ) {
        phoneOnGroup(context)
        survival?.cancel()
        survival = scope.launch {
            delay(FrameworkRestartPolicy.WINDOW_MS)
            if (isLive()) retire()
        }
    }

    /** The vendor wake broadcasts are left out: they arrive with the framework still up. */
    fun onBootBroadcast(
        context: Context,
        action: String?,
        raise: () -> Unit = { ConnectionIssues.raise(context, ConnectionIssue.WIFI_DIRECT_RESTARTS_UNIT) }
    ) {
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_LOCKED_BOOT_COMPLETED) return
        val mark = PhoneOnGroupMark.decode(Settings.getPhoneOnGroupMark(context)) ?: return
        val now = SystemClock.elapsedRealtime()
        if (!FrameworkRestartPolicy.restarted(mark, bootId, Process.myPid(), now, Build.VERSION.SDK_INT)) return
        // Spent, so the second broadcast of the same boot does not raise it again.
        Settings.setPhoneOnGroupMark(context, null)
        AppLog.w(
            "FrameworkRestartWatch: Android on this unit restarted ${(now - mark.atElapsedMs) / 1000}s after a phone " +
                "was put on our WiFi Direct group (same kernel boot). The Hotspot network transport avoids WiFi Direct."
        )
        raise()
    }
}
