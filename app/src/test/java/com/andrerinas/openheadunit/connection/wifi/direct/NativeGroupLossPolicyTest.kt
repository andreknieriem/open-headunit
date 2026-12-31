package com.andrerinas.openheadunit.connection.wifi.direct

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeGroupLossPolicyTest {

    @Test
    fun `a Native group this unit owned is dropped when the platform removes it`() {
        assertTrue(NativeGroupLossPolicy.invalidatesOnDisconnect(isNativeMode = true, wasGroupOwner = true))
    }

    @Test
    fun `another mode's group is left to that mode`() {
        assertFalse(NativeGroupLossPolicy.invalidatesOnDisconnect(isNativeMode = false, wasGroupOwner = true))
    }

    @Test
    fun `a disconnect from a group this unit did not own changes nothing`() {
        assertFalse(NativeGroupLossPolicy.invalidatesOnDisconnect(isNativeMode = true, wasGroupOwner = false))
    }

    @Test
    fun `neither condition, nothing to drop`() {
        assertFalse(NativeGroupLossPolicy.invalidatesOnDisconnect(isNativeMode = false, wasGroupOwner = false))
    }

    @Test
    fun `a group we still own under our name outlived the broadcast`() {
        assertTrue(NativeGroupLossPolicy.stillOurs(true, true, "DIRECT-ab-car", "DIRECT-ab-car"))
    }

    @Test
    fun `no group, another owner or another name is a loss`() {
        assertFalse(NativeGroupLossPolicy.stillOurs(false, false, null, "DIRECT-ab-car"))
        assertFalse(NativeGroupLossPolicy.stillOurs(true, false, "DIRECT-ab-car", "DIRECT-ab-car"))
        assertFalse(NativeGroupLossPolicy.stillOurs(true, true, "DIRECT-cd-car", "DIRECT-ab-car"))
        assertFalse(NativeGroupLossPolicy.stillOurs(true, true, null, null))
    }

    @Test
    fun `before the first group info the requested name decides`() {
        assertTrue(NativeGroupLossPolicy.stillOurs(true, true, "DIRECT-ab-car", null, "DIRECT-ab-car"))
        assertFalse(NativeGroupLossPolicy.stillOurs(true, true, "DIRECT-cd-car", null, "DIRECT-ab-car"))
        assertFalse(NativeGroupLossPolicy.stillOurs(true, false, "DIRECT-ab-car", null, "DIRECT-ab-car"))
        assertFalse(NativeGroupLossPolicy.stillOurs(false, false, null, null, "DIRECT-ab-car"))
    }

    @Test
    fun `before the first group info an owned group is kept when no name was requested`() {
        assertTrue(NativeGroupLossPolicy.stillOurs(true, true, "DIRECT-ab-car", null, null))
        assertFalse(NativeGroupLossPolicy.stillOurs(true, false, "DIRECT-ab-car", null, null))
    }
}
