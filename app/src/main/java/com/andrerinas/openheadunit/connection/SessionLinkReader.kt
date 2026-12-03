package com.andrerinas.openheadunit.connection

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import com.andrerinas.openheadunit.connection.projection.SocketProjectionConnection
import com.andrerinas.openheadunit.connection.wifi.direct.P2pInterfaceNamePolicy
import com.andrerinas.openheadunit.connection.wifi.direct.WifiBandCapability
import com.andrerinas.openheadunit.utils.AppLog
import java.net.Inet4Address
import java.net.NetworkInterface

/** Reads the route and band a socket session runs on, once, while the socket is live. */
internal object SessionLinkReader {

    @Suppress("DEPRECATION")
    fun read(context: Context, socket: SocketProjectionConnection): VideoStarvationPolicy.Link {
        if (socket.isSingleMessage) return VideoStarvationPolicy.linkOf(true, false, false, 0)
        return try {
            val local = socket.localInetAddress
            val info = (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.connectionInfo
            val onStation = VideoStarvationPolicy.sameIpv4((local as? Inet4Address)?.address, info?.ipAddress ?: 0)
            val p2p = !onStation && local != null &&
                P2pInterfaceNamePolicy.canCarryGroupAddress(NetworkInterface.getByInetAddress(local)?.name)
            val frequency = when {
                // WifiInfo.getFrequency() is API 21: the check stays here so lint can see it.
                onStation -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) info?.frequency ?: 0 else 0
                p2p -> WifiBandCapability.sessionFrequencyMhz()
                else -> 0
            }
            VideoStarvationPolicy.linkOf(false, onStation, p2p, frequency)
        } catch (e: Exception) {
            AppLog.d("SessionLinkReader: could not read the session's link: ${e.message}")
            VideoStarvationPolicy.Link(VideoStarvationPolicy.Route.OTHER)
        }
    }
}
