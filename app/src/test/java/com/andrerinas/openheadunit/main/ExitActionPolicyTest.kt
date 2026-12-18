package com.andrerinas.openheadunit.main

import com.andrerinas.openheadunit.main.ExitActionPolicy.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class ExitActionPolicyTest {

    private val bools = listOf(false, true)

    @Test fun `setting on stops the service for every auto-start mix`() {
        for (boot in bools) for (screen in bools) for (usb in bools) {
            assertEquals(Action.STOP_SERVICE, ExitActionPolicy.homeExit(true, boot, screen, usb))
        }
    }

    @Test fun `setting off disconnects when any auto-start is on`() {
        assertEquals(Action.DISCONNECT, ExitActionPolicy.homeExit(false, true, false, false))
        assertEquals(Action.DISCONNECT, ExitActionPolicy.homeExit(false, false, true, false))
        assertEquals(Action.DISCONNECT, ExitActionPolicy.homeExit(false, false, false, true))
    }

    @Test fun `setting off stops the service when no auto-start is on`() {
        assertEquals(Action.STOP_SERVICE, ExitActionPolicy.homeExit(false, false, false, false))
    }

    @Test fun `dialog stop follows the setting`() {
        assertEquals(Action.STOP_SERVICE, ExitActionPolicy.dialogStop(true))
        assertEquals(Action.DISCONNECT, ExitActionPolicy.dialogStop(false))
    }

    @Test fun `remove from recents follows exit stops everything`() {
        assertEquals(true, ExitActionPolicy.removeFromRecents(true))
        assertEquals(false, ExitActionPolicy.removeFromRecents(false))
    }

    @Test fun `onTaskRemoved restarts only when service is not shutting down`() {
        assertEquals(true, ExitActionPolicy.shouldRestartOnTaskRemoved(isDestroying = false, destroyIsUserStop = false))
        assertEquals(false, ExitActionPolicy.shouldRestartOnTaskRemoved(isDestroying = true, destroyIsUserStop = false))
        assertEquals(false, ExitActionPolicy.shouldRestartOnTaskRemoved(isDestroying = false, destroyIsUserStop = true))
        assertEquals(false, ExitActionPolicy.shouldRestartOnTaskRemoved(isDestroying = true, destroyIsUserStop = true))
    }
}
