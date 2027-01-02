package com.andrerinas.openheadunit.device

import android.content.Context

/** The Play build has no keep-alive. Keep the signatures identical to the github copy. */
object HcnKeepAlive {
    val profiles: List<DeviceProfile> = emptyList()

    fun isActive(context: Context): Boolean = false

    fun duckForPrompts(context: Context): Boolean = false

    fun screenOffGrantBlockedRes(context: Context): Int = 0
}
