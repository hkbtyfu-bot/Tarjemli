package com.tarjemli.app.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import com.tarjemli.app.R

/** Shows the transparent full-screen layer used to pick the translation region. */
class RegionSelectorOverlay(private val ctx: Context) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var root: View? = null

    val isShowing: Boolean get() = root != null

    /**
     * @param initial previous region in screen pixels, pre-drawn so the user can adjust it.
     * @param onDone called with the chosen region in screen pixels, or null if cancelled.
     */
    fun show(initial: Rect?, onDone: (Rect?) -> Unit) {
        if (root != null) return
        val themed = ContextThemeWrapper(ctx, R.style.Theme_Tarjemli)
        val view = LayoutInflater.from(themed).inflate(R.layout.view_region_selector, null)
        val sel = view.findViewById<SelectionView>(R.id.selectionView)
        val confirm = view.findViewById<View>(R.id.btnConfirm)
        val cancel = view.findViewById<View>(R.id.btnCancel)

        sel.onChanged = { valid -> confirm.isEnabled = valid }

        confirm.setOnClickListener {
            val r = sel.getRect()
            val loc = IntArray(2)
            sel.getLocationOnScreen(loc)
            hide()
            if (r == null) {
                onDone(null)
            } else {
                onDone(
                    Rect(
                        loc[0] + r.left.toInt(), loc[1] + r.top.toInt(),
                        loc[0] + r.right.toInt(), loc[1] + r.bottom.toInt()
                    )
                )
            }
        }
        cancel.setOnClickListener {
            hide()
            onDone(null)
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.LEFT
        if (Build.VERSION.SDK_INT >= 30) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        wm.addView(view, lp)
        root = view

        if (initial != null) {
            view.post {
                val loc = IntArray(2)
                sel.getLocationOnScreen(loc)
                sel.setRect(
                    RectF(
                        (initial.left - loc[0]).toFloat(), (initial.top - loc[1]).toFloat(),
                        (initial.right - loc[0]).toFloat(), (initial.bottom - loc[1]).toFloat()
                    )
                )
            }
        }
    }

    fun hide() {
        val v = root ?: return
        root = null
        try {
            wm.removeView(v)
        } catch (e: Exception) {
            // already removed
        }
    }
}
