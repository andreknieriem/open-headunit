package com.andrerinas.openheadunit.app

import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BootWakeLockPolicyTest {

    private val accOffActions = setOf(
        "autochips.intent.action.QB_POWEROFF",
        "com.fyt.boot.ACCOFF",
        "android.intent.action.QUICKBOOT_POWEROFF",
        "com.microntek.boot.ACCOFF"
    )

    @Test
    fun releasesOnExplicitAccOffBroadcasts() {
        for (action in accOffActions) {
            assertTrue(
                "Expected release for $action",
                BootWakeLockPolicy.shouldReleaseOnWakeDetect(action, accOffActions)
            )
        }
    }

    @Test
    fun releasesOnScreenOffForUnitsWithoutAccBroadcast() {
        assertTrue(
            BootWakeLockPolicy.shouldReleaseOnWakeDetect(Intent.ACTION_SCREEN_OFF, accOffActions)
        )
    }

    @Test
    fun releasesOnShutdown() {
        assertTrue(
            BootWakeLockPolicy.shouldReleaseOnWakeDetect(Intent.ACTION_SHUTDOWN, accOffActions)
        )
    }

    @Test
    fun keepsWakeLockOnWakeAndNonSleepBroadcasts() {
        val keepActions = listOf(
            Intent.ACTION_SCREEN_ON,
            Intent.ACTION_USER_PRESENT,
            Intent.ACTION_POWER_CONNECTED,
            Intent.ACTION_POWER_DISCONNECTED,
            "autochips.intent.action.QB_POWERON",
            "com.fyt.boot.ACCON"
        )
        for (action in keepActions) {
            assertFalse(
                "Did not expect release for $action",
                BootWakeLockPolicy.shouldReleaseOnWakeDetect(action, accOffActions)
            )
        }
    }
}
