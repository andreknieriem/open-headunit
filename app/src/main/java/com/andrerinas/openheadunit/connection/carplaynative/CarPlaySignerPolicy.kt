package com.andrerinas.openheadunit.connection.carplaynative

/** Which signer native CarPlay would use: a confirmed chip, else a reachable Link, else the imported file, else the local offline-MFi fallback, else none. */
object CarPlaySignerPolicy {

    enum class Choice(val label: String) { CHIP("chip"), LINK("link"), FILE("file"), LOCAL("local"), NONE("none") }

    fun choose(
        chipConfirmed: Boolean,
        linkReachable: Boolean,
        identityFileValid: Boolean,
        localIdentityAvailable: Boolean = false,
    ): Choice = when {
        chipConfirmed -> Choice.CHIP
        linkReachable -> Choice.LINK
        identityFileValid -> Choice.FILE
        localIdentityAvailable -> Choice.LOCAL
        else -> Choice.NONE
    }
}
