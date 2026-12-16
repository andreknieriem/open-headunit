package com.andrerinas.openheadunit.utils

import android.content.Context
import android.util.DisplayMetrics
import android.view.WindowManager

object CarPlayScreenSize {
    /** The CarPlay DPI screen and the connect path must show and send the same number, so both ask here. */
    @Suppress("DEPRECATION")
    fun preset(context: Context, settings: Settings): SystemOptimizer.DisplaySizePreset {
        val display = (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay
        val m = DisplayMetrics()
        if (android.os.Build.VERSION.SDK_INT >= 17) display.getRealMetrics(m) else display.getMetrics(m)
        return OnboardingDisplayPolicy.initialPreset(
            settings.displaySizePreset,
            OnboardingDisplayPolicy.estimatePreset(m.widthPixels, m.heightPixels, m.xdpi, m.ydpi, m.densityDpi)
        )
    }
}
