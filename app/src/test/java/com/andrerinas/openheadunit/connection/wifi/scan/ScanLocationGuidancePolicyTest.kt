package com.andrerinas.openheadunit.connection.wifi.scan

import org.junit.Assert.assertEquals
import org.junit.Test

class ScanLocationGuidancePolicyTest {

    @Test
    fun `network location enabled always prioritizes network location guidance`() {
        for (scanAlways in listOf(true, false, null)) {
            assertEquals(
                ScanLocationGuidancePolicy.Status.NETWORK_LOCATION_ON,
                ScanLocationGuidancePolicy.assess(
                    networkLocationEnabled = true,
                    wifiScanAlwaysAvailable = scanAlways
                )
            )
        }
    }

    @Test
    fun `background Wi-Fi scanning alone reports scan-always status`() {
        for (networkLocation in listOf(false, null)) {
            assertEquals(
                ScanLocationGuidancePolicy.Status.SCAN_ALWAYS_ONLY,
                ScanLocationGuidancePolicy.assess(
                    networkLocationEnabled = networkLocation,
                    wifiScanAlwaysAvailable = true
                )
            )
        }
    }

    @Test
    fun `quiet requires both background scan sources to be confirmed off`() {
        assertEquals(
            ScanLocationGuidancePolicy.Status.QUIET,
            ScanLocationGuidancePolicy.assess(
                networkLocationEnabled = false,
                wifiScanAlwaysAvailable = false
            )
        )
    }

    @Test
    fun `partial or fully unreadable states without an active source report unknown`() {
        val cases = listOf(
            false to null,
            null to false,
            null to null
        )
        for ((networkLocation, scanAlways) in cases) {
            assertEquals(
                ScanLocationGuidancePolicy.Status.UNKNOWN,
                ScanLocationGuidancePolicy.assess(networkLocation, scanAlways)
            )
        }
    }
}
