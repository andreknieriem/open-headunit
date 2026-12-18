package com.andrerinas.openheadunit.app

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Process
import android.os.SystemClock
import com.andrerinas.openheadunit.utils.Settings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The wiring: the real receiver spends the mark on a restart, and on nothing else. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class FrameworkRestartWatchTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun storedMark() = PhoneOnGroupMark.decode(Settings.getPhoneOnGroupMark(context))

    private fun markFromAnEarlierProcess() {
        FrameworkRestartWatch.phoneOnGroup(context)
        Settings.setPhoneOnGroupMark(context, storedMark()!!.copy(pid = Process.myPid() + 1).encode())
    }

    @Test
    fun `a phone on the group is marked with this process and time`() {
        FrameworkRestartWatch.phoneOnGroup(context)
        assertEquals(Process.myPid(), storedMark()!!.pid)
        assertEquals(SystemClock.elapsedRealtime(), storedMark()!!.atElapsedMs)
    }

    @Test
    fun `the boot broadcast after a restart spends the mark`() {
        markFromAnEarlierProcess()
        BootCompleteReceiver().onReceive(context, Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        assertNull(storedMark())
    }

    @Test
    fun `a vendor wake broadcast leaves the mark`() {
        markFromAnEarlierProcess()
        BootCompleteReceiver().onReceive(context, Intent("xy.android.acc.on"))
        assertNotNull(storedMark())
    }

    @Test
    fun `a boot broadcast in the process that wrote the mark leaves it`() {
        FrameworkRestartWatch.phoneOnGroup(context)
        BootCompleteReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertNotNull(storedMark())
    }

    @Test
    fun `a restart raises the record once for the two boot broadcasts`() {
        markFromAnEarlierProcess()
        var raised = 0
        for (action in listOf(Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED)) {
            FrameworkRestartWatch.onBootBroadcast(context, action, raise = { raised++ })
        }
        assertEquals(1, raised)
    }

    @Test
    fun `a phone back before the boot broadcast does not hide the restart`() {
        markFromAnEarlierProcess()
        FrameworkRestartWatch.phoneOnGroup(context)
        var raised = 0
        FrameworkRestartWatch.onBootBroadcast(context, Intent.ACTION_BOOT_COMPLETED, raise = { raised++ })
        assertEquals(1, raised)
    }

    @Test
    fun `only a session still live after the window retires the record`() = runTest {
        for (live in listOf(true, false)) {
            var retired = 0
            FrameworkRestartWatch.sessionStarted(context, this, retire = { retired++ }, isLive = { live })
            advanceTimeBy(FrameworkRestartPolicy.WINDOW_MS)
            assertEquals(0, retired)
            runCurrent()
            assertEquals(if (live) 1 else 0, retired)
        }
        assertNotNull(storedMark())
    }
}
