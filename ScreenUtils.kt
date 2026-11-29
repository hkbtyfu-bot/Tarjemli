package com.tarjemli.app.util

import android.content.Context
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display

data class ScreenSize(val width: Int, val height: Int, val densityDpi: Int) {
    val landscape: Boolean get() = width > height
}

object ScreenUtils {
    /** Real size of the default display in pixels (including system bars), rotation-aware. */
    @Suppress("DEPRECATION")
    fun realSize(ctx: Context): ScreenSize {
        val dm = ctx.applicationContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val display = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val metrics = DisplayMetrics()
        display.getRealMetrics(metrics)
        return ScreenSize(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
    }

    fun dp(ctx: Context, value: Float): Int =
        (value * ctx.resources.displayMetrics.density + 0.5f).toInt()
}
