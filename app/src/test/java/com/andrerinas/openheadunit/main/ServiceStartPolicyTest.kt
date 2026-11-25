package com.andrerinas.openheadunit.main

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceStartPolicyTest {
    @Test fun `a launch by hand with no service waits for the first frame`() {
        assertTrue(ServiceStartPolicy.waitsForFirstFrame(null, serviceRunning = false))
    }

    @Test fun `an automatic launch starts the service at once`() {
        assertFalse(ServiceStartPolicy.waitsForFirstFrame("USB auto-start", serviceRunning = false))
        assertFalse(ServiceStartPolicy.waitsForFirstFrame(MainActivity.LAUNCH_SOURCE_BLUETOOTH, serviceRunning = false))
        assertFalse(ServiceStartPolicy.waitsForFirstFrame("some other source", serviceRunning = false))
    }

    @Test fun `a running service needs no wait`() {
        assertFalse(ServiceStartPolicy.waitsForFirstFrame(null, serviceRunning = true))
    }

    @Test fun `the deferred start goes only to a service that does not run yet`() {
        assertTrue(ServiceStartPolicy.sendsDeferredStart(serviceRunning = false))
        assertFalse(ServiceStartPolicy.sendsDeferredStart(serviceRunning = true))
    }
}
