package com.andrerinas.openheadunit.connection.carplaynative

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Buses by path, with chips by address: a one-byte write selects a register, a read returns it, and register 0x10
 * always reads done. Every call is recorded.
 */
internal class FakeI2cCalls : I2cBusCalls {
    class Chip {
        val registers = HashMap<Int, ByteArray>()
        var selected = -1
        /** After this many reads the chip stops answering; negative never. */
        var readsBeforeSilent = -1
    }

    class Bus(var openError: Int = 0) {
        val chips = HashMap<Int, Chip>()
        val claimed = HashSet<Int>()
    }

    private class Descriptor(val bus: Bus) { var address = -1 }

    val buses = HashMap<String, Bus>()
    val opens = ArrayList<String>()
    val selects = ArrayList<Int>()
    /** (address, frame) of every write that reached a chip. */
    val writes = ArrayList<Pair<Int, ByteArray>>()
    var closes = 0
    var callsAfterClose = 0
    var shortBy = 0
    private var next = 3
    private val open = HashMap<Int, Descriptor>()

    val openCount: Int get() = open.size

    fun bus(number: Int, openError: Int = 0): Bus = buses.getOrPut("/dev/i2c-$number") { Bus(openError) }

    override fun open(path: String): Int {
        opens.add(path)
        val bus = buses[path] ?: return -2
        if (bus.openError != 0) return -bus.openError
        open[next] = Descriptor(bus)
        return next++
    }

    private fun descriptor(fd: Int): Descriptor? = open[fd].also { if (it == null) callsAfterClose++ }

    override fun select(fd: Int, address: Int): Int {
        val d = descriptor(fd) ?: return -9
        selects.add(address)
        if (address in d.bus.claimed) return -16
        d.address = address
        return 0
    }

    override fun write(fd: Int, buffer: ByteArray): Int {
        val d = descriptor(fd) ?: return -9
        val chip = d.bus.chips[d.address] ?: return -6
        writes.add(d.address to buffer.copyOf())
        chip.selected = buffer[0].toInt() and 0xff
        return buffer.size - shortBy
    }

    override fun read(fd: Int, buffer: ByteArray): Int {
        val d = descriptor(fd) ?: return -9
        val chip = d.bus.chips[d.address] ?: return -6
        if (chip.readsBeforeSilent == 0) return -6
        if (chip.readsBeforeSilent > 0) chip.readsBeforeSilent--
        val value = if (chip.selected == 0x10) byteArrayOf(0x10) else chip.registers[chip.selected] ?: ByteArray(0)
        value.copyOf(buffer.size).copyInto(buffer)
        return buffer.size - shortBy
    }

    override fun close(fd: Int) {
        closes++
        open.remove(fd)
    }
}

class MfiI2cTest {

    private fun opened(calls: FakeI2cCalls) = (I2cBus.open(calls, "/dev/i2c-5") as I2cOpen.Opened).bus

    @Test
    fun `each errno gives its failure`() {
        val expected = mapOf(
            13 to I2cFailure.DENIED, 1 to I2cFailure.DENIED, 16 to I2cFailure.IN_USE,
            2 to I2cFailure.ABSENT, 19 to I2cFailure.ABSENT, 6 to I2cFailure.ABSENT,
            5 to I2cFailure.FAILED, 110 to I2cFailure.FAILED,
        )
        for ((errno, failure) in expected) assertEquals("errno $errno", failure, I2cFailure.ofOpen(errno))
    }

    @Test
    fun `a bus that does not open says why`() {
        val calls = FakeI2cCalls()
        calls.bus(5, openError = 13)
        assertEquals(I2cFailure.DENIED, (I2cBus.open(calls, "/dev/i2c-5") as I2cOpen.Refused).failure)
        assertEquals(I2cFailure.ABSENT, (I2cBus.open(calls, "/dev/i2c-9") as I2cOpen.Refused).failure)
        assertEquals(0, calls.closes)
    }

