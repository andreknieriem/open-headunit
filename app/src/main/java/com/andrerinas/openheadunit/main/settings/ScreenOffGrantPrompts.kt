package com.andrerinas.openheadunit.main.settings

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import com.andrerinas.openheadunit.R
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

/** Asks before removing the screen-off grant; [onRemoved] runs after the removal attempt. */
fun confirmRemoveScreenOffGrant(context: Context, caller: String, onRemoved: () -> Unit) {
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
            onRemoved()
        }
        .setNegativeButton(R.string.cancel, null)
        .show()
}
