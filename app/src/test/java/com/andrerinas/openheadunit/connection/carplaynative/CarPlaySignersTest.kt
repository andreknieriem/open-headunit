package com.andrerinas.openheadunit.connection.carplaynative

import com.andrerinas.openheadunit.connection.carplaynative.MfiChipLocationPolicy.Location
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CarPlaySignersTest {

    private class Imported : CarPlaySigner {
        override fun protocolMajor() = 2
        override fun certificate() = byteArrayOf(0x30, 9)
        override fun sign(challenge: ByteArray) = byteArrayOf(9, 9)
    }

    private val calls = FakeI2cCalls()
    private var now = 0L
    private var file: CarPlaySigner? = null
    private var fileParses = 0
    private var forgotten = 0

    private val certificate = derCertificate()
    private val signature = ByteArray(64) { (it + 1).toByte() }

    private fun chipOnBus5(address: Int = 0x10) = mfiChip(certificate).also {
        it.registers[0x11] = byteArrayOf(0, 64)
        it.registers[0x12] = signature
        calls.bus(5).chips[address] = it
    }

    /** The mark is process-wide, so each test starts without it. */
    @Before
    fun clearMark() { CarPlaySigners.chipSignFailed = false }

    private fun signer(
        location: Location? = Location(5, 0x10),
        sleep: (Long) -> Unit = { now += it },
        clock: () -> Long = { now },
    ) = CarPlaySigners.create(
        chip = location,
        imported = { fileParses++; file },
        forget = { forgotten++ },
        calls = calls,
        nanoClock = clock,
        sleepNanos = sleep,
    )

    private fun refused(block: () -> Unit) {
        try { block(); org.junit.Assert.fail("answered") } catch (e: SignerException) { }
    }

    /** What [block] throws on a thread with its interrupt flag set, and whether the flag is still set after it. */
    private fun interrupted(block: () -> Unit): Pair<Throwable?, Boolean> {
        var thrown: Throwable? = null
        var flag = false
        val thread = Thread {
            Thread.currentThread().interrupt()
            try { block() } catch (e: Throwable) { thrown = e }
            flag = Thread.currentThread().isInterrupted
        }
        thread.start()
        thread.join(10_000)
        return thrown to flag
    }

    private fun assertAllClosed() {
        assertEquals(0, calls.openCount)
        assertEquals(0, calls.callsAfterClose)
    }

    @Test
    fun `building a signer touches no bus, and a chip unit parses no file`() {
        chipOnBus5()
        signer()
        assertEquals(0, fileParses)
        assertNull(signer(location = null))
        val imported = Imported()
        file = imported
        assertSame(imported, signer(location = null))
        assertTrue(calls.opens.isEmpty())
    }

    @Test
    fun `the chip signs with no imported file`() {
        chipOnBus5()
        val signer = signer()!!.identity()
        assertArrayEquals(certificate, signer.certificate())
        assertEquals(3, signer.protocolMajor())
        assertEquals(1, calls.opens.size)
        assertEquals(0, calls.openCount)
        assertArrayEquals(signature, signer.sign(ByteArray(32)))
        assertArrayEquals(certificate, signer.certificate())
        assertEquals(2, calls.opens.size)
        assertEquals(0, fileParses)
        assertAllClosed()
    }

    @Test
    fun `only the saved address is touched`() {
        calls.bus(5).chips[0x10] = mfiChip(certificate = ByteArray(8) { 1 })
        chipOnBus5(address = 0x11)
        val signer = signer(Location(5, 0x11))!!.identity()
        signer.certificate()
        signer.sign(ByteArray(32))
        assertEquals(setOf(0x11), calls.selects.toSet())
    }

    @Test
    fun `a chip that fails at the certificate gives way to the imported file`() {
        calls.bus(5)
        val imported = Imported()
        file = imported
        val signer = signer()!!.identity()
        assertArrayEquals(imported.certificate(), signer.certificate())
        assertEquals(2, signer.protocolMajor())
        assertArrayEquals(byteArrayOf(9, 9), signer.sign(ByteArray(20)))
        assertEquals(1, fileParses)
        assertAllClosed()
    }

    @Test
    fun `a part with no DER certificate at the saved place gets no challenge`() {
        calls.bus(5).chips[0x10] = mfiChip(certificate = ByteArray(8) { 1 })
        refused { signer()!!.identity() }
        assertTrue(calls.writes.all { it.second.size == 1 })
        assertAllClosed()
    }

    @Test
    fun `a chip that fails with no imported file throws`() {
        calls.bus(5)
        refused { signer()!!.identity() }
        assertAllClosed()
    }

    @Test
    fun `after a chip certificate a failed signature never comes from the file`() {
        chipOnBus5()
        file = Imported()
        val signer = signer()!!.identity()
        assertArrayEquals(certificate, signer.certificate())
        calls.bus(5).chips.clear()
        refused { signer.sign(ByteArray(32)) }
        refused { signer.sign(ByteArray(32)) }
        assertArrayEquals(certificate, signer.certificate())
        assertEquals(3, signer.protocolMajor())
        assertEquals(0, fileParses)
        assertAllClosed()
    }

    @Test
    fun `an identity stays whole while another one of the same source changes to the file`() {
        chipOnBus5()
        file = Imported()
        val source = signer()!!
        val airPlay = source.identity()
        val iap2 = source.identity()
        calls.bus(5).chips.clear()
        refused { iap2.sign(ByteArray(32)) }
        assertArrayEquals(file!!.certificate(), source.identity().certificate())
        chipOnBus5()
        assertArrayEquals(certificate, airPlay.certificate())
        assertEquals(3, airPlay.protocolMajor())
        assertArrayEquals(signature, airPlay.sign(ByteArray(32)))
        assertAllClosed()
    }

    @Test
    fun `after a failed chip signature the imported file goes first, on a new source too`() {
        chipOnBus5()
        file = Imported()
        val first = signer()!!.identity()
        calls.bus(5).chips.clear()
        refused { first.sign(ByteArray(32)) }
        chipOnBus5()
        val opens = calls.opens.size
        val next = signer()!!.identity()
        assertArrayEquals(file!!.certificate(), next.certificate())
        assertArrayEquals(byteArrayOf(9, 9), next.sign(ByteArray(20)))
        assertEquals(opens, calls.opens.size)
        assertAllClosed()
    }

    @Test
    fun `without a file the chip is read again, and a good signature clears the mark`() {
        chipOnBus5()
        val source = signer()!!
        val first = source.identity()
        calls.bus(5).chips.clear()
        refused { first.sign(ByteArray(32)) }
        chipOnBus5()
        val again = source.identity()
        assertArrayEquals(certificate, again.certificate())
        assertArrayEquals(signature, again.sign(ByteArray(32)))
        file = Imported()
        assertArrayEquals(certificate, source.identity().certificate())
        assertAllClosed()
    }

    @Test
    fun `only a probe the user asked for that finds the chip clears the mark`() {
        chipOnBus5()
        file = Imported()
        val first = signer()!!.identity()
        calls.bus(5).chips.clear()
        refused { first.sign(ByteArray(32)) }
        fun probe(userAsked: Boolean) = MfiChipProbe.probe(calls, listOf(5), null, { now }, { now += it }, userAsked)
        probe(userAsked = true)
        chipOnBus5()
        assertArrayEquals(file!!.certificate(), signer()!!.identity().certificate())
        // The probe that runs when Settings opens reads a certificate, which proves no signature.
        probe(userAsked = false)
        assertArrayEquals(file!!.certificate(), signer()!!.identity().certificate())
        probe(userAsked = true)
        assertArrayEquals(certificate, signer()!!.identity().certificate())
    }

    @Test
    fun `an interrupted certificate read picks no file and forgets no chip`() {
        calls.bus(5)
        file = Imported()
        val source = signer(sleep = MfiChipProbe::sleep, clock = System::nanoTime)!!
        val (thrown, flag) = interrupted { source.identity() }
        assertTrue("$thrown", thrown is SignerInterruptedException)
        assertTrue(flag)
        assertEquals(0, fileParses)
        assertEquals(0, forgotten)
        assertAllClosed()
    }

    @Test
    fun `an interrupted signature is no chip fault`() {
        chipOnBus5()
        file = Imported()
        val source = signer(sleep = MfiChipProbe::sleep, clock = System::nanoTime)!!
        val identity = source.identity()
        val (thrown, flag) = interrupted { identity.sign(ByteArray(32)) }
        assertTrue("$thrown", thrown is SignerInterruptedException)
        assertTrue(flag)
        assertFalse(CarPlaySigners.chipSignFailed)
        assertEquals(0, forgotten)
        assertArrayEquals(certificate, source.identity().certificate())
        assertAllClosed()
    }

    @Test
    fun `a denied or absent bus forgets the chip, and a busy or silent one keeps it`() {
        val bus = calls.bus(5)
        refused { signer()!!.identity() }
        bus.claimed.add(0x10)
        refused { signer()!!.identity() }
        bus.openError = 16
        refused { signer()!!.identity() }
        bus.openError = 110
        refused { signer()!!.identity() }
        assertEquals(0, forgotten)
        bus.openError = 13
        refused { signer()!!.identity() }
        assertEquals(1, forgotten)
        bus.openError = 19
        refused { signer()!!.identity() }
        assertEquals(2, forgotten)
        assertAllClosed()
    }

    @Test
    fun `a bus denied at the signature forgets the chip`() {
        chipOnBus5()
        val signer = signer()!!.identity()
        calls.bus(5).openError = 13
        refused { signer.sign(ByteArray(32)) }
        assertEquals(1, forgotten)
    }
}
