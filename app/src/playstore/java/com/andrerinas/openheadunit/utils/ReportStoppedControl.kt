package com.andrerinas.openheadunit.utils

import androidx.annotation.StringRes

/**
 * The Play Store build has no report-stopped test mode, and this is the seam that says so.
 *
 * Telling Android Auto the car is parked while it is not gets around its driving restrictions, which
 * the Play Store does not allow. [isAvailable] answers false, the settings row is never rendered,
 * and [com.andrerinas.openheadunit.aap.protocol.messages.ReportStoppedPolicy] reports nothing.
 *
 * Keep this file's signatures identical to the github copy at
 * `app/src/github/java/com/andrerinas/openheadunit/utils/ReportStoppedControl.kt`.
 */
object ReportStoppedControl {

    fun isAvailable(): Boolean = false

    /** No copy: the strings live in the github flavor's resources. Nothing reads these here. */
    @StringRes
    val rowNameRes: Int = 0
    @StringRes
    val rowDescriptionRes: Int = 0
    @StringRes
    val rowHelpRes: Int = 0
}
