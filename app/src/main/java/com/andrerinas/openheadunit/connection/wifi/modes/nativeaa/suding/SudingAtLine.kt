package com.andrerinas.openheadunit.connection.wifi.modes.nativeaa.suding

/**
 * The AT control protocol Suding's `sdsdk816` Bluetooth daemon speaks on `/dev/rf_serial`.
 *
 * On Carlinkit Tbox / Suding units driven by `sdsdk816 /dev/ttyHS1`, the phone pairs with the
 * external CSR/Suding Bluetooth chip rather than `android.bluetooth`. `sdsdk816` publishes the
 * Android Auto RFCOMM UUID (`4de17a00-52cb-11e6-bdf4-0800200c9a66`) on that module, reports
 * connection state as CRLF-terminated ASCII lines on `/dev/rf_serial` (a symlink to `/dev/pts/N`),
 * and relays the raw RFCOMM byte stream over `/dev/socket/goc_rfcom` once a client sends the
 * connected phone's 12-character hex MAC address as a preamble.
 *
 * Protocol summary (`sdsdk816`):
 * - To daemon:
 *   - `AT#VE\r\n` -> daemon replies `DB<12 hex>\r\n` (local BT module MAC)
 *   - `AT#QV\r\n` -> daemon replies `BV<version>\r\n` (BT daemon/module firmware version)
 *   - `AT#QN\r\n` -> daemon replies `NA<name>\r\n` (local BT module name)
 *   - `AT#QI\r\n` -> when AA or iAP2 RFCOMM is currently open, daemon replies `IB`, `JH<12 hex>`,
 *     `SA<name>`, plus `AA` (for AA) or `US`/`UU<uuid>`/`UE` (for iAP2); silent when idle
 * - From daemon:
 *   - `IB` -> phone Bluetooth connected
 *   - `IA` -> phone Bluetooth disconnected
 *   - `JH<12 hex>` -> connected phone's Bluetooth MAC (no separators)
 *   - `SA<name>` -> connected phone's Bluetooth name
 *   - `DB<12 hex>` -> local Bluetooth module MAC (no separators)
 *   - `NA<name>` -> local Bluetooth module name
 *   - `BV<version>` -> Bluetooth firmware/stack version
 *   - `AA` -> phone opened Wireless Android Auto RFCOMM channel
 *   - `SS` -> phone closed Wireless Android Auto RFCOMM channel
 *   - `SV` -> iAP2 RFCOMM channel opened
 *   - `US`, `UU<hex>`, `UE` -> SDP UUID list framing
 *   - `SI<hex>`, `ZB<hex>` -> hex-encoded RFCOMM payload echoed on `/dev/rf_serial` while
 *     `/dev/socket/goc_rfcom` carries the raw binary stream
 *
 * Pure Kotlin so every parser edge case can be unit-tested on the JVM without hardware.
 */
object SudingAtLine {

    /** Queries the external Bluetooth module's own MAC address (`DB<12 hex>`). */
    const val CMD_QUERY_LOCAL_ADDRESS = "AT#VE\r\n"

    /** Queries the module/daemon firmware version (`BV<version>`). */
    const val CMD_QUERY_VERSION = "AT#QV\r\n"

    /**
     * Queries the active RFCOMM session (`IB`, `JH...`, `SA...`, and `AA` if AA RFCOMM is open).
     * `sdsdk816` answers only while an AA or iAP2 RFCOMM link is already up.
     */
    const val CMD_QUERY_INFO = "AT#QI\r\n"

    /** Exact byte length of the MAC preamble expected by `sdsdk816` on `/dev/socket/goc_rfcom`. */
    const val ATTACH_PREAMBLE_LENGTH = 12

    sealed class Event {
        /** Phone connected to the external Bluetooth module (`IB`). */
        object BluetoothConnected : Event()

        /** Phone disconnected from the external Bluetooth module (`IA`). */
        object BluetoothDisconnected : Event()

        /**
         * Connected phone's Bluetooth address (`JH<12 hex>`).
         * [address] is canonical `AA:BB:CC:DD:EE:FF`; [rawHex] is 12 uppercase hex chars.
         */
        data class PhoneLinked(val address: String, val rawHex: String) : Event()

