package com.andrerinas.openheadunit.utils

import android.content.Context
import android.util.DisplayMetrics
import android.view.WindowManager

object CarPlayScreenSize {
    /** The CarPlay DPI screen and the connect path must show and send the same number, so both ask here. */
    fun preset(context: Context, settings: Settings): SystemOptimizer.DisplaySizePreset {
        val m = realMetrics(context)
        return OnboardingDisplayPolicy.initialPreset(
            settings.displaySizePreset,
            OnboardingDisplayPolicy.estimatePreset(m.widthPixels, m.heightPixels, m.xdpi, m.ydpi, m.densityDpi)
        )
    }

    /** The size to ask CarPlay for. Read at each call, so a changed fullscreen mode counts at the next session. */
    fun display(context: Context, settings: Settings): Pair<Int, Int> {
        val real = realMetrics(context)
        val reported = context.resources.displayMetrics
        return CarPlayDpiPolicy.displaySize(
            settings.fullscreenMode, real.widthPixels to real.heightPixels, reported.widthPixels to reported.heightPixels,
            settings.screenOrientation,
        )
    }

    @Suppress("DEPRECATION")
    private fun realMetrics(context: Context): DisplayMetrics {
        val display = (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay
        val m = DisplayMetrics()
        if (android.os.Build.VERSION.SDK_INT >= 17) display.getRealMetrics(m) else display.getMetrics(m)
        return m
    }
}
