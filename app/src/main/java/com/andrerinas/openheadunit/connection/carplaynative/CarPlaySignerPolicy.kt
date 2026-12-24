package com.andrerinas.openheadunit.connection.carplaynative

/**
 * Which signer native CarPlay would use: a confirmed chip, else a reachable Link, else the imported file, else none.
 * A chip whose last signature failed gives way to a valid file, as the chip-first source does.
 */
object CarPlaySignerPolicy {

    enum class Choice(val label: String) { CHIP("chip"), LINK("link"), FILE("file"), NONE("none") }

    fun choose(chipConfirmed: Boolean, linkReachable: Boolean, identityFileValid: Boolean, chipSignFailed: Boolean): Choice = when {
        chipConfirmed -> if (chipSignFailed && identityFileValid) Choice.FILE else Choice.CHIP
        linkReachable -> Choice.LINK
        identityFileValid -> Choice.FILE
        else -> Choice.NONE
    }

    /** Whether the wizard's native CarPlay switch can be used. It can always be turned off. */
    fun switchEnabled(filePresent: Boolean, chipSaved: Boolean, alreadyOn: Boolean): Boolean = filePresent || chipSaved || alreadyOn
}
