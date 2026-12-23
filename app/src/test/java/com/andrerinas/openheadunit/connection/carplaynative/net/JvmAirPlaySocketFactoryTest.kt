package com.andrerinas.openheadunit.connection.carplaynative.net

import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import org.junit.Assume.assumeTrue
import org.junit.Test

class JvmAirPlaySocketFactoryTest {

    @Test
    fun aUdpEndpointBindsTheFactoryAddressNotTheWildcard() {
        val other = InetAddress.getByName("127.0.0.2")
        val canUseOther = runCatching { DatagramSocket(InetSocketAddress(other, 0)).close() }.isSuccess
        assumeTrue(canUseOther)

        val endpoint = JvmAirPlaySocketFactory(InetAddress.getByName("127.0.0.1")).bindUdp(0)
        try {
            DatagramSocket(InetSocketAddress(other, endpoint.localPort)).close()
        } finally {
            endpoint.close()
        }
    }
}
