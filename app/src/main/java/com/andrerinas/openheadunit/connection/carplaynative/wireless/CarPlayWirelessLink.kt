package com.andrerinas.openheadunit.connection.carplaynative.wireless

/** Which network wireless CarPlay puts the iPhone on. */
enum class CarPlayWirelessLink(val id: Int) {

    /** A WiFi Direct group with this unit as owner. The default. */
    WIFI_DIRECT(0),

    /** A WPA2 network the unit is already on: its own hotspot or a shared router. The user names it and gives the password. */
    NAMED_NETWORK(1);

    companion object {
        val DEFAULT = WIFI_DIRECT

        fun byIdOrDefault(id: Int): CarPlayWirelessLink = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

/**
 * The named-network link: which interface to advertise and what to tell the iPhone. The SSID must belong to the
 * interface whose address goes out, or the iPhone joins one network and dials an address on another.
 */
object CarPlayWirelessLinkPolicy {

    /** The iPhone Personal Hotspot subnet, 172.20.10.0/28. CarPlay to the iPhone's own hotspot is a known failure. */
    private const val IPHONE_HOTSPOT_PREFIX = "172.20.10."
    private const val IPHONE_HOTSPOT_LAST_HOST = 15

    class Interface(val name: String, val ipv4: String)

    enum class Refusal(val line: String) {
        NO_PASSWORD("CarPlayWireless: named network has no password; iOS needs a WPA2 network"),
        NO_SSID("CarPlayWireless: named network has no name and Android does not tell the joined one"),
        NOT_ON_NETWORK("CarPlayWireless: this unit is on no network with the given name and has no hotspot up"),
        NO_ADDRESS("CarPlayWireless: named network chosen but WiFi has no IPv4 address yet"),
        IPHONE_HOTSPOT("CarPlayWireless: the unit is on an iPhone Personal Hotspot; CarPlay cannot use the iPhone's own hotspot"),
    }

    sealed class Pick {
        class Use(val interfaceName: String, val ipv4: String, val ssid: String, val passphrase: String, val station: Boolean) : Pick()
        class Refuse(val refusal: Refusal) : Pick()
    }

    /**
     * [stationSsid] and [stationIpv4] are what Android reports for the joined network; null when it will not say or none.
     * The station is the `wlan*` interface with [stationIpv4]. Any other `wlan*`, `ap*` or `swlan*` is the unit's hotspot
     * (older units put it on `wlan1`). A mobile or wired address never goes out.
     */
    fun pick(userSsid: String, password: String, stationSsid: String?, stationIpv4: String?, interfaces: List<Interface>): Pick {
        if (password.isEmpty()) return Pick.Refuse(Refusal.NO_PASSWORD)
        val station = stationIpv4?.let { ip -> interfaces.firstOrNull { it.ipv4 == ip && it.name.lowercase().startsWith("wlan") } }
        val hotspot = interfaces.firstOrNull { it !== station && it.name.lowercase().let { n -> n.startsWith("wlan") || n.startsWith("ap") || n.startsWith("swlan") } }
        val ssid = userSsid.trim()
        val use: Pick.Use = when {
            ssid.isEmpty() -> when {
                station == null -> return Pick.Refuse(Refusal.NO_ADDRESS)
                stationSsid == null -> return Pick.Refuse(Refusal.NO_SSID)
                else -> Pick.Use(station.name, station.ipv4, stationSsid, password, station = true)
            }
            station != null && stationSsid == ssid -> Pick.Use(station.name, station.ipv4, ssid, password, station = true)
            hotspot != null -> Pick.Use(hotspot.name, hotspot.ipv4, ssid, password, station = false)
            // Android hides the joined SSID without the location permission: trust the user's name then.
            station != null && stationSsid == null -> Pick.Use(station.name, station.ipv4, ssid, password, station = true)
            station == null -> return Pick.Refuse(Refusal.NO_ADDRESS)
            else -> return Pick.Refuse(Refusal.NOT_ON_NETWORK)
        }
        return if (use.station && isIphoneHotspot(use.ipv4)) Pick.Refuse(Refusal.IPHONE_HOTSPOT) else use
    }

    /** `WifiInfo.getIpAddress` (API 1) packs the station address low byte first; 0 means no station. */
    fun ipv4Text(packed: Int): String? =
        if (packed == 0) null else "${packed and 0xff}.${packed shr 8 and 0xff}.${packed shr 16 and 0xff}.${packed ushr 24}"

    fun isIphoneHotspot(ipv4: String): Boolean =
        ipv4.startsWith(IPHONE_HOTSPOT_PREFIX) && ipv4.removePrefix(IPHONE_HOTSPOT_PREFIX).toIntOrNull()?.let { it in 0..IPHONE_HOTSPOT_LAST_HOST } == true

    /** Android's "<unknown ssid>" and an empty name both mean it will not say. */
    fun stationSsid(raw: String?): String? = raw?.trim('"')?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }

    /**
     * A WiFi join restarts the named link when its first start found no network. WiFi Direct needs no such kick,
     * and a listener the user closed stays closed until the user starts it.
     */
    fun restartsOnWifiJoin(link: CarPlayWirelessLink, connected: Boolean, listening: Boolean, stoppedByUser: Boolean, carPlayWanted: Boolean): Boolean =
        link == CarPlayWirelessLink.NAMED_NETWORK && connected && !listening && !stoppedByUser && carPlayWanted

    /** What asks: the service's own, a search that found the chip by itself, or the user. Weakest first. */
    enum class StartTrigger { LAUNCH, SEARCH, USER }

    /** What to do with the listener. OWE: Android Auto is in the way, so ask again when its session ends. */
    enum class Step { NOTHING, START, RESTART, CLOSE, OWE }

    /**
     * A user's stop yields only to the user, a live session is cut for a changed link but not for a new signer,
     * and a late start waits for Android Auto, since it can create a Wi-Fi Direct group.
     */
    fun step(
        trigger: StartTrigger, carPlayWanted: Boolean, listening: Boolean, live: Boolean,
        stoppedByUser: Boolean, androidAutoBusy: Boolean, linkChanged: Boolean, signerStale: Boolean,
    ): Step = when {
        !carPlayWanted -> Step.CLOSE
        listening && linkChanged -> Step.RESTART
        live || (listening && !signerStale) -> Step.NOTHING
        !listening && stoppedByUser && trigger != StartTrigger.USER -> Step.NOTHING
        androidAutoBusy && trigger != StartTrigger.LAUNCH -> Step.OWE
        listening -> Step.RESTART
        else -> Step.START
    }

    /**
     * Whether a start holds the listener for the driver prompt. A late start after the home's check gets no
     * prompt to release it. The launch start holds after a check too, unless that check asked nothing.
     */
    fun holdsForPrompt(asksAlways: Boolean, trigger: StartTrigger, promptChecked: Boolean, noPromptCame: Boolean): Boolean =
        asksAlways && !noPromptCame && (trigger == StartTrigger.LAUNCH || !promptChecked)

    /** A failed start gets one more try: a restart can read the group that it is removing. */
    fun triesStartAgain(started: Boolean, secondTry: Boolean, stoppedByUser: Boolean): Boolean =
        !started && !secondTry && !stoppedByUser

    /** The network the iPhone is told about comes from the link the listener started on, at start and at each iAP2 connect. */
    fun <T> networkFor(link: CarPlayWirelessLink, wifiDirect: () -> T?, named: () -> T?): T? =
        if (link == CarPlayWirelessLink.WIFI_DIRECT) wifiDirect() else named()

    /**
     * Picks the Wi-Fi Direct Group Owner interface when [CarPlayWirelessLink.WIFI_DIRECT] is active.
     *
     * Requires both a non-empty P2P SSID and passphrase and an active `p2p*` IPv4 interface; never
     * falls back to the station (`wlan0`) network without a passphrase, because iOS fails to join
     * an open/passwordless network for wireless CarPlay.
     */
    fun pickWifiDirect(apSsid: String?, apPassphrase: String?, interfaces: List<Interface>): Pick.Use? {
        val ssid = apSsid?.trim().orEmpty()
        val pass = apPassphrase.orEmpty()
        if (ssid.isEmpty() || pass.isEmpty()) return null
        val p2p = interfaces.firstOrNull { it.name.lowercase().startsWith("p2p") } ?: return null
        return Pick.Use(p2p.name, p2p.ipv4, ssid, pass, station = false)
    }

    /**
     * Whether Native AA is already managing the head unit's Wi-Fi Direct group.
     *
     * When true, wireless CarPlay waits for and reuses that shared P2P group instead of racing
     * `WifiP2pManager.createGroup()` against `WifiDirectManager` at startup.
     */
    fun shouldWaitForNativeWifiDirect(
        showsAndroidAuto: Boolean,
        showsWifi: Boolean,
        wifiModeIsNative: Boolean,
        nativeStrategyIsWifiDirect: Boolean,
    ): Boolean = showsAndroidAuto && showsWifi && wifiModeIsNative && nativeStrategyIsWifiDirect

    /**
     * Only remove the P2P group on CarPlay stop when CarPlay created it itself and Native AA is
     * not actively sharing Wi-Fi Direct.
     */
    fun shouldRemoveP2pGroupOnStop(ownsP2pGroup: Boolean, nativeWifiDirectActive: Boolean): Boolean =
        ownsP2pGroup && !nativeWifiDirectActive
}
