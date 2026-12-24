package com.andrerinas.openheadunit.connection.carplaynative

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
        object NoChip : Verdict()
        object Absent : Verdict()
    }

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
        ?: listOf(Verdict.NeedsRoot, Verdict.InUse, Verdict.NoChip).firstOrNull { it in results }
        ?: Verdict.Absent

    /** The short reason for a verdict without a chip, or null for [Verdict.Found]. */
    fun reason(verdict: Verdict): String? = when (verdict) {
        is Verdict.Found -> null
        Verdict.NeedsRoot -> "permission denied"
        Verdict.InUse -> "in use"
        Verdict.NoChip -> "no chip"
        Verdict.Absent -> "absent"
    }

    /** A DER sequence. No challenge goes to a part that gives anything else. */
    fun isCertificate(bytes: ByteArray): Boolean = bytes.isNotEmpty() && bytes[0] == DER_SEQUENCE

    private const val DER_SEQUENCE: Byte = 0x30
}
