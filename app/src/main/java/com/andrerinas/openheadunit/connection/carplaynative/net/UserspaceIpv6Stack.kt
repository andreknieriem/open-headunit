package com.andrerinas.openheadunit.connection.carplaynative.net

import com.andrerinas.openheadunit.connection.carplaynative.usb.EthernetIpv6
import com.andrerinas.openheadunit.connection.carplaynative.usb.EthernetLink
import com.andrerinas.openheadunit.utils.AppLog
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.BindException
import java.net.InetAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Minimal userspace IPv6 + ICMPv6/NDP + UDP + TCP server stack running directly over an [EthernetLink]
 * (USB CDC-NCM to an iPhone). Eliminates the need for an Android VpnService and TUN interface,
 * allowing native wired CarPlay to run without VPN consent, alongside the dummy VPN, and in the Play Store flavor.
 */
class UserspaceIpv6Stack(
    private val link: EthernetLink,
    private val hostMac: ByteArray,
    private val onFirstInbound: () -> Unit = {},
    private val onError: (String) -> Unit = {},
    private val mtu: Int = DEFAULT_MTU,
    private val clock: () -> Long = System::currentTimeMillis,
) : AirPlaySocketFactory, CarPlayNetwork {

    init {
        require(hostMac.size == EthernetIpv6.MAC_BYTES) { "hostMac must be 6 bytes" }
        require(mtu >= 1280) { "IPv6 minimum MTU is 1280" }
    }

    /** EUI-64 link-local IPv6 address derived from [hostMac]. */
    override val localIpv6Bytes: ByteArray = linkLocalFromMac(hostMac)
    override val localAddress: InetAddress = InetAddress.getByAddress(localIpv6Bytes)
    override val sockets: AirPlaySocketFactory get() = this

    private val localMss: Int = mtu - IPV6_HEADER_BYTES - TCP_HEADER_BYTES
    // Smallest window growth worth a pure ACK after a read (RFC 1122 4.2.3.3).
    private val windowUpdateBytes: Int = minOf(TCP_RCV_BUFFER_BYTES / 2, 2 * localMss)
    private val closed = AtomicBoolean(false)
    private val started = AtomicBoolean(false)
    private val firstInboundSeen = AtomicBoolean(false)

    private val lock = Any()
    private val neighborMacs = ConcurrentHashMap<IpKey, ByteArray>()
    private val tcpListeners = ConcurrentHashMap<Int, UserspaceTcpListener>()
    private val tcpConnections = ConcurrentHashMap<ConnKey, UserspaceTcpConnection>()
    private val udpEndpoints = ConcurrentHashMap<Int, UserspaceUdpEndpoint>()

    private var nextEphemeralPort = EPHEMERAL_START
    private val initialSeq = AtomicInteger((clock() and 0x3fffffffL).toInt() + 0x10000)
    private var badChecksumCount = 0L

    private var rxThread: Thread? = null
    private var timerThread: Thread? = null

    fun start() {
        check(!closed.get() && started.compareAndSet(false, true)) { "UserspaceIpv6Stack is single use" }
        rxThread = Thread({ rxLoop() }, "carplay-ncm-net-rx").apply { isDaemon = true; start() }
        timerThread = Thread({ timerLoop() }, "carplay-ncm-net-timer").apply { isDaemon = true; start() }
    }

    override fun bindTcp(port: Int, backlog: Int): AirPlayTcpListener {
        if (closed.get()) throw SocketException("stack closed")
        synchronized(lock) {
            val chosen = allocatePort(port) { tcpListeners.containsKey(it) || hasActiveTcpPort(it) }
            val listener = UserspaceTcpListener(chosen, backlog.coerceAtLeast(1))
            tcpListeners[chosen] = listener
            return listener
        }
    }

    override fun bindUdp(port: Int, receiveBufferBytes: Int): AirPlayUdpEndpoint {
        if (closed.get()) throw SocketException("stack closed")
        synchronized(lock) {
            val chosen = allocatePort(port) { udpEndpoints.containsKey(it) }
            val endpoint = UserspaceUdpEndpoint(chosen)
            udpEndpoints[chosen] = endpoint
            return endpoint
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        tcpListeners.values.toList().forEach { runCatching { it.close() } }
        tcpListeners.clear()
        tcpConnections.values.toList().forEach { runCatching { it.abort("stack closed", sendRst = false) } }
        tcpConnections.clear()
        udpEndpoints.values.toList().forEach { runCatching { it.close() } }
        udpEndpoints.clear()
        timerThread?.interrupt()
        runCatching { link.close() }
        rxThread?.let(::joinThread)
        timerThread?.let(::joinThread)
    }

    private fun allocatePort(requested: Int, inUse: (Int) -> Boolean): Int {
        if (requested != 0) {
            if (inUse(requested)) throw BindException("Port $requested already in use on USB NCM stack")
            return requested
        }
        repeat(EPHEMERAL_END - EPHEMERAL_START + 1) {
            val candidate = nextEphemeralPort
            nextEphemeralPort = if (candidate >= EPHEMERAL_END) EPHEMERAL_START else candidate + 1
            if (!inUse(candidate)) return candidate
        }
        throw BindException("No free ephemeral port on USB NCM stack")
    }

    private fun hasActiveTcpPort(port: Int): Boolean =
        tcpConnections.keys.any { it.localPort == port }

    // -------------------------------------------------------------------------
    // Inbound Ethernet / IPv6 demux
    // -------------------------------------------------------------------------

    private fun rxLoop() {
        try {
            while (!closed.get()) {
                val frame = link.recv(RECV_TIMEOUT_MS) ?: continue
                onEthernetFrame(frame)
            }
        } catch (e: IOException) {
            if (!closed.get()) onError("NCM read failed (${e.javaClass.simpleName})")
        } catch (e: RuntimeException) {
            if (!closed.get()) onError("NCM read failed (${e.javaClass.simpleName})")
        }
    }

    /** Exposed internally so JVM tests can also feed frames directly if desired. */
    internal fun onEthernetFrame(frame: ByteArray) {
        val view = EthernetIpv6.parseIpv6View(frame) ?: return
        val off = view.payloadOffset
        val len = view.payloadLength
        if (len < IPV6_HEADER_BYTES) return
        if (((frame[off].toInt() ushr 4) and 0x0f) != 6) return

        val payloadLen = readU16(frame, off + 4)
        if (IPV6_HEADER_BYTES + payloadLen > len) return

        val nextHeader = frame[off + 6].toInt() and 0xff
        val srcIp = frame.copyOfRange(off + 8, off + 24)
        val dstIp = frame.copyOfRange(off + 24, off + 40)

        // Learn peer MAC for non-unspecified source IPv6 addresses.
        if (!isUnspecified(srcIp)) {
            neighborMacs[IpKey(srcIp)] = view.sourceMac
        }

        if (firstInboundSeen.compareAndSet(false, true)) {
            AppLog.i("CarPlayNative: first NCM frame from the iPhone (userspace IPv6, local=${localAddress.hostAddress})")
            onFirstInbound()
        }

        val upperOff = off + IPV6_HEADER_BYTES
        when (nextHeader) {
            NEXT_ICMPV6 -> handleIcmpv6(view.sourceMac, srcIp, dstIp, frame, upperOff, payloadLen)
            NEXT_UDP -> handleUdp(srcIp, dstIp, frame, upperOff, payloadLen)
            NEXT_TCP -> handleTcp(view.sourceMac, srcIp, dstIp, frame, upperOff, payloadLen)
        }
    }

    private fun handleIcmpv6(
        srcMac: ByteArray,
        srcIp: ByteArray,
        dstIp: ByteArray,
        frame: ByteArray,
        off: Int,
        len: Int,
    ) {
        if (len < 4) return
        if (!verifyChecksum(srcIp, dstIp, NEXT_ICMPV6, frame, off, len)) return
        val type = frame[off].toInt() and 0xff
        when (type) {
            ICMPV6_NEIGHBOR_SOLICITATION -> {
                if (len < 24) return
                val targetIp = frame.copyOfRange(off + 8, off + 24)
                if (!targetIp.contentEquals(localIpv6Bytes)) return

                // RFC 4861: if source is unspecified (DAD), respond to all-nodes multicast ff02::1 without Solicited flag.
                val dad = isUnspecified(srcIp)
                val replyDstIp = if (dad) ALL_NODES_MULTICAST else srcIp
                val replyDstMac = if (dad) ALL_NODES_MAC else srcMac
                val flags = if (dad) 0x20 else 0x60 // Override (+ Solicited if unicast)

                val na = ByteArray(32)
                na[0] = ICMPV6_NEIGHBOR_ADVERTISEMENT.toByte()
                na[1] = 0
                na[4] = flags.toByte()
                localIpv6Bytes.copyInto(na, 8)
                na[24] = 2 // Target Link-Layer Address option
                na[25] = 1 // Length = 1 (8 bytes)
                hostMac.copyInto(na, 26)
                sendIpv6Packet(replyDstMac, replyDstIp, NEXT_ICMPV6, hopLimit = 255, payload = na, checksumOffset = 2)
            }
            ICMPV6_ECHO_REQUEST -> {
                if (!dstIp.contentEquals(localIpv6Bytes) && !isMulticast(dstIp)) return
                val reply = frame.copyOfRange(off, off + len)
                reply[0] = ICMPV6_ECHO_REPLY.toByte()
                reply[2] = 0
                reply[3] = 0
                sendIpv6Packet(srcMac, srcIp, NEXT_ICMPV6, hopLimit = 64, payload = reply, checksumOffset = 2)
            }
        }
    }

    private fun handleUdp(srcIp: ByteArray, dstIp: ByteArray, frame: ByteArray, off: Int, len: Int) {
        if (len < UDP_HEADER_BYTES) return
        if (!dstIp.contentEquals(localIpv6Bytes) && !isMulticast(dstIp)) return
        val udpLen = readU16(frame, off + 4)
        if (udpLen < UDP_HEADER_BYTES || udpLen > len) return
        if (!verifyChecksum(srcIp, dstIp, NEXT_UDP, frame, off, udpLen)) return

        val srcPort = readU16(frame, off)
        val dstPort = readU16(frame, off + 2)
        val endpoint = udpEndpoints[dstPort] ?: return
        val payload = frame.copyOfRange(off + UDP_HEADER_BYTES, off + udpLen)
        endpoint.enqueue(payload, InetAddress.getByAddress(srcIp), srcPort)
    }

    private fun handleTcp(
        srcMac: ByteArray,
        srcIp: ByteArray,
        dstIp: ByteArray,
        frame: ByteArray,
        off: Int,
        len: Int,
    ) {
        if (len < TCP_HEADER_BYTES) return
        if (!dstIp.contentEquals(localIpv6Bytes)) return
        val dataOffset = ((frame[off + 12].toInt() ushr 4) and 0x0f) * 4
        if (dataOffset < TCP_HEADER_BYTES || dataOffset > len) return
        if (!verifyChecksum(srcIp, dstIp, NEXT_TCP, frame, off, len)) return

        val srcPort = readU16(frame, off)
        val dstPort = readU16(frame, off + 2)
        val seq = readU32(frame, off + 4)
        val ack = readU32(frame, off + 8)
        val flags = frame[off + 13].toInt() and 0xff
        val window = readU16(frame, off + 14)
        val payloadOff = off + dataOffset
        val payloadLen = len - dataOffset

        val key = ConnKey(IpKey(srcIp), srcPort, dstPort)
        val existing = tcpConnections[key]
        if (existing != null) {
            existing.onSegment(srcMac, seq, ack, flags, window, frame, payloadOff, payloadLen)
            return
        }

        // Ignore RST for non-existent connections.
        if ((flags and TCP_RST) != 0) return

        val isSynOnly = (flags and TCP_SYN) != 0 && (flags and TCP_ACK) == 0
        if (isSynOnly) {
            val listener = tcpListeners[dstPort]
            if (listener != null && !listener.isClosed) {
                val (peerMss, peerWscale) = parseTcpOptions(frame, off + TCP_HEADER_BYTES, dataOffset - TCP_HEADER_BYTES)
                val conn = UserspaceTcpConnection(
                    key = key,
                    peerMac = srcMac.copyOf(),
                    peerIp = srcIp.copyOf(),
                    peerPort = srcPort,
                    localPort = dstPort,
                    peerInitialSeq = seq,
                    peerMss = peerMss.coerceIn(536, localMss),
                    peerWindowScale = peerWscale,
                    peerInitialWindow = window,
                )
                tcpConnections[key] = conn
                conn.sendSynAck()
                if (!listener.offerConnection(conn)) {
                    tcpConnections.remove(key, conn)
                    conn.abort("listener backlog full", sendRst = true)
                }
                return
            }
        }

        // No listener or unexpected segment: reply with RST.
        sendRst(srcMac, srcIp, dstPort, srcPort, seq, ack, flags, payloadLen)
    }

    private fun parseTcpOptions(frame: ByteArray, off: Int, len: Int): Pair<Int, Int?> {
        var mss = localMss
        var wscale: Int? = null
        var i = off
        val end = off + len
        while (i < end) {
            val kind = frame[i].toInt() and 0xff
            if (kind == 0) break // EOL
            if (kind == 1) { i++; continue } // NOP
            if (i + 1 >= end) break
            val optLen = frame[i + 1].toInt() and 0xff
            if (optLen < 2 || i + optLen > end) break
            when (kind) {
                2 -> if (optLen == 4) mss = readU16(frame, i + 2)
                3 -> if (optLen == 3) wscale = (frame[i + 2].toInt() and 0xff).coerceAtMost(14)
            }
            i += optLen
        }
        return mss to wscale
    }

    // -------------------------------------------------------------------------
    // Outbound IPv6 / TCP / UDP framing
    // -------------------------------------------------------------------------

    private fun sendIpv6Packet(
        dstMac: ByteArray,
        dstIp: ByteArray,
        nextHeader: Int,
        hopLimit: Int,
        payload: ByteArray,
        checksumOffset: Int,
    ) {
        if (closed.get()) return
        val frame = ByteArray(ETHERNET_HEADER_BYTES + IPV6_HEADER_BYTES + payload.size)
        dstMac.copyInto(frame, 0)
        hostMac.copyInto(frame, 6)
        putU16(frame, 12, EthernetIpv6.ETHERTYPE_IPV6)

        val ipOff = ETHERNET_HEADER_BYTES
        frame[ipOff] = 0x60 // IPv6 version 6
        putU16(frame, ipOff + 4, payload.size)
        frame[ipOff + 6] = nextHeader.toByte()
        frame[ipOff + 7] = hopLimit.toByte()
        localIpv6Bytes.copyInto(frame, ipOff + 8)
        dstIp.copyInto(frame, ipOff + 24)

        val upperOff = ipOff + IPV6_HEADER_BYTES
        payload.copyInto(frame, upperOff)

        if (checksumOffset >= 0) {
            frame[upperOff + checksumOffset] = 0
            frame[upperOff + checksumOffset + 1] = 0
            var csum = computeChecksum(localIpv6Bytes, dstIp, nextHeader, frame, upperOff, payload.size)
            if (csum == 0 && nextHeader == NEXT_UDP) csum = 0xffff
            putU16(frame, upperOff + checksumOffset, csum)
        }

        try {
            link.send(frame, SEND_TIMEOUT_MS)
        } catch (e: Exception) {
            if (!closed.get()) AppLog.w("CarPlayNative: NCM send failed (${e.javaClass.simpleName}: ${e.message})")
        }
    }

    private fun sendTcpSegment(
        dstMac: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        seq: Int,
        ack: Int,
        flags: Int,
        window: Int,
        options: ByteArray? = null,
        data: ByteArray? = null,
        dataOffset: Int = 0,
        dataLength: Int = 0,
    ) {
        val optLen = options?.size ?: 0
        val hdrLen = TCP_HEADER_BYTES + optLen
        val payload = ByteArray(hdrLen + dataLength)
        putU16(payload, 0, srcPort)
        putU16(payload, 2, dstPort)
        putU32(payload, 4, seq)
        putU32(payload, 8, ack)
        payload[12] = ((hdrLen / 4) shl 4).toByte()
        payload[13] = flags.toByte()
        putU16(payload, 14, window.coerceIn(0, 0xffff))
        if (options != null && optLen > 0) options.copyInto(payload, TCP_HEADER_BYTES)
        if (data != null && dataLength > 0) data.copyInto(payload, hdrLen, dataOffset, dataOffset + dataLength)
        sendIpv6Packet(dstMac, dstIp, NEXT_TCP, hopLimit = 64, payload = payload, checksumOffset = 16)
    }

    private fun sendRst(
        dstMac: ByteArray,
        dstIp: ByteArray,
        localPort: Int,
        peerPort: Int,
        peerSeq: Int,
        peerAck: Int,
        peerFlags: Int,
        payloadLen: Int,
    ) {
        if ((peerFlags and TCP_ACK) != 0) {
            sendTcpSegment(dstMac, dstIp, localPort, peerPort, peerAck, 0, TCP_RST, 0)
        } else {
            val advance = payloadLen + (if ((peerFlags and TCP_SYN) != 0) 1 else 0) + (if ((peerFlags and TCP_FIN) != 0) 1 else 0)
            sendTcpSegment(dstMac, dstIp, localPort, peerPort, 0, peerSeq + advance, TCP_RST or TCP_ACK, 0)
        }
    }

    private fun timerLoop() {
        try {
            while (!closed.get()) {
                Thread.sleep(TIMER_TICK_MS)
                val now = clock()
                for (conn in tcpConnections.values) {
                    conn.onTimer(now)
                }
            }
        } catch (_: InterruptedException) {
            // Stack closing.
        }
    }

    private fun verifyChecksum(
        srcIp: ByteArray,
        dstIp: ByteArray,
        nextHeader: Int,
        frame: ByteArray,
        off: Int,
        len: Int,
    ): Boolean {
        if (computeChecksum(srcIp, dstIp, nextHeader, frame, off, len) == 0) return true
        badChecksumCount++
        if (badChecksumCount <= 5 || badChecksumCount % 1000L == 0L) {
            AppLog.w("CarPlayNative: bad IPv6 checksum for proto=$nextHeader ($badChecksumCount so far)")
        }
        return false
    }

    private fun joinThread(thread: Thread) {
        if (thread === Thread.currentThread()) return
        try { thread.join(JOIN_MS) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        if (thread.isAlive) thread.interrupt()
    }

    // -------------------------------------------------------------------------
    // UDP Endpoint
    // -------------------------------------------------------------------------

    private class QueuedDatagram(val data: ByteArray, val address: InetAddress, val port: Int)

    private inner class UserspaceUdpEndpoint(override val localPort: Int) : AirPlayUdpEndpoint {
        private val queue = LinkedBlockingQueue<QueuedDatagram>(UDP_QUEUE_CAPACITY)
        private val endpointClosed = AtomicBoolean(false)

        fun enqueue(data: ByteArray, address: InetAddress, port: Int) {
            if (endpointClosed.get()) return
            // Drop oldest if full so real-time audio/timing never stalls the USB reader.
            if (!queue.offer(QueuedDatagram(data, address, port))) {
                queue.poll()
                queue.offer(QueuedDatagram(data, address, port))
            }
        }

        override fun receive(buffer: ByteArray): AirPlayDatagram {
            while (!endpointClosed.get() && !closed.get()) {
                val item = try {
                    queue.poll(200, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    throw SocketException("UDP endpoint interrupted")
                } ?: continue
                if (item.data.isEmpty() && endpointClosed.get()) throw SocketException("UDP endpoint closed")
                val copyLen = minOf(item.data.size, buffer.size)
                item.data.copyInto(buffer, 0, 0, copyLen)
                return AirPlayDatagram(copyLen, item.address, item.port)
            }
            throw SocketException("UDP endpoint closed")
        }

        override fun send(data: ByteArray, length: Int, address: InetAddress, port: Int) {
            if (endpointClosed.get() || closed.get()) throw SocketException("UDP endpoint closed")
            val dstIp = address.address
            if (dstIp.size != 16) throw IOException("UserspaceIpv6Stack supports IPv6 destinations only")
            val dstMac = if (isMulticast(dstIp)) {
                byteArrayOf(0x33, 0x33, dstIp[12], dstIp[13], dstIp[14], dstIp[15])
            } else {
                neighborMacs[IpKey(dstIp)] ?: return // Peer MAC not learned yet
            }
            val udp = ByteArray(UDP_HEADER_BYTES + length)
            putU16(udp, 0, localPort)
            putU16(udp, 2, port)
            putU16(udp, 4, udp.size)
            data.copyInto(udp, UDP_HEADER_BYTES, 0, length)
            sendIpv6Packet(dstMac, dstIp, NEXT_UDP, hopLimit = 64, payload = udp, checksumOffset = 6)
        }

        override fun close() {
            if (!endpointClosed.compareAndSet(false, true)) return
            udpEndpoints.remove(localPort, this)
            queue.clear()
        }
    }

    // -------------------------------------------------------------------------
    // TCP Listener
    // -------------------------------------------------------------------------

    private inner class UserspaceTcpListener(
        override val localPort: Int,
        backlog: Int,
    ) : AirPlayTcpListener {
        private val pending = LinkedBlockingQueue<UserspaceTcpConnection>(backlog.coerceAtLeast(4))
        private val listenerClosed = AtomicBoolean(false)
        val isClosed: Boolean get() = listenerClosed.get()

        fun offerConnection(conn: UserspaceTcpConnection): Boolean =
            !listenerClosed.get() && pending.offer(conn)

        override fun accept(): AirPlayTcpStream {
            while (!listenerClosed.get() && !closed.get()) {
                val conn = try {
                    pending.poll(200, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    throw SocketException("TCP listener interrupted")
                } ?: continue
                return conn
            }
            throw SocketException("TCP listener closed")
        }

        override fun close() {
            if (!listenerClosed.compareAndSet(false, true)) return
            tcpListeners.remove(localPort, this)
            while (true) {
                val conn = pending.poll() ?: break
                conn.abort("listener closed", sendRst = true)
            }
        }
    }

    // -------------------------------------------------------------------------
    // TCP Connection (RFC 793 server side + window scaling + OOO reassembly)
    // -------------------------------------------------------------------------

    private class UnackedSegment(
        val seq: Int,
        val data: ByteArray,
        val isSyn: Boolean = false,
        val isFin: Boolean = false,
        var sentAtMs: Long,
        var retries: Int = 0,
    ) {
        val endSeq: Int get() = seq + data.size + (if (isSyn) 1 else 0) + (if (isFin) 1 else 0)
    }

    private inner class UserspaceTcpConnection(
        private val key: ConnKey,
        @Volatile private var peerMac: ByteArray,
        private val peerIp: ByteArray,
        private val peerPort: Int,
        private val localPort: Int,
        peerInitialSeq: Int,
        private val peerMss: Int,
        peerWindowScale: Int?,
        peerInitialWindow: Int,
    ) : AirPlayTcpStream {

        private val connLock = Object()
        override val peerAddress: InetAddress = InetAddress.getByAddress(peerIp)

        private val useWscale = peerWindowScale != null
        private val peerWscaleShift = peerWindowScale ?: 0
        private val localWscaleShift = if (useWscale) LOCAL_WSCALE_SHIFT else 0

        // Send state
        private var sndUna: Int = initialSeq.addAndGet(64000)
        private var sndNxt: Int = sndUna
        private var peerWindowBytes: Int = (peerInitialWindow shl peerWscaleShift).coerceAtLeast(peerMss)
        private val unacked = ArrayDeque<UnackedSegment>()

        // Receive state
        private var rcvNxt: Int = peerInitialSeq + 1
        private val rxChunks = ArrayDeque<ByteArray>()
        private var rxOffset = 0
        private var rxBufferedBytes = 0
        private val outOfOrder = TreeMap<Long, ByteArray>()

        // Lifecycle
        private var synAcked = false
        private var peerFin = false
        private var localFin = false
        private var connClosed = false // dead: reset, timeout, abort, or both FINs done
        private var appClosed = false // the app called close(); the FIN may still be unacked
        private var lastAdvertisedBytes = 0 // window the peer last saw, in bytes
        private var finWait2DeadlineMs: Long? = null // set when our FIN is acked before the peer's FIN
        private var resetReason: String? = null
        @Volatile private var readTimeoutMs = 0

        fun sendSynAck() {
            val now = clock()
            val synSeq: Int
            val ackNum: Int
            val win: Int
            val options = buildSynAckOptions()
            synchronized(connLock) {
                synSeq = sndNxt
                sndNxt = synSeq + 1
                ackNum = rcvNxt
                win = advertisedWindowLocked()
                unacked.addLast(UnackedSegment(synSeq, ByteArray(0), isSyn = true, sentAtMs = now))
            }
            sendTcpSegment(peerMac, peerIp, localPort, peerPort, synSeq, ackNum, TCP_SYN or TCP_ACK, win, options = options)
        }

        private fun buildSynAckOptions(): ByteArray = if (useWscale) {
            byteArrayOf(
                2, 4, (localMss ushr 8).toByte(), localMss.toByte(), // MSS
                1, 3, 3, localWscaleShift.toByte(), // NOP + Window Scale
            )
        } else {
            byteArrayOf(
                2, 4, (localMss ushr 8).toByte(), localMss.toByte(), // MSS
            )
        }

        private fun windowFieldLocked(): Int {
            val free = (TCP_RCV_BUFFER_BYTES - rxBufferedBytes).coerceAtLeast(0)
            return (free ushr localWscaleShift).coerceIn(0, 0xffff)
        }

        /** The window field for a segment we send; it also records what the peer now sees. */
        private fun advertisedWindowLocked(): Int {
            val field = windowFieldLocked()
            lastAdvertisedBytes = field shl localWscaleShift
            return field
        }

        /** Takes the connection out of the table. The one place that does it. */
        private fun leaveTableLocked(reason: String?) {
            if (reason != null) resetReason = reason
            connClosed = true
            unacked.clear()
            connLock.notifyAll()
            tcpConnections.remove(key, this)
        }

        fun onSegment(
            srcMac: ByteArray,
            seq: Int,
            ack: Int,
            flags: Int,
            window: Int,
            frame: ByteArray,
            payloadOff: Int,
            payloadLen: Int,
        ) {
            peerMac = srcMac
            var needAck = false
            var sendAckSeq = 0
            var sendAckNum = 0
            var sendAckWin = 0
            var resendSynAck = false
            var synAckWin = 0

            synchronized(connLock) {
                if (connClosed) return

                if ((flags and TCP_RST) != 0) {
                    leaveTableLocked("peer reset TCP connection")
                    return
                }

                // Duplicate SYN while SYN-ACK is still unacked: retransmit SYN-ACK.
                if ((flags and TCP_SYN) != 0 && !synAcked) {
                    resendSynAck = true
                    synAckWin = advertisedWindowLocked()
                }

                if ((flags and TCP_ACK) != 0) {
                    peerWindowBytes = (window shl peerWscaleShift).coerceAtLeast(peerMss)
                    if (seqGreater(ack, sndUna) && !seqGreater(ack, sndNxt)) {
                        sndUna = ack
                        while (unacked.isNotEmpty() && !seqGreater(unacked.first().endSeq, sndUna)) {
                            val removed = unacked.removeFirst()
                            if (removed.isSyn) synAcked = true
                        }
                        connLock.notifyAll()
                    } else if (!synAcked && ack == sndNxt) {
                        synAcked = true
                        unacked.removeFirstOrNull()
                        connLock.notifyAll()
                    }
                }

                if (payloadLen > 0) {
                    if (!peerFin) acceptPayloadLocked(seq, frame, payloadOff, payloadLen)
                    needAck = true
                } else if ((flags and (TCP_FIN or TCP_SYN)) == 0 && seq != rcvNxt) {
                    // Keepalive or zero-window probe: RFC 793 wants an ACK for an unacceptable segment.
                    needAck = true
                }

                if ((flags and TCP_FIN) != 0) {
                    val finSeq = seq + payloadLen
                    if (finSeq == rcvNxt && !peerFin) {
                        rcvNxt++
                        peerFin = true
                        connLock.notifyAll()
                    }
                    // A FIN we already took (the peer missed our ACK) or one behind a gap is ACKed too.
                    needAck = true
                }

                if (needAck) {
                    sendAckSeq = sndNxt
                    sendAckNum = rcvNxt
                    sendAckWin = advertisedWindowLocked()
                }

                // Our FIN is acked: leave once the peer's FIN is in too, else linger (FIN_WAIT_2) for it.
                if (localFin && sndUna == sndNxt) {
                    if (peerFin) leaveTableLocked(null)
                    else if (finWait2DeadlineMs == null) finWait2DeadlineMs = clock() + FIN_WAIT_2_LINGER_MS
                }
            }

            if (resendSynAck) {
                sendTcpSegment(peerMac, peerIp, localPort, peerPort, sndUna, rcvNxt, TCP_SYN or TCP_ACK, synAckWin, options = buildSynAckOptions())
            } else if (needAck) {
                sendTcpSegment(peerMac, peerIp, localPort, peerPort, sendAckSeq, sendAckNum, TCP_ACK, sendAckWin)
            }
        }

        private fun acceptPayloadLocked(seq: Int, frame: ByteArray, payloadOff: Int, payloadLen: Int) {
            val delta = seq - rcvNxt
            if (delta == 0) {
                appendRxLocked(frame, payloadOff, payloadLen)
                rcvNxt += payloadLen
                drainOutOfOrderLocked()
                connLock.notifyAll()
            } else if (delta < 0) {
                // Partial overlap with already-received bytes.
                val skip = -delta
                if (skip < payloadLen) {
                    val keep = payloadLen - skip
                    appendRxLocked(frame, payloadOff + skip, keep)
                    rcvNxt += keep
                    drainOutOfOrderLocked()
                    connLock.notifyAll()
                }
            } else if (outOfOrder.size < MAX_OOO_SEGMENTS && rxBufferedBytes + delta < TCP_RCV_BUFFER_BYTES * 2) {
                val unsignedSeq = seq.toLong() and 0xffffffffL
                val existing = outOfOrder[unsignedSeq]
                if (existing == null || payloadLen > existing.size) {
                    outOfOrder[unsignedSeq] = frame.copyOfRange(payloadOff, payloadOff + payloadLen)
                }
            }
        }

        private fun drainOutOfOrderLocked() {
            while (outOfOrder.isNotEmpty()) {
                val expected = rcvNxt.toLong() and 0xffffffffL
                val next = outOfOrder.remove(expected) ?: break
                appendRxLocked(next, 0, next.size)
                rcvNxt += next.size
            }
        }

        private fun appendRxLocked(src: ByteArray, off: Int, len: Int) {
            rxChunks.addLast(src.copyOfRange(off, off + len))
            rxBufferedBytes += len
        }

        fun onTimer(nowMs: Long) {
            val toResend = ArrayList<Triple<UnackedSegment, Int, Int>>()
            var timedOut = false
            synchronized(connLock) {
                if (connClosed) return
                if (unacked.isEmpty()) {
                    val deadline = finWait2DeadlineMs
                    if (deadline != null && nowMs - deadline >= 0) leaveTableLocked(null)
                    return
                }
                for (seg in unacked) {
                    val rto = (RETRANSMIT_BASE_MS shl seg.retries.coerceAtMost(4))
                    if (nowMs - seg.sentAtMs >= rto) {
                        if (seg.retries >= MAX_RETRIES) {
                            timedOut = true
                            break
                        }
                        seg.retries++
                        seg.sentAtMs = nowMs
                        toResend.add(Triple(seg, rcvNxt, advertisedWindowLocked()))
                    }
                }
                if (timedOut) leaveTableLocked("TCP retransmit timeout")
            }
            for ((seg, ackNum, win) in toResend) {
                val flags = when {
                    seg.isSyn -> TCP_SYN or TCP_ACK
                    seg.isFin -> TCP_FIN or TCP_ACK
                    else -> TCP_PSH or TCP_ACK
                }
                val opts = if (seg.isSyn) buildSynAckOptions() else null
                sendTcpSegment(peerMac, peerIp, localPort, peerPort, seg.seq, ackNum, flags, win, opts, seg.data, 0, seg.data.size)
            }
        }

        fun abort(reason: String, sendRst: Boolean) {
            val rstSeq: Int
            synchronized(connLock) {
                if (connClosed) return
                rstSeq = sndNxt
                leaveTableLocked(reason)
            }
            if (sendRst) {
                sendTcpSegment(peerMac, peerIp, localPort, peerPort, rstSeq, 0, TCP_RST, 0)
            }
        }

        override fun setSoTimeout(timeoutMs: Int) { readTimeoutMs = timeoutMs.coerceAtLeast(0) }

        override fun setTcpNoDelay(on: Boolean) = Unit // Segments are always sent immediately.

        override val inputStream: InputStream = object : InputStream() {
            override fun read(): Int {
                val one = ByteArray(1)
                val n = read(one, 0, 1)
                return if (n < 0) -1 else one[0].toInt() and 0xff
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                val timeout = readTimeoutMs
                val deadline = if (timeout > 0) clock() + timeout else 0L
                var sendWinUpdate = false
                var ackSeq = 0
                var ackNum = 0
                var ackWin = 0
                val readCount: Int
                synchronized(connLock) {
                    while (rxChunks.isEmpty()) {
                        if (peerFin) return -1
                        if (connClosed || appClosed) {
                            val err = resetReason
                            if (err != null) throw SocketException(err)
                            return -1
                        }
                        if (timeout > 0) {
                            val remaining = deadline - clock()
                            if (remaining <= 0) throw SocketTimeoutException("TCP read timed out")
                            try { connLock.wait(remaining) } catch (_: InterruptedException) { throw SocketException("interrupted") }
                        } else {
                            try { connLock.wait(250) } catch (_: InterruptedException) { throw SocketException("interrupted") }
                        }
                    }
                    val head = rxChunks.first()
                    val avail = head.size - rxOffset
                    readCount = minOf(len, avail)
                    head.copyInto(b, off, rxOffset, rxOffset + readCount)
                    rxOffset += readCount
                    rxBufferedBytes -= readCount
                    if (rxOffset >= head.size) {
                        rxChunks.removeFirst()
                        rxOffset = 0
                    }
                    // Only a window the peer saw as small is worth a pure ACK; a mostly empty buffer sends none.
                    val grown = (windowFieldLocked() shl localWscaleShift) - lastAdvertisedBytes
                    if (lastAdvertisedBytes < TCP_RCV_BUFFER_BYTES / 2 && grown >= windowUpdateBytes) {
                        sendWinUpdate = true
                        ackSeq = sndNxt
                        ackNum = rcvNxt
                        ackWin = advertisedWindowLocked()
                    }
                }
                if (sendWinUpdate) {
                    sendTcpSegment(peerMac, peerIp, localPort, peerPort, ackSeq, ackNum, TCP_ACK, ackWin)
                }
                return readCount
            }
        }

        override val outputStream: OutputStream = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(b: ByteArray, off: Int, len: Int) {
                var pos = off
                var remaining = len
                while (remaining > 0) {
                    val segSeq: Int
                    val ackNum: Int
                    val win: Int
                    val chunk: ByteArray
                    synchronized(connLock) {
                        while (!connClosed && !appClosed && (sndNxt - sndUna) >= peerWindowBytes) {
                            try { connLock.wait(50) } catch (_: InterruptedException) { throw SocketException("interrupted") }
                        }
                        if (connClosed || appClosed) throw SocketException(resetReason ?: "TCP connection closed")
                        val inFlight = sndNxt - sndUna
                        val canSend = (peerWindowBytes - inFlight).coerceAtLeast(1)
                        val chunkLen = minOf(remaining, peerMss, canSend)
                        chunk = b.copyOfRange(pos, pos + chunkLen)
                        segSeq = sndNxt
                        sndNxt += chunkLen
                        ackNum = rcvNxt
                        win = advertisedWindowLocked()
                        unacked.addLast(UnackedSegment(segSeq, chunk, sentAtMs = clock()))
                    }
                    sendTcpSegment(peerMac, peerIp, localPort, peerPort, segSeq, ackNum, TCP_PSH or TCP_ACK, win, data = chunk, dataLength = chunk.size)
                    pos += chunk.size
                    remaining -= chunk.size
                }
            }
        }

        override fun close() {
            var sendFin = false
            var finSeq = 0
            var ackNum = 0
            var win = 0
            synchronized(connLock) {
                appClosed = true
                if (!localFin && !connClosed) {
                    localFin = true
                    sendFin = true
                    finSeq = sndNxt
                    sndNxt++
                    ackNum = rcvNxt
                    win = advertisedWindowLocked()
                    unacked.addLast(UnackedSegment(finSeq, ByteArray(0), isFin = true, sentAtMs = clock()))
                }
                // The connection stays in the table until both FINs are done, so onTimer can resend ours.
                connLock.notifyAll()
            }
            if (sendFin) {
                sendTcpSegment(peerMac, peerIp, localPort, peerPort, finSeq, ackNum, TCP_FIN or TCP_ACK, win)
            }
        }
    }

    // -------------------------------------------------------------------------
    // Keys & IPv6 helpers
    // -------------------------------------------------------------------------

    private class IpKey(val bytes: ByteArray) {
        private val hash = bytes.contentHashCode()
        override fun equals(other: Any?): Boolean = other is IpKey && bytes.contentEquals(other.bytes)
        override fun hashCode(): Int = hash
    }

    private data class ConnKey(val peerIp: IpKey, val peerPort: Int, val localPort: Int)

    companion object {
        const val DEFAULT_MTU = 1500
        private const val ETHERNET_HEADER_BYTES = 14
        private const val IPV6_HEADER_BYTES = 40
        private const val TCP_HEADER_BYTES = 20
        private const val UDP_HEADER_BYTES = 8

        private const val NEXT_TCP = 6
        private const val NEXT_UDP = 17
        private const val NEXT_ICMPV6 = 58

        private const val ICMPV6_ECHO_REQUEST = 128
        private const val ICMPV6_ECHO_REPLY = 129
        private const val ICMPV6_NEIGHBOR_SOLICITATION = 135
        private const val ICMPV6_NEIGHBOR_ADVERTISEMENT = 136

        private const val TCP_FIN = 0x01
        private const val TCP_SYN = 0x02
        private const val TCP_RST = 0x04
        private const val TCP_PSH = 0x08
        private const val TCP_ACK = 0x10

        private const val LOCAL_WSCALE_SHIFT = 4 // 65535 << 4 ≈ 1 MiB window for smooth 60fps H.264
        private const val TCP_RCV_BUFFER_BYTES = 512 * 1024
        private const val MAX_OOO_SEGMENTS = 64
        private const val UDP_QUEUE_CAPACITY = 256

        private const val EPHEMERAL_START = 49152
        private const val EPHEMERAL_END = 65535

        private const val RECV_TIMEOUT_MS = 250L
        private const val SEND_TIMEOUT_MS = 2000
        private const val TIMER_TICK_MS = 50L
        private const val RETRANSMIT_BASE_MS = 250L
        private const val MAX_RETRIES = 10
        // Linux waits 60 s in FIN_WAIT_2; a session opens many short sockets, and the iPhone closes promptly.
        private const val FIN_WAIT_2_LINGER_MS = 10_000L
        private const val JOIN_MS = 2000L

        private val ALL_NODES_MULTICAST = byteArrayOf(
            0xff.toByte(), 0x02, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1,
        )
        private val ALL_NODES_MAC = byteArrayOf(0x33, 0x33, 0, 0, 0, 1)

        /** Derives the RFC 4291 EUI-64 link-local IPv6 address `fe80::...` from a 6-byte MAC address. */
        fun linkLocalFromMac(mac: ByteArray): ByteArray {
            require(mac.size == EthernetIpv6.MAC_BYTES) { "MAC must be 6 bytes" }
            return byteArrayOf(
                0xfe.toByte(), 0x80.toByte(), 0, 0, 0, 0, 0, 0,
                (mac[0].toInt() xor 0x02).toByte(), mac[1], mac[2],
                0xff.toByte(), 0xfe.toByte(),
                mac[3], mac[4], mac[5],
            )
        }

        private fun isUnspecified(ip: ByteArray): Boolean = ip.all { it == 0.toByte() }
        private fun isMulticast(ip: ByteArray): Boolean = (ip[0].toInt() and 0xff) == 0xff
        private fun seqGreater(a: Int, b: Int): Boolean = (a - b) > 0

        internal fun computeChecksum(
            srcIp: ByteArray,
            dstIp: ByteArray,
            nextHeader: Int,
            data: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            var sum = 0L
            for (i in 0 until 16 step 2) sum += readU16(srcIp, i)
            for (i in 0 until 16 step 2) sum += readU16(dstIp, i)
            sum += (len ushr 16) and 0xffff
            sum += len and 0xffff
            sum += nextHeader and 0xff
            var i = off
            val end = off + len
            while (i + 1 < end) {
                sum += readU16(data, i)
                i += 2
            }
            if (i < end) sum += (data[i].toInt() and 0xff) shl 8
            while ((sum ushr 16) != 0L) sum = (sum and 0xffff) + (sum ushr 16)
            return sum.inv().toInt() and 0xffff
        }

        private fun readU16(b: ByteArray, off: Int): Int =
            ((b[off].toInt() and 0xff) shl 8) or (b[off + 1].toInt() and 0xff)

        private fun readU32(b: ByteArray, off: Int): Int =
            ((b[off].toInt() and 0xff) shl 24) or
                ((b[off + 1].toInt() and 0xff) shl 16) or
                ((b[off + 2].toInt() and 0xff) shl 8) or
                (b[off + 3].toInt() and 0xff)

        private fun putU16(b: ByteArray, off: Int, value: Int) {
            b[off] = (value ushr 8).toByte()
            b[off + 1] = value.toByte()
        }

        private fun putU32(b: ByteArray, off: Int, value: Int) {
            b[off] = (value ushr 24).toByte()
            b[off + 1] = (value ushr 16).toByte()
            b[off + 2] = (value ushr 8).toByte()
            b[off + 3] = value.toByte()
        }
    }
}
