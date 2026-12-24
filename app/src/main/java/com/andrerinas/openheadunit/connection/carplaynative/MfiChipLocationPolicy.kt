package com.andrerinas.openheadunit.connection.carplaynative

import com.andrerinas.openheadunit.connection.carplaynative.usb.IphoneUsbPolicy

/**
 * Which I2C bus holds the MFi chip, from what each bus gave. A bus that opens proves no chip: only a DER
 * certificate read back from it does.
 */
object MfiChipLocationPolicy {

    /** Vendor paths with an unknown protocol: never opened, only named in the log. */
    const val SOFT_I2C = "/dev/hk_softi2c"
    const val MCU_DIRECTORY = "/sys/bus/platform/drivers/mtc-car/mfi"

    sealed class Verdict {
        data class Found(val bus: Int, val address: Int, val major: Int) : Verdict()
        object NeedsRoot : Verdict()
        object InUse : Verdict()
        object ReadFailed : Verdict()
        object NoChip : Verdict()
        object Absent : Verdict()
    }

    /** What Settings and the wizard say about the chip. */
    enum class ChipText { SEARCH, FOUND, NEEDS_ROOT, UNREAD, NONE }

    /** Where a confirmed chip is, as the saved file holds it. */
    data class Location(val bus: Int, val address: Int) {
        fun stored(): String = "$bus:$address"

        companion object {
            /** Null for no value and for a malformed one. */
            fun parse(text: String?): Location? {
                val parts = text?.split(':')?.takeIf { it.size == 2 } ?: return null
                val bus = parts[0].toIntOrNull()?.takeIf { it >= 0 } ?: return null
                val address = parts[1].toIntOrNull()?.takeIf { it in MfiChipClient.ADDRESS_CANDIDATES } ?: return null
                return Location(bus, address)
            }
        }
    }

    /** What a probe saw: the unit's verdict and each visited bus's own result. */
    class Scan(val verdict: Verdict, val buses: Map<Int, Verdict>, val interrupted: Boolean = false)

    /** What a probe leaves saved. The saved bus's own result decides, and an unclear one keeps the chip. */
    fun remember(scan: Scan, saved: Location?): Location? {
        (scan.verdict as? Verdict.Found)?.let { return Location(it.bus, it.address) }
        if (saved == null) return null
        // With no result the bus is no longer listed, unless the probe stopped before it.
        val own = scan.buses[saved.bus] ?: return saved.takeIf { scan.interrupted }
        return saved.takeIf { own == Verdict.InUse || own == Verdict.ReadFailed }
    }

    /** Whether opening Settings probes by itself. A probe writes to the bus, so a unit with no sign of a chip waits for a tap. */
    fun probeOnOpen(chipSaved: Boolean, propertyBus: Int?, carPlayShown: Boolean): Boolean =
        carPlayShown && (chipSaved || (propertyBus != null && propertyBus >= 0))

    private val BUS_NODE = Regex("i2c-(\\d+)")
    private val UNLISTED_BUSES = (0..31).toList()

    /**
     * The buses to try, from the names in /dev. Null is a /dev that cannot be listed: each low bus is then
     * opened by name, which writes nothing, plus the bus the unit's property names.
     */
    fun buses(names: List<String>?, propertyBus: Int?): List<Int> =
        names?.mapNotNull { BUS_NODE.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }
            ?: (UNLISTED_BUSES + listOfNotNull(propertyBus?.takeIf { it >= 0 })).distinct()

    /** The bus the unit's property names first, when it exists, then the rest in bus order. */
    fun order(buses: List<Int>, propertyBus: Int?): List<Int> {
        val sorted = buses.sorted()
        return if (propertyBus != null && propertyBus in sorted) listOf(propertyBus) + sorted.filter { it != propertyBus } else sorted
    }

    /** A denied bus outranks a busy one: an unrelated driver may own 0x10 on an open bus. */
    fun choose(results: List<Verdict>): Verdict = results.firstOrNull { it is Verdict.Found }
        ?: listOf(Verdict.NeedsRoot, Verdict.InUse, Verdict.ReadFailed, Verdict.NoChip).firstOrNull { it in results }
        ?: Verdict.Absent

    /** [verdict] is the last search's, or null before one. A denied bus proves no chip. */
    fun chipText(verdict: Verdict?, chipSaved: Boolean): ChipText = when (verdict) {
        null -> if (chipSaved) ChipText.FOUND else ChipText.SEARCH
        // A later denied bus clears the saved chip while the screen still holds this verdict.
        is Verdict.Found -> if (chipSaved) ChipText.FOUND else ChipText.SEARCH
        Verdict.NeedsRoot -> ChipText.NEEDS_ROOT
        Verdict.InUse, Verdict.ReadFailed -> ChipText.UNREAD
        Verdict.NoChip, Verdict.Absent -> ChipText.NONE
    }

    /** Whether this Android version can run native CarPlay, so the wizard may look for a chip. */
    fun searchOffered(sdk: Int): Boolean = sdk >= IphoneUsbPolicy.API_FLOOR

    /** The short reason for a verdict without a chip, or null for [Verdict.Found]. */
    fun reason(verdict: Verdict): String? = when (verdict) {
        is Verdict.Found -> null
        Verdict.NeedsRoot -> "permission denied"
        Verdict.InUse -> "in use"
        Verdict.ReadFailed -> "read failed"
        Verdict.NoChip -> "no chip"
        Verdict.Absent -> "absent"
    }

    /** Each existing bus's own result, for the log: the verdict alone hides a bus that opened behind a denied one. */
    fun busReport(buses: Map<Int, Verdict>): String = buses.filterValues { it != Verdict.Absent }
        .entries.joinToString { (bus, own) -> "i2c-$bus ${reason(own) ?: "chip"}" }

    /** The log's last line. A bus that was not read leaves the answer open, so the line must not say "no chip". */
    fun summary(scan: Scan): String {
        val found = scan.verdict as? Verdict.Found
        val unread = scan.buses.filterValues { it == Verdict.NeedsRoot || it == Verdict.InUse || it == Verdict.ReadFailed }
        return when {
            found != null -> "MFi chip on i2c-${found.bus} at 0x${found.address.toString(16)}, protocol major ${found.major}"
            scan.interrupted -> "MFi chip search stopped before the end, so the result is not known"
            unread.isNotEmpty() -> "MFi chip not found, but not ruled out: ${busReport(unread)}"
            scan.verdict == Verdict.NoChip -> "no MFi chip on the I2C buses of this unit"
            else -> "no MFi chip: this unit has no I2C bus"
        }
    }

    /** A DER sequence. No challenge goes to a part that gives anything else. */
    fun isCertificate(bytes: ByteArray): Boolean = bytes.isNotEmpty() && bytes[0] == DER_SEQUENCE

    private const val DER_SEQUENCE: Byte = 0x30
}
