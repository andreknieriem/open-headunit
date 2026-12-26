package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticWakePolicyTest {

    @Test
    fun `the automatic wake rule passes only a wireless or empty last connection`() {
        assertTrue(AutomaticWakePolicy.wakes(""))
        assertTrue(AutomaticWakePolicy.wakes(com.andrerinas.openheadunit.utils.Settings.CONNECTION_TYPE_WIFI))
        assertTrue(AutomaticWakePolicy.wakes(com.andrerinas.openheadunit.utils.Settings.CONNECTION_TYPE_NEARBY))
        assertFalse(AutomaticWakePolicy.wakes(com.andrerinas.openheadunit.utils.Settings.CONNECTION_TYPE_USB))
        assertFalse(AutomaticWakePolicy.wakes(com.andrerinas.openheadunit.utils.Settings.CONNECTION_TYPE_SELF))
        assertFalse(AutomaticWakePolicy.wakes("carplay"))
    }

    @Test
    fun `the start-up driver check asks in Always after any session, else only after a wireless one`() {
        val wired = listOf(
            com.andrerinas.openheadunit.utils.Settings.CONNECTION_TYPE_USB,
            com.andrerinas.openheadunit.utils.Settings.CONNECTION_TYPE_SELF
        )
        val wireless = listOf("", com.andrerinas.openheadunit.utils.Settings.CONNECTION_TYPE_WIFI)
        for (last in wired) {
            assertTrue(AutomaticWakePolicy.asksDriverAtStartup(NativeDriverSelectionPolicy.Mode.ALWAYS, last))
            assertFalse(AutomaticWakePolicy.asksDriverAtStartup(NativeDriverSelectionPolicy.Mode.AUTO, last))
            assertFalse(AutomaticWakePolicy.asksDriverAtStartup(NativeDriverSelectionPolicy.Mode.DISABLED, last))
        }
        for (last in wireless) {
            assertTrue(AutomaticWakePolicy.asksDriverAtStartup(NativeDriverSelectionPolicy.Mode.ALWAYS, last))
            assertTrue(AutomaticWakePolicy.asksDriverAtStartup(NativeDriverSelectionPolicy.Mode.AUTO, last))
        }
    }
}
