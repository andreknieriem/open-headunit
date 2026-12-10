package com.andrerinas.openheadunit.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BootScreenPolicyTest {

    @Test
    fun `start on boot opens the screen by default`() {
        assertTrue(BootScreenPolicy.opensScreen(startOnBoot = true, waitInBackground = false, sessionActive = false))
    }

    @Test
    fun `waiting in the background keeps the screen closed`() {
        assertFalse(BootScreenPolicy.opensScreen(startOnBoot = true, waitInBackground = true, sessionActive = false))
    }

    @Test
    fun `nothing opens when start on boot is off`() {
        assertFalse(BootScreenPolicy.opensScreen(startOnBoot = false, waitInBackground = false, sessionActive = false))
        assertFalse(BootScreenPolicy.opensScreen(startOnBoot = false, waitInBackground = true, sessionActive = false))
    }

    @Test
    fun `a live session keeps the screen as it is`() {
        assertFalse(BootScreenPolicy.opensScreen(startOnBoot = true, waitInBackground = false, sessionActive = true))
    }

    @Test
    fun `waiting in the background still wins with a live session`() {
        assertFalse(BootScreenPolicy.opensScreen(startOnBoot = true, waitInBackground = true, sessionActive = true))
    }
}
