package com.andrerinas.openheadunit.app

import android.app.Activity
import android.os.SystemClock
import com.andrerinas.openheadunit.connection.self.SelfModeCallRaisePolicy.Trigger
import com.andrerinas.openheadunit.device.ReverseCameraHold
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [28])
class ProjectionRaiseGateTest {

    @After fun reset() {
        ProjectionRaiseGate.noteOurScreenInFront()
        ReverseCameraHold.process.disarm()
    }

    @Test fun `a pause no one explains is a cover pause`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        assertTrue(ProjectionRaiseGate.isCoverPause(activity, false))
        assertFalse(ProjectionRaiseGate.isCoverPause(activity, true))
        activity.finish()
        assertFalse(ProjectionRaiseGate.isCoverPause(activity, false))
    }

    @Test fun `a held Bluetooth start is owed as one`() {
        val now = SystemClock.elapsedRealtime()
        val hold = ReverseCameraHold.process
        hold.arm(now)
        hold.record(1, now)
        assertFalse(ProjectionRaiseGate.allows(Trigger.BLUETOOTH, false))
        assertEquals(ReverseCameraHold.Owed.BLUETOOTH_HOME, hold.owed)
        hold.disarm()
        hold.arm(now)
        hold.record(1, now)
        assertFalse(ProjectionRaiseGate.allows(Trigger.BOOT, false))
        assertEquals(ReverseCameraHold.Owed.HOME, hold.owed)
    }
}
