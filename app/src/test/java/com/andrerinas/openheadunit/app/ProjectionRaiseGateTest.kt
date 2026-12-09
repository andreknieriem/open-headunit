package com.andrerinas.openheadunit.app

import android.app.Activity
import org.junit.After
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
    }

    @Test fun `a pause no one explains is a cover pause`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        assertTrue(ProjectionRaiseGate.isCoverPause(activity, false))
        assertFalse(ProjectionRaiseGate.isCoverPause(activity, true))
        activity.finish()
        assertFalse(ProjectionRaiseGate.isCoverPause(activity, false))
    }
}
