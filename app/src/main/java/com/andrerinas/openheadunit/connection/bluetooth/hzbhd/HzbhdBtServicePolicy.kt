package com.andrerinas.openheadunit.connection.bluetooth.hzbhd

import com.andrerinas.openheadunit.connection.wifi.MacAddressPolicy

/**
 * Rules for the hzbhd head-unit Bluetooth service: what may be sent, what a safe probe looks like,
 * and what to undo after a crash. Pure. The binder and the Parcel live in [HzbhdBtService].
 */
object HzbhdBtServicePolicy {

    const val PACKAGE = "com.hzbhd.service.bluetooth"
    const val ACTION = "com.hzbhd.midware.service.bluetooth"
    const val DESCRIPTOR = "com.hzbhd.proxy.bluetooth.aidl.IBtManager"
    const val TRANSACTION_SEND_DEVICE_ACTION = 4
    const val SERVICE_NAME_PREFIX = "hzbhd_"
    val SERVICE_NAMES = listOf("hzbhd_bluetooth", "hzbhd_BtService")

    const val SET_AA_DEVICE = "SET_AA_DEVICE"
    const val DISABLE_HFP = "DISABLE_HFP"
    const val DISCONN_HFP = "DISCONN_HFP"
    const val ENABLE_HFP = "ENABLE_HFP"
    const val CONN_HFP = "CONN_HFP"

    /** The only actions this app sends. Others on the same table dial, pair or rename. */
    val ALLOWED_ACTIONS = setOf(SET_AA_DEVICE, DISABLE_HFP, DISCONN_HFP, ENABLE_HFP, CONN_HFP)

    /** Not an action and not an address: a real server refuses it by name, a shifted table does not. */
    const val PROBE_ACTION = "OHU_PROBE_NOT_AN_ACTION"

    private const val ENUM_REFUSAL = "No enum constant"
    private const val ILLEGAL_ARGUMENT = "java.lang.IllegalArgumentException"
    private const val MARKER_SEPARATOR = "|"

    data class DeviceAction(val name: String, val address: String)

    data class ProbeVerdict(val pass: Boolean, val reason: String)

    /** What a session left behind: [bubble] is SET_AA_DEVICE, [hfp] is DISABLE_HFP, [session] owns it. */
    data class Marker(val address: String, val bubble: Boolean, val hfp: Boolean, val session: String = "")

    enum class Failure(val text: String) {
        NO_SERVICE("no hzbhd Bluetooth service answered"),
        DESCRIPTOR_MISMATCH("the service has another interface"),
        PROBE_FAILED("the service failed the probe"),
        UNSUPPORTED("the unit was marked unsupported"),
        ACTION_FAILED("an action failed"),
        NO_TARGET("no phone to act on"),
        REFUSED("Bluetooth is off or the session runs on this unit")
    }

    /** Upper case, as the unit compares it with String.equals. Null when it is no address. */
    fun normalizeAddress(raw: String?): String? = MacAddressPolicy.parse(raw)?.uppercase()

    /** Log form: the last two octets only. */
    fun mask(address: String?): String {
        val parsed = MacAddressPolicy.parse(address) ?: return "none"
        return "**:**:**:**:" + parsed.takeLast(5).uppercase()
    }

    /** PASS only when the server refused the probe name as an unknown enum constant. */
    fun probeVerdict(exceptionClass: String?, message: String?): ProbeVerdict = when {
        exceptionClass == null -> ProbeVerdict(false, "the probe name was accepted")
        exceptionClass != ILLEGAL_ARGUMENT -> ProbeVerdict(false, "the probe raised $exceptionClass")
        message == null -> ProbeVerdict(false, "the probe refusal has no message")
        !message.startsWith(ENUM_REFUSAL) -> ProbeVerdict(false, "the probe refusal is not an enum refusal")
        !message.contains(PROBE_ACTION) -> ProbeVerdict(false, "the probe refusal names another value")
        else -> ProbeVerdict(true, "the probe was refused as an unknown action")
    }

    /** A real action the server does not know: the table is not the one we expect. */
    fun isUnknownAction(exceptionClass: String?, message: String?): Boolean =
        exceptionClass == ILLEGAL_ARGUMENT && message?.startsWith(ENUM_REFUSAL) == true

    /** Whitelisted name, and a normalized phone address (an empty one only clears SET_AA_DEVICE). */
    fun mayTransmit(action: DeviceAction): Boolean {
        if (action.name !in ALLOWED_ACTIONS) return false
        if (action.address.isEmpty()) return action.name == SET_AA_DEVICE
        return normalizeAddress(action.address) == action.address
    }

