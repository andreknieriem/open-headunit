package com.andrerinas.openheadunit.connection.carplaynative.net

import android.os.SystemClock
import com.andrerinas.openheadunit.connection.carplaynative.usb.EthernetLink
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * The IPv6 network layer for one native CarPlay session: produces the local IPv6 address announced in iAP2
 * StartSession, supplies TCP/UDP listeners for AirPlayServer, and closes its worker threads on teardown.
 */
interface CarPlayNetwork : Closeable {
    /** The 16-byte local IPv6 address announced to the iPhone in iAP2 0x4301 StartSession. */
    val localIpv6Bytes: ByteArray

    /** The local address passed to AirPlayServer and PeerGate. */
    val localAddress: InetAddress

    /** The socket factory AirPlayServer binds its control, event, screen, audio, timing and keepalive sockets on. */
    val sockets: AirPlaySocketFactory
}

/** Opens the IPv6 network layer over an already-opened USB CDC-NCM [EthernetLink]. */
fun interface CarPlayNetworkOpener {
    @Throws(IOException::class)
    fun open(
        ncm: EthernetLink,
        hostMac: ByteArray,
        onFirstInbound: () -> Unit,
        onError: (String) -> Unit,
    ): CarPlayNetwork
}

/** Default production opener: runs [UserspaceIpv6Stack] directly over USB CDC-NCM without any Android VpnService. */
object UserspaceCarPlayNetworkOpener : CarPlayNetworkOpener {
    override fun open(
        ncm: EthernetLink,
        hostMac: ByteArray,
        onFirstInbound: () -> Unit,
        onError: (String) -> Unit,
    ): CarPlayNetwork = UserspaceIpv6Stack(ncm, hostMac, onFirstInbound, onError, clock = SystemClock::elapsedRealtime).also { it.start() }
}

/**
 * Transport-agnostic socket factory for [com.andrerinas.openheadunit.connection.carplaynative.airplay.AirPlayServer].
 * Backed by either standard JVM sockets ([JvmAirPlaySocketFactory], used by tests and future Wi-Fi transport)
 * or the userspace IPv6/TCP/UDP stack ([UserspaceIpv6Stack]) directly over USB CDC-NCM without a VpnService.
 */
interface AirPlaySocketFactory : Closeable {
    val localAddress: InetAddress

    fun bindTcp(port: Int = 0, backlog: Int = 2): AirPlayTcpListener

    fun bindUdp(port: Int = 0, receiveBufferBytes: Int = 0): AirPlayUdpEndpoint
}

interface AirPlayTcpListener : Closeable {
    val localPort: Int

    fun accept(): AirPlayTcpStream
}

interface AirPlayTcpStream : Closeable {
    val peerAddress: InetAddress
    val inputStream: InputStream
    val outputStream: OutputStream

    fun setSoTimeout(timeoutMs: Int)

    fun setTcpNoDelay(on: Boolean)
}

class AirPlayDatagram(
    val length: Int,
    val address: InetAddress,
    val port: Int,
)

interface AirPlayUdpEndpoint : Closeable {
    val localPort: Int

    fun receive(buffer: ByteArray): AirPlayDatagram

    fun send(data: ByteArray, length: Int, address: InetAddress, port: Int)
}

/** Standard JVM socket implementation bound to [localAddress]. */
class JvmAirPlaySocketFactory(override val localAddress: InetAddress) : AirPlaySocketFactory {

    override fun bindTcp(port: Int, backlog: Int): AirPlayTcpListener {
        val server = ServerSocket(port, backlog, localAddress)
        return object : AirPlayTcpListener {
            override val localPort: Int get() = server.localPort
            override fun accept(): AirPlayTcpStream = JvmTcpStream(server.accept())
            override fun close() = server.close()
        }
    }

    override fun bindUdp(port: Int, receiveBufferBytes: Int): AirPlayUdpEndpoint {
        val socket = DatagramSocket(null).apply {
            bind(InetSocketAddress(localAddress, port))
            if (receiveBufferBytes > 0) runCatching { receiveBufferSize = receiveBufferBytes }
        }
        return object : AirPlayUdpEndpoint {
            override val localPort: Int get() = socket.localPort

            override fun receive(buffer: ByteArray): AirPlayDatagram {
                val packet = DatagramPacket(buffer, buffer.size)
                socket.receive(packet)
                return AirPlayDatagram(packet.length, packet.address, packet.port)
            }

            override fun send(data: ByteArray, length: Int, address: InetAddress, port: Int) {
                socket.send(DatagramPacket(data, length, InetSocketAddress(address, port)))
            }

            override fun close() = socket.close()
        }
    }

    override fun close() = Unit

    private class JvmTcpStream(private val socket: Socket) : AirPlayTcpStream {
        override val peerAddress: InetAddress get() = socket.inetAddress
        override val inputStream: InputStream get() = socket.getInputStream()
        override val outputStream: OutputStream get() = socket.getOutputStream()
        override fun setSoTimeout(timeoutMs: Int) { socket.soTimeout = timeoutMs }
        override fun setTcpNoDelay(on: Boolean) { socket.tcpNoDelay = on }
        override fun close() = socket.close()
    }
}
