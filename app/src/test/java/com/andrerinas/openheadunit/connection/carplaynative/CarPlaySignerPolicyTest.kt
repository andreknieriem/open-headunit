package com.andrerinas.openheadunit.connection.carplaynative

import com.andrerinas.openheadunit.connection.carplaynative.CarPlaySignerPolicy.Choice
import com.andrerinas.openheadunit.connection.carplaynative.MfiChipLocationPolicy.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlaySignerPolicyTest {

    private fun choose(chip: Boolean, link: Boolean, file: Boolean, failed: Boolean = false) =
        CarPlaySignerPolicy.choose(chipConfirmed = chip, linkReachable = link, identityFileValid = file, chipSignFailed = failed)

    @Test
    fun `chip wins then link then file then none`() {
        assertEquals(Choice.CHIP, choose(chip = true, link = true, file = true))
        assertEquals(Choice.CHIP, choose(chip = true, link = false, file = false))
        assertEquals(Choice.LINK, choose(chip = false, link = true, file = true))
        assertEquals(Choice.LINK, choose(chip = false, link = true, file = false))
        assertEquals(Choice.FILE, choose(chip = false, link = false, file = true))
        assertEquals(Choice.NONE, choose(chip = false, link = false, file = false))
    }

    @Test
    fun `the probe's result on the saved bus reaches the signer choice`() {
        val saved = MfiChipLocationPolicy.Location(5, 0x10)
        fun signer(own: Verdict, other: Verdict): Choice {
            val scan = MfiChipLocationPolicy.Scan(MfiChipLocationPolicy.choose(listOf(other, own)), mapOf(0 to other, 5 to own))
            return choose(chip = MfiChipLocationPolicy.remember(scan, saved) != null, link = false, file = true)
        }
        assertEquals(Choice.CHIP, signer(own = Verdict.InUse, other = Verdict.NeedsRoot))
        assertEquals(Choice.FILE, signer(own = Verdict.NoChip, other = Verdict.InUse))
    }

    @Test
    fun `a chip whose last signature failed gives way to a valid file only`() {
        assertEquals(Choice.FILE, choose(chip = true, link = false, file = true, failed = true))
        assertEquals(Choice.CHIP, choose(chip = true, link = false, file = false, failed = true))
        // The mark is about the chip alone.
        assertEquals(Choice.LINK, choose(chip = false, link = true, file = true, failed = true))
        assertEquals(Choice.NONE, choose(chip = false, link = false, file = false, failed = true))
    }

    @Test
    fun `the native switch needs a file, a saved chip or a switch that is already on`() {
        assertFalse(CarPlaySignerPolicy.switchEnabled(filePresent = false, chipSaved = false, alreadyOn = false))
        assertTrue(CarPlaySignerPolicy.switchEnabled(filePresent = true, chipSaved = false, alreadyOn = false))
        assertTrue(CarPlaySignerPolicy.switchEnabled(filePresent = false, chipSaved = true, alreadyOn = false))
        assertTrue(CarPlaySignerPolicy.switchEnabled(filePresent = false, chipSaved = false, alreadyOn = true))
    }

    @Test
    fun `labels are the log words`() {
        assertEquals(listOf("chip", "link", "file", "none"), Choice.values().map { it.label })
    }
}
