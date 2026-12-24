package com.andrerinas.openheadunit.connection.carplaynative

import com.andrerinas.openheadunit.connection.carplaynative.MfiChipLocationPolicy.ChipText
import com.andrerinas.openheadunit.connection.carplaynative.MfiChipLocationPolicy.Location
import com.andrerinas.openheadunit.connection.carplaynative.MfiChipLocationPolicy.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A chip that holds [certificate] and says [major] in its protocol register. */
internal fun mfiChip(certificate: ByteArray = derCertificate(), major: Int = 3) = FakeI2cCalls.Chip().apply {
    registers[0x02] = byteArrayOf(major.toByte())
    registers[0x30] = byteArrayOf((certificate.size shr 8).toByte(), certificate.size.toByte())
    registers[0x31] = certificate
}

internal fun derCertificate(size: Int = 608) = ByteArray(size) { if (it == 0) 0x30 else it.toByte() }

class MfiChipLocationPolicyTest {

    private val calls = FakeI2cCalls()
    private var now = 0L

    private fun scan(propertyBus: Int? = null, sleep: (Long) -> Unit = { now += it }) = MfiChipProbe.probe(
        calls, calls.buses.keys.map { it.substringAfterLast('-').toInt() }, propertyBus, { now }, sleep,
    )

    private fun probe(propertyBus: Int? = null) = scan(propertyBus).verdict

    private val saved = Location(5, 0x10)

    private fun kept() = MfiChipLocationPolicy.remember(scan(), saved)

    private fun opened() = calls.opens.map { it.substringAfterLast('-').toInt() }

    @Test
    fun `the property bus goes first when it exists, then the rest in bus order`() {
        assertEquals(listOf(0, 2, 10), MfiChipLocationPolicy.order(listOf(10, 0, 2), null))
        assertEquals(listOf(10, 0, 2), MfiChipLocationPolicy.order(listOf(10, 0, 2), 10))
        assertEquals(listOf(0, 2, 10), MfiChipLocationPolicy.order(listOf(10, 0, 2), 7))
    }

    private fun byName(propertyBus: Int? = null) = MfiChipProbe.probe(
        calls, MfiChipLocationPolicy.buses(null, propertyBus), propertyBus, { now }, { now += it },
    ).verdict

    @Test
    fun `an unlisted dev finds a denied bus by its name`() {
        calls.bus(5, openError = 13)
        assertEquals(Verdict.NeedsRoot, byName())
        assertEquals((0..31).toList(), opened())
    }

    @Test
    fun `an unlisted dev with no bus reads as absent`() {
        assertEquals(Verdict.Absent, byName())
        assertEquals(32, calls.opens.size)
        assertTrue(calls.writes.isEmpty())
    }

    @Test
    fun `a readable dev with no i2c node opens nothing`() {
        val buses = MfiChipLocationPolicy.buses(listOf("null", "i2c", "hk_softi2c"), 5)
        assertEquals(Verdict.Absent, MfiChipProbe.probe(calls, buses, 5, { now }, { now += it }).verdict)
        assertTrue(calls.opens.isEmpty())
    }

    @Test
    fun `a readable dev gives its own buses, and an unlisted one adds a property bus above 31`() {
        assertEquals(listOf(10, 0), MfiChipLocationPolicy.buses(listOf("i2c-10", "tty0", "i2c-0"), 600))
        assertEquals((0..31) + 600, MfiChipLocationPolicy.buses(null, 600))
        assertEquals((0..31).toList(), MfiChipLocationPolicy.buses(null, 5))
        assertEquals((0..31).toList(), MfiChipLocationPolicy.buses(null, -1))
    }

    @Test
    fun `the most telling result of all buses is the verdict`() {
        val found = Verdict.Found(5, 0x10, 3)
        val ranked = listOf(found, Verdict.NeedsRoot, Verdict.InUse, Verdict.ReadFailed, Verdict.NoChip, Verdict.Absent)
        for (i in ranked.indices) {
            assertEquals(ranked[i], MfiChipLocationPolicy.choose(ranked.drop(i).reversed()))
        }
        assertEquals(Verdict.Absent, MfiChipLocationPolicy.choose(emptyList()))
    }

    @Test
    fun `only a verdict without a chip has a reason`() {
        assertNull(MfiChipLocationPolicy.reason(Verdict.Found(5, 0x10, 3)))
        assertEquals("permission denied", MfiChipLocationPolicy.reason(Verdict.NeedsRoot))
        assertEquals("in use", MfiChipLocationPolicy.reason(Verdict.InUse))
        assertEquals("read failed", MfiChipLocationPolicy.reason(Verdict.ReadFailed))
        assertEquals("no chip", MfiChipLocationPolicy.reason(Verdict.NoChip))
        assertEquals("absent", MfiChipLocationPolicy.reason(Verdict.Absent))
    }

