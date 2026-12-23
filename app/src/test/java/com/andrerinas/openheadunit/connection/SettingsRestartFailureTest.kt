package com.andrerinas.openheadunit.connection

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*

class SettingsRestartFailureTest {
    private fun manager(flow: MutableStateFlow<CommManager.ConnectionState>): CommManager =
        mock(CommManager::class.java, CALLS_REAL_METHODS).also { manager ->
            for ((name, value) in listOf("_connectionState" to flow, "connectionState" to flow,
                "transportLifecycleLock" to Any())) {
                CommManager::class.java.getDeclaredField(name).apply { isAccessible = true }.set(manager, value)
            }
        }

    @Test fun `same Save launch failure preserves its automatic fallback`() = runBlocking {
        val saved = CommManager.ConnectionState.Disconnected(reason = CommManager.DisconnectReason.SETTINGS_RESTART)
        val flow = MutableStateFlow<CommManager.ConnectionState>(saved)
        val manager = manager(flow)
        var rearms = 0
        SettingsRestartRecovery.run(0, { saved.acceptsSettingsRestart(flow.value) },
            { manager.reportError("No launch method succeeded", saved) }, { rearms++ })
        assertSame(saved, flow.value)
        assertEquals(1, rearms)
    }

    @Test fun `late Save failures cannot replace a newer connection or revive cancelled recovery`() = runBlocking {
        for (replacement in listOf(CommManager.ConnectionState.Connecting, CommManager.ConnectionState.Connected,
            CommManager.ConnectionState.Disconnected(), CommManager.ConnectionState.Error("new failure"))) {
            val saved = CommManager.ConnectionState.Disconnected(reason = CommManager.DisconnectReason.SETTINGS_RESTART)
            val flow = MutableStateFlow<CommManager.ConnectionState>(replacement)
            manager(flow).reportError("old Save failure", saved)
            assertSame(replacement, flow.value)
            assertFalse(saved.acceptsSettingsRestart(flow.value))
        }
        val saved = CommManager.ConnectionState.Disconnected(reason = CommManager.DisconnectReason.SETTINGS_RESTART,
            settingsRestartUntilMs = Long.MAX_VALUE)
        val flow = MutableStateFlow<CommManager.ConnectionState>(saved)
        val manager = manager(flow)
        manager.disconnect() // Already Disconnected: the real early-return path must still revoke Save.
        manager.reportError("cancelled Save failure", saved)
        assertSame(saved, flow.value)
        assertFalse(saved.acceptsSettingsRestart(flow.value))
        assertFalse(saved.holdsSettingsWake(0))
        SettingsRestartRecovery.run(0, { saved.acceptsSettingsRestart(flow.value) },
            { fail("cancelled retry") }, { fail("cancelled fallback") })
    }

    @Test fun `discovery stays off the server while a restart waits to dial it`(): Unit = mockStatic(android.os.SystemClock::class.java).use { clock ->
        fun saved(endpoint: Pair<String, Int>?, untilMs: Long) = CommManager.ConnectionState.Disconnected(
            reason = CommManager.DisconnectReason.SETTINGS_RESTART, restartEndpoint = endpoint, settingsRestartUntilMs = untilMs)
        fun busy(state: CommManager.ConnectionState) = manager(MutableStateFlow(state)).isBusy
        val server = "10.0.2.2" to 5277
        assertTrue(busy(saved(server, Long.MAX_VALUE)))
        assertFalse("window over", busy(saved(server, 0L)))
        assertFalse("no server to dial", busy(saved(null, Long.MAX_VALUE)))
        assertFalse("cancelled", busy(saved(server, Long.MAX_VALUE).also { it.cancelSettingsRestart() }))
        assertFalse("ordinary end", busy(CommManager.ConnectionState.Disconnected()))

        // Nothing releases this hold: a stale cleanup or a stopped service never runs the retry.
        fun at(ms: Long) = clock.`when`<Long> { android.os.SystemClock.elapsedRealtime() }.thenReturn(ms)
        val unreleased = saved(server, 100L + SettingsRestartRecovery.WINDOW_MS)
        at(3_099L)
        assertTrue(busy(unreleased))
        at(3_100L)
        assertFalse("wait over, never released", busy(unreleased))
        unreleased.startServerRedialWait(5_000L) // teardown ran long: the dial is at 8 s
        at(7_999L)
        assertTrue(busy(unreleased))
        at(8_000L)
        assertFalse(busy(unreleased))
    }
}
