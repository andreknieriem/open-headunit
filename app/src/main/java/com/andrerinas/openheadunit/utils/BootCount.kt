package com.andrerinas.openheadunit.utils

import android.content.Context
import android.os.Build
import android.provider.Settings

object BootCount {

    /** Null below API 24, where the platform does not count boots and tethering used a fixed address. */
    fun read(context: Context): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null
        return try {
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1).takeIf { it >= 0 }
        } catch (e: Exception) {
            null
        }
    }
}
