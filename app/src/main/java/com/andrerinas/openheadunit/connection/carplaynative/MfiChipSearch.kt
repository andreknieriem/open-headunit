package com.andrerinas.openheadunit.connection.carplaynative

import android.content.Context
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.connection.carplaynative.MfiChipLocationPolicy.ChipText

/** The one search for the MFi chip, for Settings and the wizard. */
object MfiChipSearch {

    /**
     * Probes when the user asked or the unit is expected to hold a chip, and saves what that leaves. Null when it did
     * not probe. It blocks on I2C, so never call it on the main thread. One search runs at a time.
     */
    @Synchronized
    fun run(context: Context, userAsked: Boolean): MfiChipLocationPolicy.Verdict? {
        val probe = userAsked || MfiChipLocationPolicy.probeOnOpen(
            chipSaved = MfiChipFile.read(context) != null,
            propertyBus = MfiChipProbe.propertyBus(),
            carPlayShown = App.provide(context).settings.showsCarPlay(),
        )
        if (!probe) return null
        val scan = MfiChipProbe.probe(userAsked = userAsked)
        MfiChipFile.write(context, MfiChipLocationPolicy.remember(scan, MfiChipFile.read(context)))
        return scan.verdict
    }

    fun textRes(text: ChipText): Int = when (text) {
        ChipText.SEARCH -> R.string.carplay_native_chip_search
        ChipText.FOUND -> R.string.carplay_native_chip_found
        ChipText.NEEDS_ROOT -> R.string.carplay_native_chip_needs_root
        ChipText.UNREAD -> R.string.carplay_native_chip_unread
        ChipText.NONE -> R.string.carplay_native_chip_none
    }
}
