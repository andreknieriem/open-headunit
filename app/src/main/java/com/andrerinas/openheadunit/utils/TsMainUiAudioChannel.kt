package com.andrerinas.openheadunit.utils

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

/**
 * Topway units with `com.ts.MainUI` move the speakers to the car while its stock screen shows, and
 * move them back only for MainUI's own apps. `forfan.intent.action.CLOSEMEDIA` hands them back, but
 * some MainUI builds also start HOME on it, which throws the projection off. So it is opt-in, through
 * the Topway device profile.
 */
object TsMainUiAudioChannel {

    const val MAINUI_PACKAGE = "com.ts.MainUI"
    private const val ACTION_CLOSE_MEDIA = "forfan.intent.action.CLOSEMEDIA"
    private const val EXTRA_MODE = "mode"
    private const val MODE_STAY = 1
    /** MainUI can still be closing its own screen when the projection resumes, so ask once more. */
    private const val RETRY_DELAY_MS = 1000L

    /** Set by [com.andrerinas.openheadunit.device.TopwayAudioHandbackHack] while it runs. */
    @Volatile internal var handbackEnabled = false
    @Volatile private var present: Boolean? = null
    private val handler: Handler by lazy { Handler(Looper.getMainLooper()) }
    @Volatile private var retryPending = false

    fun isPresent(context: Context): Boolean = present ?: runCatching {
        context.packageManager.getPackageInfo(MAINUI_PACKAGE, 0)
    }.isSuccess.also { present = it }

    /**
     * Ask only when the user turned the handback on and this app plays the audio (Audio Sink on).
     * With Audio Sink off, `CLOSEMEDIA` moves OEM systems (iDrive, NTG5.2) off car Bluetooth.
     */
    internal fun shouldRestore(mainUiPresent: Boolean, audioSinkEnabled: Boolean, handbackEnabled: Boolean): Boolean =
        mainUiPresent && audioSinkEnabled && handbackEnabled

    /** Asks MainUI to hand the speakers back to Android, when [shouldRestore] allows it. */
    fun restore(context: Context, reason: String, audioSinkEnabled: Boolean) {
        if (!shouldRestore(isPresent(context), audioSinkEnabled, handbackEnabled)) return
        val app = context.applicationContext
        send(app)
        retryPending = true
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({
            retryPending = false
            send(app)
        }, RETRY_DELAY_MS)
        AppLog.i("TsMainUiAudioChannel: asked $MAINUI_PACKAGE for Android audio ($reason)")
    }

    /** Cancels any pending retry broadcast when leaving projection. */
    fun cancel() {
        if (!retryPending) return
        retryPending = false
        handler.removeCallbacksAndMessages(null)
    }

    private fun send(context: Context) {
        try {
            // Explicit, so a manifest receiver in MainUI still hears it on Android 8 and later.
            context.sendBroadcast(Intent(ACTION_CLOSE_MEDIA).setPackage(MAINUI_PACKAGE).putExtra(EXTRA_MODE, MODE_STAY))
        } catch (e: Exception) {
            AppLog.w("TsMainUiAudioChannel: broadcast failed: ${e.message}")
        }
    }
}
