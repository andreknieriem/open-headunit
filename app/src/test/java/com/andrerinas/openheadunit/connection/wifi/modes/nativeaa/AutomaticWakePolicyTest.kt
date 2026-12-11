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
}
