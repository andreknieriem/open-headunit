package com.andrerinas.openheadunit.main.settings

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.fragment.app.Fragment
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.device.HcnKeepAlive
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.ScreenPower
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/*
 * The screen-off device admin grant that "Turn the screen off too" and "Lock again when idle"
 * share: the system prompt that grants it, and the confirmation that removes it.
 */

/** Opens the system's device admin prompt for the screen-off grant; the caller refreshes in onResume. */
fun requestScreenOffGrant(context: Context, caller: String) {
    val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
        putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, ScreenPower.adminComponent(context))
        putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, context.getString(R.string.external_power_grant_explanation))
    }
    try {
        context.startActivity(intent)
    } catch (e: Exception) {
        AppLog.w("$caller: device admin prompt unavailable: ${e.message}")
    }
}

/**
 * Asks before removing the screen-off grant. [onRemoved] runs once the grant reads as gone, or
 * after a short wait at the latest (see [ScreenOffGrantRemovalPolicy]), and only while [fragment]
 * still shows its page.
 */
fun confirmRemoveScreenOffGrant(fragment: Fragment, caller: String, onRemoved: () -> Unit) {
    val context = fragment.requireContext()
    val blockedRes = HcnKeepAlive.screenOffGrantBlockedRes(context)
    if (blockedRes != 0) {
        AppLog.i("$caller: the screen-off grant is the device owner; not removed here")
        MaterialAlertDialogBuilder(context, R.style.DarkAlertDialog)
            .setTitle(R.string.external_power_grant_label)
            .setMessage(blockedRes)
            .setPositiveButton(android.R.string.ok, null)
            .show()
        return
    }
    MaterialAlertDialogBuilder(context, R.style.DarkAlertDialog)
        .setTitle(R.string.external_power_grant_label)
        .setMessage(R.string.external_power_grant_remove_message)
        .setPositiveButton(R.string.external_power_grant_remove) { _, _ ->
            try {
                val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                dpm.removeActiveAdmin(ScreenPower.adminComponent(context))
            } catch (e: Exception) {
                AppLog.w("$caller: could not remove the device admin: ${e.message}")
            }
            whenGrantRemoved(fragment, onRemoved)
        }
        .setNegativeButton(R.string.cancel, null)
        .show()
}

/**
 * removeActiveAdmin returns before the removal is done, so a refresh right after it still shows
 * the grant as held. Checks again until it is gone, then calls [onRemoved].
 */
private fun whenGrantRemoved(fragment: Fragment, onRemoved: () -> Unit) {
    val handler = Handler(Looper.getMainLooper())
    val startedAt = SystemClock.elapsedRealtime()
    val check = object : Runnable {
        override fun run() {
            if (!fragment.isAdded || fragment.view == null) return
            val stillGranted = ScreenPower.hasLockGrant(fragment.requireContext())
            val elapsedMs = SystemClock.elapsedRealtime() - startedAt
            if (ScreenOffGrantRemovalPolicy.shouldCheckAgain(stillGranted, elapsedMs)) {
                handler.postDelayed(this, ScreenOffGrantRemovalPolicy.RECHECK_MS)
            } else {
                onRemoved()
            }
        }
    }
    check.run()
}
