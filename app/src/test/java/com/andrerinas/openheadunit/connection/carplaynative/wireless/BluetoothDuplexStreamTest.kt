package com.andrerinas.openheadunit.connection.carplaynative.wireless

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class BluetoothDuplexStreamTest {

    private class Link

    private class Fixture(onEnd: () -> Unit = {}) {
        val farSide = PipedOutputStream()
        val socketCloses = AtomicInteger()
        val ended = CountDownLatch(1)
        val stream = BluetoothDuplexStream(
            PipedInputStream(farSide), ByteArrayOutputStream(),
            { socketCloses.incrementAndGet() }, { onEnd(); ended.countDown() },
        )
    }

    @Test
    fun `the far side ends the link, so the socket closes and recv reports the end`() {
        val f = Fixture()
        f.farSide.write(byteArrayOf(1, 2))
        f.farSide.close()
        assertTrue(f.ended.await(2, TimeUnit.SECONDS))
        assertEquals(1, f.socketCloses.get())
        assertArrayEquals(byteArrayOf(1, 2), f.stream.recv(4096, 250L))
        assertEquals(0, f.stream.recv(4096, 250L)!!.size)
    }

    @Test
    fun `our side closes twice and recv reports the end`() {
        val f = Fixture()
        f.stream.close()
        f.stream.close()
        assertTrue(f.ended.await(2, TimeUnit.SECONDS))
        assertTrue(f.socketCloses.get() >= 1)
        assertEquals(0, f.stream.recv(4096, 250L)!!.size)
    }

    @Test
    fun `a live stream still returns null on a quiet timeout`() {
        val f = Fixture()
        assertNull(f.stream.recv(4096, 20L))
        f.stream.close()
    }

    @Test
    fun `an old link ends after a newer one is active, and the newer one stays`() {
        val slot = ActiveLink<Link>()
        val oldLink = Link()
        val newLink = Link()
        slot.replace(oldLink)
        val f = Fixture { slot.clearIf(oldLink) }
        assertSame(oldLink, slot.replace(newLink))
        f.farSide.close()
        assertTrue(f.ended.await(2, TimeUnit.SECONDS))
        assertSame(newLink, slot.current)
    }

    @Test
    fun `the end of the current link clears it`() {
        val slot = ActiveLink<Link>()
        val link = Link()
        slot.replace(link)
        slot.clearIf(link)
        assertNull(slot.current)
    }

    @Test
    fun `a late dial is refused for each reason alone, and allowed with none`() {
        assertEquals(LateDialPolicy.Refusal.CLOSED, LateDialPolicy.refusal(true, false, false))
        assertEquals(LateDialPolicy.Refusal.BUSY, LateDialPolicy.refusal(false, true, false))
        assertEquals(LateDialPolicy.Refusal.LINKED, LateDialPolicy.refusal(false, false, true))
        assertNull(LateDialPolicy.refusal(false, false, false))
    }
}
