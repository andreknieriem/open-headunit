package com.andrerinas.openheadunit.utils

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.andrerinas.openheadunit.App

/**
 * The one seam every toast goes through. Connection, disconnect and mode-switch status takes the
 * default and obeys the setting, which is what its description promises; pass [force] for anything
 * that must arrive whatever the setting says, meaning a failure, a refusal, or a confirmation
 * outside the connection flow. A null context skips: a toast is never worth a crash.
 */
object ToastUtils {
    @JvmStatic
    fun showToast(context: Context?, text: String, duration: Int = Toast.LENGTH_SHORT, force: Boolean = false) {
        if (context == null) return
        if (force || isToastEnabled(context)) {
            onMain { Toast.makeText(context, text, duration).show() }
        }
    }

    @JvmStatic
    fun showToast(context: Context?, resId: Int, duration: Int = Toast.LENGTH_SHORT, force: Boolean = false) {
        if (context == null) return
        if (force || isToastEnabled(context)) {
            onMain { Toast.makeText(context, resId, duration).show() }
        }
    }

    /** A toast made on a thread with no looper throws, and the wake loop calls from a worker. */
    private fun onMain(show: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) show() else Handler(Looper.getMainLooper()).post(show)
    }

    private fun isToastEnabled(context: Context): Boolean {
        return try {
            App.provide(context).settings.showToastMessages
        } catch (_: Exception) {
            true
        }
    }
}