    @Test
    fun `a failed read keeps its errno for its own address`() {
        val calls = FakeI2cCalls()
        calls.bus(5).chips[0x11] = FakeI2cCalls.Chip()
        val bus = opened(calls)
        assertNull(bus.read(0x10, 1))
        assertEquals(1, bus.read(0x11, 1)?.size)
        assertEquals(6, bus.readError(0x10))
        assertNull(bus.readError(0x11))
    }

    @Test
    fun `the address is selected only when it changes`() {
        val calls = FakeI2cCalls()
        calls.bus(5).apply { chips[0x10] = FakeI2cCalls.Chip(); chips[0x11] = FakeI2cCalls.Chip() }
        val bus = opened(calls)
        assertTrue(bus.write(0x10, byteArrayOf(2)))
        bus.read(0x10, 1)
        bus.read(0x11, 1)
        bus.read(0x11, 1)
        bus.read(0x10, 1)
        assertEquals(listOf(0x10, 0x11, 0x10), calls.selects)
    }

    @Test
    fun `a short transfer is a failed one`() {
        val calls = FakeI2cCalls()
        val chip = FakeI2cCalls.Chip().apply { registers[0x31] = byteArrayOf(1, 2, 3, 4) }
        calls.bus(5).chips[0x10] = chip
        val bus = opened(calls)
        assertTrue(bus.write(0x10, byteArrayOf(0x31)))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), bus.read(0x10, 4))
        calls.shortBy = 1
        assertNull(bus.read(0x10, 4))
        assertFalse(bus.write(0x10, byteArrayOf(0x31)))
    }

    @Test
    fun `a claimed address is recorded for that address only and gets no transfer`() {
        val calls = FakeI2cCalls()
        calls.bus(5).apply { claimed.add(0x10); chips[0x10] = FakeI2cCalls.Chip() }
        val bus = opened(calls)
        assertNull(bus.read(0x10, 1))
        assertFalse(bus.write(0x10, byteArrayOf(2)))
        assertTrue(bus.wasBusy(0x10))
        assertFalse(bus.wasBusy(0x11))
        assertTrue(calls.writes.isEmpty())
    }

    @Test
    fun `a claimed 0x10 does not stop the chip at 0x11`() {
        val calls = FakeI2cCalls()
        calls.bus(5).apply { claimed.add(0x10); chips[0x11] = FakeI2cCalls.Chip() }
        val bus = opened(calls)
        var now = 0L
        assertTrue(MfiChipClient(bus, { now }, { now += it }).probe())
        assertTrue(bus.wasBusy(0x10))
        assertEquals(listOf(0x10, 0x11), calls.selects)
    }

    @Test
    fun `close runs once and a later call never reaches the descriptor`() {
        val calls = FakeI2cCalls()
        calls.bus(5).chips[0x10] = FakeI2cCalls.Chip()
        val bus = opened(calls)
        bus.read(0x10, 1)
        bus.close()
        bus.close()
        assertEquals(1, calls.closes)
        assertNull(bus.read(0x10, 1))
        assertFalse(bus.write(0x10, byteArrayOf(2)))
        assertNull(bus.read(0x11, 1))
        assertEquals(0, calls.callsAfterClose)
    }

    @Test
    fun `a second bus visit waits for the first to close`() {
        val calls = FakeI2cCalls()
        calls.bus(5)
        val second = Thread { I2cBus.visit(calls, 5, { }, { }) }
        I2cBus.visit(calls, 5, { org.junit.Assert.fail("refused") }) {
            second.start()
            second.join(200)
            assertTrue(second.isAlive)
            assertEquals(1, calls.opens.size)
        }
        second.join(5_000)
        assertEquals(2, calls.opens.size)
        assertEquals(2, calls.closes)
    }

    @Test
    fun `a bus visit closes after a failure in it and reports a refused open`() {
        val calls = FakeI2cCalls()
        calls.bus(5)
        try { I2cBus.visit(calls, 5, { }) { throw SignerException("x") } } catch (e: SignerException) { }
        assertEquals(1, calls.closes)
        assertEquals(I2cFailure.ABSENT, I2cBus.visit(calls, 9, { it }) { I2cFailure.FAILED })
    }
}
