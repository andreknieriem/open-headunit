package com.andrerinas.openheadunit.aap

import android.content.Intent
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.AppComponent
import com.andrerinas.openheadunit.app.ProjectionRaiseGate
import com.andrerinas.openheadunit.connection.CommManager
import com.andrerinas.openheadunit.device.ReverseCameraHold
import com.andrerinas.openheadunit.main.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.CALLS_REAL_METHODS
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doNothing
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Runs the real replayAfterReverse on a mocked service and reads the intent it starts. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [28])
class AapServiceReverseReplayTest {

    @Before @After fun reset() {
        ProjectionRaiseGate.noteOurScreenInFront()
        ReverseCameraHold.process.disarm()
    }

    private fun startedBy(owed: ReverseCameraHold.Owed): Intent {
        val connection = mock<CommManager>()
        whenever(connection.isConnected).thenReturn(false)
        val component = mock<AppComponent>()
        whenever(component.commManager).thenReturn(connection)
        val app = mock<App>()
        App::class.java.getDeclaredField("component\$delegate")
            .apply { isAccessible = true }.set(app, lazyOf(component))
        val service = mock<AapService>(defaultAnswer = CALLS_REAL_METHODS)
        doReturn(app).whenever(service).applicationContext
        doReturn("com.andrerinas.headunitrevived").whenever(service).packageName
        doNothing().whenever(service).startActivity(org.mockito.kotlin.any())
        AapService::class.java.getDeclaredMethod(
            "replayAfterReverse", ReverseCameraHold.Owed::class.java, String::class.java
        ).apply { isAccessible = true }.invoke(service, owed, "test")
        val captor = argumentCaptor<Intent>()
        verify(service, times(1)).startActivity(captor.capture())
        return captor.firstValue
    }

    @Test fun `a held Bluetooth start comes back with its launch source`() {
        val intent = startedBy(ReverseCameraHold.Owed.BLUETOOTH_HOME)
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        assertEquals(MainActivity.LAUNCH_SOURCE_BLUETOOTH, intent.getStringExtra(MainActivity.EXTRA_LAUNCH_SOURCE))
    }

    @Test fun `a held home comes back as a boot start`() {
        val intent = startedBy(ReverseCameraHold.Owed.HOME)
        assertEquals("Boot auto-start", intent.getStringExtra(MainActivity.EXTRA_LAUNCH_SOURCE))
    }
}
