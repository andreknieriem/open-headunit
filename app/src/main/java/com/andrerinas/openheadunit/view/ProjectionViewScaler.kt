package com.andrerinas.openheadunit.view

import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.view.Gravity
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.utils.AppLog
import com.andrerinas.openheadunit.utils.HeadUnitScreenConfig
import com.andrerinas.openheadunit.utils.Settings

object ProjectionViewScaler {

    fun updateScale(view: View, videoWidth: Int, videoHeight: Int) {
        if (videoWidth == 0 || videoHeight == 0 || view.width == 0 || view.height == 0) {
            return
        }

        val settings = App.provide(view.context).settings
        HeadUnitScreenConfig.init(view.context, view.resources.displayMetrics, settings)

        val usableW = HeadUnitScreenConfig.getUsableWidth()
        val usableH = HeadUnitScreenConfig.getUsableHeight()

        val mirrorFactor = if (settings.hudMirroring) -1.0f else 1.0f

        val finalScaleX = HeadUnitScreenConfig.getScaleX() * mirrorFactor
        val finalScaleY = HeadUnitScreenConfig.getScaleY()

        val lp = view.layoutParams
        var paramsChanged = false

        val parent = view.parent as? View
        val fit = SurfaceViewFitPolicy.decide(
            Build.VERSION.SDK_INT, view is ProjectionView,
            parent?.paddingLeft ?: 0, parent?.paddingTop ?: 0,
            if (parent == null) 0 else parent.width - parent.paddingLeft - parent.paddingRight,
            if (parent == null) 0 else parent.height - parent.paddingTop - parent.paddingBottom,
            finalScaleX, finalScaleY,
        )
        if (fit is SurfaceViewFitPolicy.Fit.Layout && view is ProjectionView) {
            if (lp.width != fit.width || lp.height != fit.height) {
                lp.width = fit.width
                lp.height = fit.height
                paramsChanged = true
            }
            if (lp is FrameLayout.LayoutParams && lp.gravity != Gravity.CENTER) {
                lp.gravity = Gravity.CENTER
                paramsChanged = true
            }
            if (paramsChanged) {
                view.layoutParams = lp
            }
            view.translationX = 0f
            view.translationY = 0f
            view.setVideoScale(fit.scaleXSign, 1f)
            view.setBufferSize(fit.bufferWidth, fit.bufferHeight)
            AppLog.i("[UI_DEBUG] SurfaceView sized by layout: ${fit.width}x${fit.height} at (${fit.left},${fit.top}), buffer ${fit.bufferWidth}x${fit.bufferHeight}, scale ${finalScaleX}x${finalScaleY}")
            return
        }
        (view as? ProjectionView)?.setBufferSize(0, 0)

        if (lp.width != ViewGroup.LayoutParams.MATCH_PARENT || 
            lp.height != ViewGroup.LayoutParams.MATCH_PARENT) {
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            paramsChanged = true
        }
        
        if (lp is FrameLayout.LayoutParams) {
            if (lp.gravity != Gravity.NO_GRAVITY) {
                lp.gravity = Gravity.NO_GRAVITY
                paramsChanged = true
            }
        }
        
        if (paramsChanged) {
            view.layoutParams = lp
        }

        view.translationX = 0f
        view.translationY = 0f

        if (view is IProjectionView) {
            view.setVideoScale(finalScaleX, finalScaleY)
        } else {
            view.scaleX = finalScaleX
            view.scaleY = finalScaleY
        }
        AppLog.i("[UI_DEBUG] Normal Scale. scaleX: $finalScaleX, scaleY: $finalScaleY")
    }
}
