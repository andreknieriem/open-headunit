package com.andrerinas.openheadunit.connection.carplaynative.usb

import com.andrerinas.openheadunit.utils.AppLog
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Multiplexes multiple CDC-NCM functions (e.g. 3/4 and 5/6) and locks outbound sends onto whichever one carries CarPlay frames. */
internal class MultiNcmEthernetLink(private val links: List<Pair<Int, NcmUsbLink>>) : EthernetLink {
    private val closed = AtomicBoolean(false)
    private val queue = LinkedBlockingQueue<ByteArray>(256)
    private val active = AtomicReference<NcmUsbLink>(links.last().second)
    private val activeLogged = AtomicBoolean(false)
    private val readers = links.map { (controlId, link) ->
        Thread({
            while (!closed.get()) {
                val frame = try { link.recv(200) } catch (_: Exception) { break } ?: continue
                active.set(link)
                if (activeLogged.compareAndSet(false, true)) {
                    AppLog.i("CarPlayNative: active NCM traffic on control interface $controlId")
                }
                if (!queue.offer(frame)) {
                    queue.poll()
                    queue.offer(frame)
                }
            }
        }, "carplay-ncm-rx-$controlId").apply { isDaemon = true; start() }
    }

    override fun recv(timeoutMs: Long): ByteArray? =
        if (closed.get()) null else try { queue.poll(timeoutMs, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { null }

    override fun send(frame: ByteArray, timeoutMs: Int): Boolean =
        if (closed.get()) false else active.get().send(frame, timeoutMs)

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        links.forEach { runCatching { it.second.close() } }
        readers.forEach { runCatching { it.interrupt() } }
    }
}
