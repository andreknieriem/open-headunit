package com.andrerinas.openheadunit.connection.carplaynative

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.content.ContextCompat
import com.andrerinas.openheadunit.R
import com.andrerinas.openheadunit.connection.carplaynative.airplay.InfoPlist
import com.andrerinas.openheadunit.utils.AppLog
import java.io.ByteArrayOutputStream

/**
 * Renders the app launcher icon into the PNG sizes Apple CarPlay expects in `/info` (`oemIcons`)
 * so iOS displays the "Return to Car" / Open Headunit icon on the CarPlay home screen.
 */
object CarPlayOemIcons {

    private val ICON_SIZES_PX = listOf(120, 180)

    @Volatile
    private var cached: List<InfoPlist.Icon>? = null

    fun load(context: Context): List<InfoPlist.Icon> {
        cached?.let { return it }
        return synchronized(this) {
            cached?.let { return it }
            val rendered = renderIcons(context)
            if (rendered.isNotEmpty()) cached = rendered
            rendered
        }
    }

    private fun renderIcons(context: Context): List<InfoPlist.Icon> = try {
        val drawable = ContextCompat.getDrawable(context, R.mipmap.ic_launcher) ?: return emptyList()
        ICON_SIZES_PX.mapNotNull { size ->
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(bitmap)
                drawable.setBounds(0, 0, size, size)
                drawable.draw(canvas)
                val out = ByteArrayOutputStream()
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) return@mapNotNull null
                InfoPlist.Icon(size.toLong(), size.toLong(), out.toByteArray())
            } finally {
                bitmap.recycle()
            }
        }
    } catch (e: Exception) {
        AppLog.w("CarPlayOemIcons: could not render OEM icon: ${e.message}")
        emptyList()
    }
}
