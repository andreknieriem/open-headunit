package com.andrerinas.openheadunit.utils

import androidx.annotation.StringRes
import com.andrerinas.openheadunit.R

/**
 * The flavor seam for the report-stopped test mode.
 *
 * Telling Android Auto the car is parked while it is not gets around its driving restrictions, which
 * the Play Store does not allow, so only the github build offers it. The playstore copy of this file
 * answers no and carries no copy. Every caller in `main` asks [isAvailable] first, and
 * [com.andrerinas.openheadunit.aap.protocol.messages.ReportStoppedPolicy] reports nothing when it is
 * false.
 */
object ReportStoppedControl {

    fun isAvailable(): Boolean = true

    /**
     * The settings row's copy, which lives in `app/src/github/res/values/strings.xml`. `main` cannot
     * say `R.string.report_stopped_next_connection`: the strings do not exist in the playstore flavor.
     */
    @StringRes
    val rowNameRes: Int = R.string.report_stopped_next_connection
    @StringRes
    val rowDescriptionRes: Int = R.string.report_stopped_next_connection_description
    @StringRes
    val rowHelpRes: Int = R.string.report_stopped_next_connection_help
}