    @Test
    fun `no chip search below the CarPlay floor`() {
        assertFalse(MfiChipLocationPolicy.searchOffered(16))
        assertTrue(MfiChipLocationPolicy.searchOffered(17))
    }

    @Test
    fun `the chip text says only what the search showed`() {
        fun text(verdict: Verdict?, chipSaved: Boolean = false) = MfiChipLocationPolicy.chipText(verdict, chipSaved)
        assertEquals(ChipText.SEARCH, text(null))
        assertEquals(ChipText.FOUND, text(null, chipSaved = true))
        assertEquals(ChipText.FOUND, text(Verdict.Found(5, 0x10, 3), chipSaved = true))
        // Found, then cleared by a later denied bus.
        assertEquals(ChipText.SEARCH, text(Verdict.Found(5, 0x10, 3)))
        for (saved in listOf(false, true)) {
            assertEquals(ChipText.NEEDS_ROOT, text(Verdict.NeedsRoot, saved))
            assertEquals(ChipText.UNREAD, text(Verdict.InUse, saved))
            assertEquals(ChipText.UNREAD, text(Verdict.ReadFailed, saved))
            assertEquals(ChipText.NONE, text(Verdict.NoChip, saved))
            assertEquals(ChipText.NONE, text(Verdict.Absent, saved))
        }
    }

    @Test
    fun `a probe saves a found chip, a busy saved bus keeps it and every clear miss forgets it`() {
        fun remember(own: Verdict, saved: Location?) =
            MfiChipLocationPolicy.remember(MfiChipLocationPolicy.Scan(own, mapOf(5 to own)), saved)
        assertEquals(Location(5, 0x11), remember(Verdict.Found(5, 0x11, 3), saved))
        assertEquals(saved, remember(Verdict.InUse, saved))
        assertEquals(saved, remember(Verdict.ReadFailed, saved))
        assertNull(remember(Verdict.InUse, null))
        for (miss in listOf(Verdict.NeedsRoot, Verdict.NoChip, Verdict.Absent)) {
            assertNull(remember(miss, saved))
        }
    }

    @Test
    fun `the saved bus's own result decides, not the unit's verdict`() {
        calls.bus(5).claimed.add(0x10)
        calls.bus(0, openError = 13)
        assertEquals(saved, kept())
        calls.bus(5).claimed.clear()
        calls.bus(0).openError = 0
        calls.bus(0).claimed.add(0x10)
        assertEquals(Verdict.InUse, probe())
        assertNull(kept())
    }

    @Test
    fun `a saved bus that is denied, absent, silent, unlisted or holds no certificate forgets the chip`() {
        val bus = calls.bus(5)
        assertNull(kept())
        for (errno in listOf(13, 19)) {
            bus.openError = errno
            assertNull("errno $errno", kept())
        }
        bus.openError = 0
        bus.chips[0x10] = mfiChip(certificate = ByteArray(608) { 1 })
        assertNull(kept())
        bus.chips[0x10] = mfiChip().also { it.registers[0x30] = byteArrayOf(0, 0) }
        assertNull(kept())
        calls.buses.clear()
        assertNull(kept())
    }

    @Test
    fun `a saved bus that fails to open otherwise or stops after it answers keeps the chip`() {
        val bus = calls.bus(5, openError = 5)
        assertEquals(Verdict.ReadFailed, probe())
        assertEquals(saved, kept())
        bus.openError = 0
        // The part answers the one-byte probe and then stops.
        val chip = mfiChip()
        bus.chips[0x10] = chip
        chip.readsBeforeSilent = 1
        assertEquals(Verdict.ReadFailed, probe())
        chip.readsBeforeSilent = 1
        assertEquals(saved, kept())
    }

    @Test
    fun `an interrupted probe keeps the chip`() {
        calls.bus(5)
        val scan = scan(sleep = { throw SignerInterruptedException() })
        assertTrue(scan.interrupted)
        assertEquals(saved, MfiChipLocationPolicy.remember(scan, saved))
        assertEquals(0, calls.openCount)
    }

    @Test
    fun `settings probes on open only for a saved chip or a named bus, with CarPlay shown`() {
        assertTrue(MfiChipLocationPolicy.probeOnOpen(chipSaved = true, propertyBus = null, carPlayShown = true))
        assertTrue(MfiChipLocationPolicy.probeOnOpen(chipSaved = false, propertyBus = 5, carPlayShown = true))
        assertFalse(MfiChipLocationPolicy.probeOnOpen(chipSaved = false, propertyBus = null, carPlayShown = true))
        assertFalse(MfiChipLocationPolicy.probeOnOpen(chipSaved = true, propertyBus = 5, carPlayShown = false))
        assertFalse(MfiChipLocationPolicy.probeOnOpen(chipSaved = false, propertyBus = -1, carPlayShown = true))
    }

