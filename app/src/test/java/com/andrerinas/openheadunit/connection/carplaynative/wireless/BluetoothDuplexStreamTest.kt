package com.andrerinas.openheadunit.connection.carplaynative.wireless

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import com.andrerinas.openheadunit.connection.carplaynative.usb.BlockingDuplexByteStream
import org.junit.Assert.assertFalse
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class BluetoothDuplexStreamTest {

    private class Link {
        val farSide = PipedOutputStream()
        val input = PipedInputStream(farSide)
    }

    private class Fixture(onEnd: () -> Unit = {}) {
        val farSide = PipedOutputStream()
        val socketCloses = AtomicInteger()
        val ended = CountDownLatch(1)
        val stream = BluetoothDuplexStream(
            PipedInputStream(farSide), ByteArrayOutputStream(),
            { socketCloses.incrementAndGet() }, { onEnd(); ended.countDown() }, {},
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
        val slot = chooser().chooser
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
        val slot = chooser().chooser
        val link = Link()
        slot.replace(link)
        slot.clearIf(link)
        assertNull(slot.current)
    }

    @Test
    fun `a late dial is refused for each reason alone, and allowed with none`() {
        assertEquals(LateDialPolicy.Refusal.CLOSED, LateDialPolicy.refusal(true, false))
        assertEquals(LateDialPolicy.Refusal.BUSY, LateDialPolicy.refusal(false, true))
        assertNull(LateDialPolicy.refusal(false, false))
    }

    private class Rig {
        @Volatile var now = 0L
        val busy = AtomicBoolean()
        val closedLinks = java.util.Collections.synchronizedList(ArrayList<Link>())
        val streams = java.util.Collections.synchronizedList(ArrayList<Pair<Link, BlockingDuplexByteStream>>())
        @Volatile var duringLink: () -> Unit = {}
        val chooser: LinkChooser<Link> = LinkChooser(
            open = { it.input to ByteArrayOutputStream() },
            closeLink = { closedLinks += it; runCatching { it.farSide.close() } },
            onLink = { l, st -> streams += l to st; duringLink() },
            isBusy = { busy.get() },
            log = {},
            clock = { now },
            pollMs = 2L,
        )

        // Returns once the offer waits or ends, so a test moves the clock after the offer read it.
        fun offer(link: Link, dial: Boolean): FutureTask<LateDialPolicy.Refusal?> {
            val task = FutureTask { chooser.offer(link, dial) }
            val thread = Thread(task).apply { isDaemon = true; start() }
            threads += thread
            until { task.isDone || thread.state == Thread.State.TIMED_WAITING }
            return task
        }

        val threads = java.util.Collections.synchronizedList(ArrayList<Thread>())
        val closedSet get() = closedLinks.toSet()

        fun until(what: () -> Boolean) {
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (!what()) { assertTrue("timeout", System.nanoTime() < end); Thread.sleep(2) }
        }

        fun install(link: Link, dial: Boolean = true) = assertNull(chooser.offer(link, dial))
        // The stream returns the byte only after it marked the link as heard.
        fun answer(link: Link) {
            link.farSide.write(1); link.farSide.flush()
            until { streams.any { it.first === link && it.second.recv(1, 1) != null } }
        }
    }

    private fun chooser() = Rig()

    private fun <T> FutureTask<T>.result(): T = get(3, TimeUnit.SECONDS)

    @Test
    fun `an accepted link answers, so the dial that connects after it is dropped`() {
        val r = Rig(); val acc = Link(); val dial = Link()
        r.install(acc, dial = false)
        val f = r.offer(dial, dial = true)
        r.answer(acc)
        assertEquals(LateDialPolicy.Refusal.LINKED, f.result())
        assertSame(acc, r.chooser.current)
        assertEquals(setOf(dial), r.closedSet)
    }

    @Test
    fun `a silent accepted link, so the dial takes over at the limit`() {
        val r = Rig(); val acc = Link(); val dial = Link()
        r.install(acc, dial = false)
        val f = r.offer(dial, dial = true)
        r.now = 3000
        assertNull(f.result())
        assertSame(dial, r.chooser.current)
        assertEquals(setOf(acc), r.closedSet)
    }

    @Test
    fun `a dial link that answers, so the accept that comes 1 s later is refused`() {
        val r = Rig(); val dial = Link(); val acc = Link()
        r.install(dial)
        r.answer(dial)
        r.now = 1000
        assertEquals(LateDialPolicy.Refusal.LINKED, r.offer(acc, dial = false).result())
        assertSame(dial, r.chooser.current)
        assertEquals(setOf(acc), r.closedSet)
    }

    @Test
    fun `an accept beside an answered link older than the limit replaces it`() {
        val r = Rig(); val old = Link(); val acc = Link()
        r.install(old)
        r.answer(old)
        r.now = 3000
        assertNull(r.offer(acc, dial = false).result())
        assertSame(acc, r.chooser.current)
        assertEquals(setOf(old), r.closedSet)
    }

    @Test
    fun `a silent dial link, so an accept takes over at the limit`() {
        val r = Rig(); val dial = Link(); val acc = Link()
        r.install(dial)
        val f = r.offer(acc, dial = false)
        r.now = 3000
        assertNull(f.result())
        assertSame(acc, r.chooser.current)
    }

    @Test
    fun `the active link ends during the wait, so the offer takes over`() {
        val r = Rig(); val old = Link(); val dial = Link()
        r.install(old, dial = false)
        val f = r.offer(dial, dial = true)
        old.farSide.close()
        assertNull(f.result())
        assertSame(dial, r.chooser.current)
    }

    @Test
    fun `two offers wait on one silent link, and one live link stays with its runner running`() {
        val r = Rig(); val first = Link(); val x = Link(); val y = Link()
        r.install(first, dial = false)
        val fx = r.offer(x, dial = true)
        val fy = r.offer(y, dial = false)
        r.now = 3000
        r.until { r.closedLinks.contains(first) }
        r.now = 6000
        val results = listOf(fx.result(), fy.result())
        val live = r.chooser.current!!
        assertTrue(live === x || live === y)
        assertNull(results[if (live === x) 0 else 1])
        assertEquals(setOf(first, if (live === x) y else x), r.closedSet)
        assertNull(r.streams.single { it.first === live }.second.recv(1, 20L))
    }

    @Test
    fun `an accept that waited keeps the link that answers late`() {
        val r = Rig(); val dial = Link(); val acc = Link()
        r.install(dial)
        r.now = 1000
        val f = r.offer(acc, dial = false)
        r.now = 3200
        r.answer(dial)
        assertEquals(LateDialPolicy.Refusal.LINKED, f.result())
        assertSame(dial, r.chooser.current)
    }

    @Test
    fun `offers run their hand-off one at a time, and a displaced offer never installs`() {
        val r = Rig(); val w = Link(); val x = Link(); val y = Link()
        val release = CountDownLatch(1)
        r.duringLink = { release.await(3, TimeUnit.SECONDS) }
        val fw = r.offer(w, dial = false)
        r.until { r.streams.size == 1 }
        r.duringLink = {}
        val fx = r.offer(x, dial = false)
        r.now = 3000
        r.until { r.threads[1].state == Thread.State.BLOCKED }
        val fy = r.offer(y, dial = false)
        r.now = 6000
        r.until { r.threads[2].state == Thread.State.BLOCKED }
        assertEquals(1, r.streams.size)
        release.countDown()
        assertNull(fw.result())
        assertEquals(LateDialPolicy.Refusal.LINKED, fx.result())
        assertNull(fy.result())
        assertEquals(listOf(w, y), r.streams.map { it.first })
        assertSame(y, r.chooser.current)
        assertEquals(setOf(w, x), r.closedSet)
    }

    @Test
    fun `a failure while the link opens clears it, closes the socket and refuses`() {
        val r = Rig(); val dial = Link()
        r.duringLink = { throw IllegalStateException("boom") }
        assertEquals(LateDialPolicy.Refusal.FAILED, r.chooser.offer(dial, dial = true))
        assertNull(r.chooser.current)
        assertTrue(r.closedLinks.contains(dial))
    }

    @Test
    fun `close during the wait ends it and closes the held link`() {
        val r = Rig(); val old = Link(); val dial = Link()
        r.install(old, dial = false)
        val f = r.offer(dial, dial = true)
        r.chooser.close()
        assertEquals(LateDialPolicy.Refusal.CLOSED, f.result())
        assertTrue(r.closedLinks.containsAll(listOf(old, dial)))
        assertNull(r.chooser.current)
    }

    @Test
    fun `close during the hand-off closes the new link`() {
        val r = Rig(); val dial = Link()
        r.duringLink = { r.chooser.close() }
        assertEquals(LateDialPolicy.Refusal.CLOSED, r.chooser.offer(dial, dial = true))
        assertTrue(r.closedLinks.contains(dial))
        assertNull(r.chooser.current)
    }

    @Test
    fun `a session that goes live during the wait drops the offer`() {
        val r = Rig(); val old = Link(); val dial = Link()
        r.install(old, dial = false)
        val f = r.offer(dial, dial = true)
        r.busy.set(true)
        assertEquals(LateDialPolicy.Refusal.BUSY, f.result())
        assertSame(old, r.chooser.current)
    }

    @Test
    fun `a newer link restarts the wait, and the whole wait is bounded`() {
        val r = Rig(); val first = Link(); val second = Link(); val third = Link(); val dial = Link()
        r.install(first, dial = false)
        val f = r.offer(dial, dial = true)
        r.now = 2000
        r.chooser.replace(second)
        r.now = 3500
        Thread.sleep(30)
        assertFalse(f.isDone)
        r.now = 4900
        r.chooser.replace(third)
        r.now = 6000
        assertEquals(LateDialPolicy.Refusal.LINKED, f.result())
        assertSame(third, r.chooser.current)
    }
}
