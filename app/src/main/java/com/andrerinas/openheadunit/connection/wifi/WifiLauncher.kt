package com.andrerinas.openheadunit.connection.wifi

import com.andrerinas.openheadunit.App

abstract class WifiLauncher(val manager: WifiLauncherManager) {


    abstract val mode: WifiLauncherMode

    abstract fun hasSameStartConfiguration(launcher: WifiLauncher): Boolean

    abstract fun hasWifiDirect(): Boolean

    /**
     * Whether the phone sits on an access point this device is hosting.
     *
     * The exact complement of [hasWifiDirect] over the routes that host a network at all, and the
     * launcher-side twin of `UserExitHotspotPolicy.usesHeadUnitHotspot`, which answers the same
     * question from the settings because it is asked after the launcher has been stopped.
     */
    abstract fun hostsOwnAccessPoint(): Boolean

    abstract fun hasWirelessServer(): Boolean

    abstract fun hasLocalDiscovery(): Boolean

    abstract fun start(noInfoToasts: Boolean)

    abstract fun stop(seq: WifiLauncherStopSequence)

    /** The next [stop] is a user exit. Only a launcher that closes something differently says so. */
    open fun noteUserExit() {}

    /** Whether a client dialling 5288 may claim the connection. Only Native in "Always" ever says no. */
    open fun admitsAapClient(peer: java.net.InetAddress): Boolean = true

    open fun restartDiscovery() {
        manager.startDiscovery()
    }


    protected val service get() = manager.service

    protected val settings get() = App.provide(service).settings
}
