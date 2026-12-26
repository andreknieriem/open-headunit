package com.andrerinas.openheadunit.app

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import com.andrerinas.openheadunit.utils.Settings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Verifies [BootCompleteReceiver] strike deduplication and refused-start rollback against the
 * real receiver rather than just [BootLoopPolicy].
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class BootCompleteReceiverTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val context: Context get() = app

    @Before
    fun setUp() {
        BootCompleteReceiver.resetForTest()
        Settings.syncAutoStartOnBootToDeviceStorage(context, true)
        Settings.setBootLoopStrikes(context, 0)
    }

    @After
    fun tearDown() {
        BootCompleteReceiver.resetForTest()
    }

    private fun refusingContext(): Context = object : ContextWrapper(context) {
        override fun startForegroundService(service: Intent?): ComponentName? {
            throw IllegalStateException("Not allowed to start service Intent")
        }

        override fun startService(service: Intent?): ComponentName? {
            throw IllegalStateException("Not allowed to start service Intent")
        }
    }

    @Test
    fun `LOCKED_BOOT_COMPLETED followed by BOOT_COMPLETED takes only one strike`() {
        BootCompleteReceiver().onReceive(context, Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        assertEquals(1, Settings.getBootLoopStrikes(context))

        BootCompleteReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(1, Settings.getBootLoopStrikes(context))

        val shadowApp = Shadows.shadowOf(app)
        val firstStart = shadowApp.nextStartedService
        val secondStart = shadowApp.nextStartedService
        assertNotNull(firstStart)
        assertNotNull(secondStart)
        assertTrue(firstStart.getBooleanExtra(BootCompleteReceiver.EXTRA_BOOT_START, false))
        assertTrue(secondStart.getBooleanExtra(BootCompleteReceiver.EXTRA_BOOT_START, false))
    }

    @Test
    fun `refused start rolls back both the persisted strike and the in-process guard`() {
        Settings.setBootLoopStrikes(context, 1)

        BootCompleteReceiver().onReceive(refusingContext(), Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        assertEquals(1, Settings.getBootLoopStrikes(context))

        // A later broadcast that succeeds must still be able to take the strike for this boot.
        BootCompleteReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(2, Settings.getBootLoopStrikes(context))
    }

    @Test
    fun `refused second broadcast does not erase the strike taken by the first`() {
        BootCompleteReceiver().onReceive(context, Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED))
        assertEquals(1, Settings.getBootLoopStrikes(context))

        BootCompleteReceiver().onReceive(refusingContext(), Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(1, Settings.getBootLoopStrikes(context))
    }
}
