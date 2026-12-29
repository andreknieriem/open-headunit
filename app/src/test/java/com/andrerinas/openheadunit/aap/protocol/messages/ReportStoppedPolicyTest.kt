package com.andrerinas.openheadunit.aap.protocol.messages

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportStoppedPolicyTest {

    @Test
    fun reportsWhenTheSwitchIsOnInABuildThatOffersIt() {
        assertTrue(ReportStoppedPolicy.reportsStoppedCar(switchOn = true, availableInBuild = true))
    }

    @Test
    fun doesNotReportWhenTheSwitchIsOff() {
        assertFalse(ReportStoppedPolicy.reportsStoppedCar(switchOn = false, availableInBuild = true))
    }

    @Test
    fun doesNotReportInABuildThatDoesNotOfferIt() {
        assertFalse(ReportStoppedPolicy.reportsStoppedCar(switchOn = true, availableInBuild = false))
    }
}
