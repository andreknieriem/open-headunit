package com.andrerinas.openheadunit.device

import android.app.admin.DevicePolicyManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.app.ScreenOffAdminReceiver
import com.andrerinas.openheadunit.utils.AppLog
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Device owner keep-alive for HCN firmware. The playstore copy has the same signatures and does nothing. */
object HcnKeepAlive {
    private const val TAG = "HcnKeepAlive"
    private const val KEEP_ALIVE_HACK_ID = "hcn.keep_alive"

    val profiles: List<DeviceProfile> = listOf(
        DeviceProfile(
            "hcn",
            R.string.device_specific_model_hcn,
            listOf(DeviceHackDefinition(
                id = KEEP_ALIVE_HACK_ID,
                titleResId = R.string.device_specific_hcn_keep_alive,
                descriptionResId = R.string.device_specific_hcn_keep_alive_summary,
                helpResId = R.string.device_specific_hcn_keep_alive_help,
                preferenceKey = "device-specific-hcn-keep-alive",
                checkingResId = R.string.device_specific_mcu_checking,
                unavailableResId = R.string.device_specific_hcn_keep_alive_unavailable,
                isAvailable = { isSourceServicePresent() },
                scope = DeviceHackScope.SERVICE,
                externalState = ::isDeviceOwner,
                onExternalToggle = ::onToggle,
                create = { context, _ -> LogStateHack(context) }
            )),
            isOffered = { HcnKeepAlivePolicy.offered(isSourceServicePresent(), isDeviceOwner(it)) }
        )
    )

    fun isActive(context: Context): Boolean =
        HcnKeepAlivePolicy.active(isSourceServicePresent(), isDeviceOwner(context))

    /** The device owner admin cannot be removed: removeActiveAdmin throws. 0 when it can be. */
    fun screenOffGrantBlockedRes(context: Context): Int =
        if (isDeviceOwner(context)) R.string.external_power_grant_is_device_owner else 0

    /** A test replaces this: no JVM holds the firmware class. */
    internal var sourceServiceCheck: () -> Boolean = {
        try {
            Class.forName(HcnKeepAlivePolicy.SOURCE_SERVICE_CLASS, false, ClassLoader.getSystemClassLoader())
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun isSourceServicePresent(): Boolean = sourceServiceCheck()

    private fun isDeviceOwner(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN_MR2) return false
        return try {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            dpm.isDeviceOwnerApp(context.packageName)
        } catch (e: Exception) {
            AppLog.w("$TAG: could not read the device owner state: ${e.message}")
            false
        }
    }

    private fun release(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return false
        return try {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            @Suppress("DEPRECATION")
            dpm.clearDeviceOwnerApp(context.packageName)
            AppLog.i("$TAG: device owner released")
            true
        } catch (e: SecurityException) {
            AppLog.w("$TAG: could not release the device owner: ${e.message}")
            false
        }
    }

    /** The switch stores nothing: it shows the adb steps, or asks and then releases. */
    private fun onToggle(context: Context, enabled: Boolean, done: (Int) -> Unit) {
        val dialog = MaterialAlertDialogBuilder(context, R.style.DarkAlertDialog)
            .setTitle(R.string.device_specific_hcn_keep_alive)
            .setNegativeButton(R.string.cancel, null)
        if (enabled) {
            val command = HcnKeepAlivePolicy.setOwnerCommand(
                context.packageName, ScreenOffAdminReceiver::class.java.name
            )
            dialog.setMessage(context.getString(R.string.device_specific_hcn_keep_alive_steps, command))
                .setPositiveButton(R.string.device_specific_hcn_keep_alive_copy) { _, _ ->
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("adb", command))
                }
        } else {
            dialog.setMessage(R.string.device_specific_hcn_keep_alive_release_message)
                .setPositiveButton(R.string.device_specific_hcn_keep_alive_release) { _, _ ->
                    done(if (release(context)) 0 else R.string.device_specific_hcn_keep_alive_release_failed)
                }
        }
        dialog.show()
    }

    /** Puts the keep-alive state in a reporter's log when the service starts. */
    private class LogStateHack(private val context: Context) : DeviceHack {
        override val id = KEEP_ALIVE_HACK_ID

        override fun start() {
            AppLog.i("$TAG: device owner=${isDeviceOwner(context)}, SourceService=${isSourceServicePresent()}")
        }

        override fun stop() {}
    }
}