        /** Connected phone's Bluetooth name (`SA<name>`). */
        data class PhoneName(val name: String) : Event()

        /** External Bluetooth module's own MAC address (`DB<12 hex>`), canonical `AA:BB:CC:DD:EE:FF`. */
        data class LocalAddress(val address: String) : Event()

        /** External Bluetooth module's own advertised name (`NA<name>`). */
        data class LocalName(val name: String) : Event()

        /** External Bluetooth module/daemon firmware version (`BV<version>`). */
        data class FirmwareVersion(val version: String) : Event()

        /** Phone opened the Wireless Android Auto RFCOMM channel (`AA`). */
        object ChannelOpened : Event()

        /** Phone closed the Wireless Android Auto RFCOMM channel (`SS`). */
        object ChannelClosed : Event()

        /** Phone opened an Apple iAP2 RFCOMM channel (`SV`). */
        object IapConnected : Event()

        /** SDP UUID list start/entry/end framing (`US`, `UU<hex>`, `UE`). */
        object SdpUuidFrame : Event()

        /**
         * RFCOMM payload hex echoed on `/dev/rf_serial` (`SI<hex>` / `ZB<hex>`) while
         * `/dev/socket/goc_rfcom` carries the binary stream.
         */
        object DataEcho : Event()

        /** Any other AT indication (`P0`..`P3`, vendor-specific lines, etc.). */
        data class Other(val line: String) : Event()
    }

    /** Parses one line from `/dev/rf_serial`, with or without trailing CR/LF. */
    fun parse(raw: String): Event {
        val original = raw.trim()
        if (original.isEmpty()) return Event.Other("")
        val upper = original.uppercase()
        when (upper) {
            "IB" -> return Event.BluetoothConnected
            "IA" -> return Event.BluetoothDisconnected
            "AA" -> return Event.ChannelOpened
            "SS" -> return Event.ChannelClosed
            "SV" -> return Event.IapConnected
            "US", "UE" -> return Event.SdpUuidFrame
        }
        if (upper.startsWith("JH") && upper.length == 14) {
            val hex = upper.substring(2)
            if (isHex(hex)) return Event.PhoneLinked(formatCanonical(hex), hex)
        }
        if (upper.startsWith("DB") && upper.length == 14) {
            val hex = upper.substring(2)
            if (isHex(hex)) return Event.LocalAddress(formatCanonical(hex))
        }
        if (upper.startsWith("SA") && original.length > 2) {
            val name = original.substring(2).trim()
            if (name.isNotEmpty()) return Event.PhoneName(name)
        }
        if (upper.startsWith("NA") && original.length > 2) {
            val name = original.substring(2).trim()
            if (name.isNotEmpty()) return Event.LocalName(name)
        }
        if (upper.startsWith("BV") && original.length > 2) {
            val version = original.substring(2).trim()
            if (version.isNotEmpty()) return Event.FirmwareVersion(version)
        }
        if (upper.startsWith("UU") && upper.length > 2 && isHex(upper.substring(2))) {
            return Event.SdpUuidFrame
        }
        if ((upper.startsWith("SI") || upper.startsWith("ZB")) && upper.length > 2) {
            val hex = upper.substring(2)
            if (hex.length % 2 == 0 && isHex(hex)) return Event.DataEcho
        }
        return Event.Other(original)
    }

    /**
     * Formats [address] (either `AA:BB:CC:DD:EE:FF` or bare 12 hex digits) as the exact 12-byte
     * uppercase ASCII hex preamble `sdsdk816` checks on `/dev/socket/goc_rfcom` (`length == 12`).
     */
    fun formatAttachPreamble(address: String?): ByteArray? {
        val stripped = address?.trim()
            ?.replace(":", "")
            ?.replace("-", "")
            ?.uppercase()
            ?: return null
        if (stripped.length != ATTACH_PREAMBLE_LENGTH || !isHex(stripped)) return null
        return stripped.toByteArray(Charsets.US_ASCII)
    }

    private fun formatCanonical(rawHex: String): String =
        rawHex.chunked(2).joinToString(":")

    private fun isHex(text: String): Boolean =
        text.isNotEmpty() && text.all { Character.digit(it, 16) >= 0 }
}