    @Test
    fun `a stored location reads back and a malformed one reads as absent`() {
        assertEquals(Location(5, 0x11), Location.parse(Location(5, 0x11).stored()))
        for (bad in listOf(null, "", "5", "5:", ":16", "5:18", "-1:16", "a:16", "5:16:1")) {
            assertNull("$bad", Location.parse(bad))
        }
    }

    @Test
    fun `a chip on bus 5 is found while bus 0 opens and is empty`() {
        calls.bus(0)
        calls.bus(5).chips[0x10] = mfiChip()
        assertEquals(Verdict.Found(5, 0x10, 3), probe())
        assertEquals(listOf(0, 5), opened())
        assertEquals(2, calls.closes)
        assertEquals(0, calls.openCount)
    }

    @Test
    fun `the property bus is tried first and the search stops at the chip`() {
        calls.bus(0)
        calls.bus(5).chips[0x11] = mfiChip(major = 2)
        assertEquals(Verdict.Found(5, 0x11, 2), probe(propertyBus = 5))
        assertEquals(listOf(5), opened())
    }

    @Test
    fun `a denied bus 0 does not hide the chip on bus 1`() {
        calls.bus(0, openError = 13)
        calls.bus(1).chips[0x10] = mfiChip()
        assertEquals(Verdict.Found(1, 0x10, 3), probe())
    }

    @Test
    fun `each bus without a chip gives its verdict`() {
        calls.bus(0, openError = 19)
        assertEquals(Verdict.Absent, probe())
        calls.bus(1)
        assertEquals(Verdict.NoChip, probe())
        calls.bus(2).claimed.add(0x10)
        assertEquals(Verdict.InUse, probe())
        calls.bus(3, openError = 16)
        assertEquals(Verdict.InUse, probe())
        calls.bus(4, openError = 13)
        assertEquals(Verdict.NeedsRoot, probe())
        assertEquals(0, calls.openCount)
    }

    @Test
    fun `the log names each bus's own result, so a denied bus does not hide one that opened`() {
        calls.bus(0, openError = 13)
        calls.bus(1, openError = 19)
        calls.bus(2).claimed.add(0x10)
        calls.bus(3)
        val scan = scan()
        assertEquals(Verdict.NeedsRoot, scan.verdict)
        assertEquals("i2c-0 permission denied, i2c-2 in use, i2c-3 no chip", MfiChipLocationPolicy.busReport(scan.buses))
    }

    @Test
    fun `the last log line says no chip only when every bus was read`() {
        fun line(vararg buses: Pair<Int, Verdict>, interrupted: Boolean = false) = MfiChipLocationPolicy.summary(
            MfiChipLocationPolicy.Scan(MfiChipLocationPolicy.choose(buses.map { it.second }), mapOf(*buses), interrupted),
        )
        assertEquals(
            "MFi chip not found, but not ruled out: i2c-0 permission denied, i2c-1 permission denied",
            line(0 to Verdict.NeedsRoot, 1 to Verdict.NeedsRoot, 2 to Verdict.NoChip),
        )
        assertEquals("MFi chip not found, but not ruled out: i2c-1 in use", line(0 to Verdict.NoChip, 1 to Verdict.InUse))
        assertEquals(
            "MFi chip search stopped before the end, so the result is not known",
            line(0 to Verdict.NoChip, interrupted = true),
        )
        assertEquals("no MFi chip on the I2C buses of this unit", line(0 to Verdict.NoChip, 1 to Verdict.NoChip))
        assertEquals("no MFi chip: this unit has no I2C bus", line(0 to Verdict.Absent, 1 to Verdict.Absent))
        assertEquals(
            "MFi chip on i2c-5 at 0x10, protocol major 3",
            line(0 to Verdict.NeedsRoot, 5 to Verdict.Found(5, 0x10, 3)),
        )
    }

    @Test
    fun `a part with no DER certificate gets no challenge and the search goes on`() {
        calls.bus(0).chips[0x10] = mfiChip(certificate = ByteArray(608) { 1 })
        calls.bus(1).chips[0x10] = mfiChip()
        assertEquals(Verdict.Found(1, 0x10, 3), probe())
        // Register selects only: no frame carried data to either part.
        assertTrue(calls.writes.isNotEmpty())
        assertTrue(calls.writes.all { it.second.size == 1 })
        assertEquals(listOf(0, 1), opened())
        assertEquals(2, calls.closes)
    }

    @Test
    fun `a part with no certificate at 0x10 does not hide the chip at 0x11 of the same bus`() {
        calls.bus(0).chips[0x10] = mfiChip(certificate = ByteArray(608) { 1 })
        calls.bus(0).chips[0x11] = mfiChip()
        assertEquals(Verdict.Found(0, 0x11, 3), probe())
        assertTrue(calls.writes.all { it.second.size == 1 })
        assertEquals(1, calls.closes)
    }
}