    fun beginActions(raise: Boolean, keepCalls: Boolean, phone: String): List<DeviceAction> {
        val list = ArrayList<DeviceAction>()
        if (raise) list.add(DeviceAction(SET_AA_DEVICE, phone))
        if (keepCalls) {
            list.add(DeviceAction(DISABLE_HFP, phone))
            list.add(DeviceAction(DISCONN_HFP, phone))
        }
        return list
    }

    fun endActions(raise: Boolean, keepCalls: Boolean, phone: String): List<DeviceAction> {
        val list = ArrayList<DeviceAction>()
        if (keepCalls) {
            list.add(DeviceAction(ENABLE_HFP, phone))
            list.add(DeviceAction(CONN_HFP, phone))
        }
        if (raise) list.add(DeviceAction(SET_AA_DEVICE, ""))
        return list
    }

    /** At app start: no CONN_HFP, because the unit's own client reconnects the phone itself. */
    fun staleRepair(marker: Marker): List<DeviceAction> {
        val list = ArrayList<DeviceAction>()
        if (marker.hfp) list.add(DeviceAction(ENABLE_HFP, marker.address))
        if (marker.bubble) list.add(DeviceAction(SET_AA_DEVICE, ""))
        return list
    }

    /** The marker for what [sent] actually reached the service, or null when nothing did. */
    fun markerFor(phone: String, sent: List<DeviceAction>, session: String = ""): Marker? {
        val bubble = sent.any { it.name == SET_AA_DEVICE }
        val hfp = sent.any { it.name == DISABLE_HFP }
        return if (bubble || hfp) Marker(phone, bubble, hfp, session) else null
    }

    fun formatMarker(marker: Marker): String =
        listOf(marker.address, if (marker.bubble) "1" else "0", if (marker.hfp) "1" else "0", marker.session)
            .joinToString(MARKER_SEPARATOR)

    fun parseMarker(raw: String?): Marker? {
        val parts = raw?.split(MARKER_SEPARATOR) ?: return null
        if (parts.size != 4) return null
        val address = normalizeAddress(parts[0]) ?: return null
        if (parts.subList(1, 3).any { it != "0" && it != "1" }) return null
        return Marker(address, parts[1] == "1", parts[2] == "1", parts[3])
    }

    /** A session clears only its own marker: a late end task must not remove a newer one. */
    fun mayClear(stored: Marker?, session: String): Boolean = stored != null && stored.session == session

    /** A marker is stale unless the live session wrote it. [liveSession] is null with no session. */
    fun isStale(marker: Marker, liveSession: String?): Boolean = marker.session != liveSession

    /** A failure no retry can cure: the unit has no usable service. */
    fun isPermanent(failure: Failure?): Boolean =
        failure == Failure.DESCRIPTOR_MISMATCH || failure == Failure.PROBE_FAILED || failure == Failure.UNSUPPORTED

    /** After a repair try: drop the marker when it ran, or when no later start can make it run. */
    fun clearAfterRepair(failure: Failure?): Boolean = failure == null || isPermanent(failure)

    /** The session start found no phone or no Bluetooth: ask again on the next tick. */
    fun retryBegin(failure: Failure?): Boolean = failure == Failure.NO_TARGET || failure == Failure.REFUSED

    /** The present hold starts only for a keep-calls session where the vendor route did not hold. */
    fun startHold(keepCalls: Boolean, failure: Failure?): Boolean = keepCalls && failure != null

    /** Keep calls went off mid-session after DISABLE_HFP ran: give the hands-free back. */
    fun undoHfpNow(hfpRan: Boolean, keepCalls: Boolean): Boolean = hfpRan && !keepCalls

    private const val DESCRIPTOR_LOG_MAX = 120

    /** Log text for a route's answer: the descriptor cut short, `none`, or the error of a failed read. */
    fun describeDescriptor(descriptor: String?, error: String?): String = when {
        error != null -> "no answer ($error)"
        descriptor == null -> "none"
        else -> descriptor.take(DESCRIPTOR_LOG_MAX)
    }

    /** One line for the log: whether the vendor route is in use, and on a failure what each route answered. */
    fun verdict(failure: Failure?, routes: List<Pair<String, String>>, holdOn: Boolean): String {
        val base = if (failure == null) "hzbhd in use" else "hzbhd not used: ${failure.text}${routesText(routes)}"
        return if (holdOn) "$base, silent hold on" else base
    }

    /** The routes read, as ` (<route>=<descriptor>, ...)`, or empty when none was read. */
    fun routesText(routes: List<Pair<String, String>>): String =
        if (routes.isEmpty()) "" else routes.joinToString(", ", " (", ")") { "${it.first}=${it.second}" }

    fun settingsText(raise: Boolean, keep: Boolean): String =
        "stay in Android Auto during calls ${onOff(raise)}, keep calls on the phone ${onOff(keep)}"

    private fun onOff(value: Boolean) = if (value) "on" else "off"
}
