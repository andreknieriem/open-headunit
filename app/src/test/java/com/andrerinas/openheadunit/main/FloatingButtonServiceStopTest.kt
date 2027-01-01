package com.andrerinas.openheadunit.main

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28])
class FloatingButtonServiceStopTest {
    @Test fun `stop records a stop and issues no start`() {
        val app = RuntimeEnvironment.getApplication()
        FloatingButtonService.stop(app)
        val shadow = shadowOf(app)
        assertNull(shadow.nextStartedService)
        assertEquals(
            FloatingButtonService::class.java.name,
            shadow.nextStoppedService?.component?.className
        )
    }
}
