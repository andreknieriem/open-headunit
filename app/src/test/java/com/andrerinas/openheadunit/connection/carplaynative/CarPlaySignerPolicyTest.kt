package com.andrerinas.openheadunit.connection.carplaynative

import com.andrerinas.openheadunit.connection.carplaynative.CarPlaySignerPolicy.Choice
import org.junit.Assert.assertEquals
import org.junit.Test

class CarPlaySignerPolicyTest {

    private fun choose(chip: Boolean, link: Boolean, file: Boolean, local: Boolean = false) =
        CarPlaySignerPolicy.choose(chipConfirmed = chip, linkReachable = link, identityFileValid = file, localIdentityAvailable = local)

    @Test
    fun `chip wins then link then file then local then none`() {
        assertEquals(Choice.CHIP, choose(chip = true, link = true, file = true, local = true))
        assertEquals(Choice.CHIP, choose(chip = true, link = false, file = false, local = false))
        assertEquals(Choice.LINK, choose(chip = false, link = true, file = true, local = true))
        assertEquals(Choice.LINK, choose(chip = false, link = true, file = false, local = false))
        assertEquals(Choice.FILE, choose(chip = false, link = false, file = true, local = true))
        assertEquals(Choice.LOCAL, choose(chip = false, link = false, file = false, local = true))
        assertEquals(Choice.NONE, choose(chip = false, link = false, file = false, local = false))
    }

    @Test
    fun `an openable candidate with a valid file gives the file signer`() {
        val candidate = MfiChipLocationPolicy.choose(listOf(
            MfiChipLocationPolicy.Observation("/dev/i2c-1", true, false, MfiChipLocationPolicy.Open.OK),
        ))
        assertEquals(true, candidate is MfiChipLocationPolicy.Verdict.Candidate)
        // An openable path confirms no chip, so the caller passes false.
        assertEquals(Choice.FILE, choose(chip = false, link = false, file = true))
    }

    @Test
    fun `labels are the log words`() {
        assertEquals(listOf("chip", "link", "file", "local", "none"), Choice.values().map { it.label })
    }
}
