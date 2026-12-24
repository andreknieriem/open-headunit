package com.andrerinas.openheadunit.connection.carplaynative

import com.andrerinas.openheadunit.connection.carplaynative.MfiChipLocationPolicy.Verdict
import org.junit.Assert.assertEquals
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

    private fun probe(propertyBus: Int? = null) = MfiChipProbe.probe(
        calls, calls.buses.keys.map { it.substringAfterLast('-').toInt() }, propertyBus, { now }, { now += it },
    )

    private fun opened() = calls.opens.map { it.substringAfterLast('-').toInt() }

    @Test
    fun `the property bus goes first when it exists, then the rest in bus order`() {
        assertEquals(listOf(0, 2, 10), MfiChipLocationPolicy.order(listOf(10, 0, 2), null))
        assertEquals(listOf(10, 0, 2), MfiChipLocationPolicy.order(listOf(10, 0, 2), 10))
        assertEquals(listOf(0, 2, 10), MfiChipLocationPolicy.order(listOf(10, 0, 2), 7))
    }

    private fun byName(propertyBus: Int? = null) = MfiChipProbe.probe(
        calls, MfiChipLocationPolicy.buses(null, propertyBus), propertyBus, { now }, { now += it },
    )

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
        assertEquals(Verdict.Absent, MfiChipProbe.probe(calls, buses, 5, { now }, { now += it }))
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
        val ranked = listOf(found, Verdict.NeedsRoot, Verdict.InUse, Verdict.NoChip, Verdict.Absent)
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
        assertEquals("no chip", MfiChipLocationPolicy.reason(Verdict.NoChip))
        assertEquals("absent", MfiChipLocationPolicy.reason(Verdict.Absent))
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
