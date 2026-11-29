package com.tarjemli.app.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.tarjemli.app.R
import com.tarjemli.app.SettingsStore
import com.tarjemli.app.util.ScreenUtils
import kotlin.math.abs

/**
 * The floating translation window (draggable, resizable, collapsible to a small bubble) shown over
 * games and apps. It never takes keyboard focus, and touches outside it pass through to the app below.
 */
class TranslationOverlay(
    private val ctx: Context,
    private val settings: SettingsStore,
    private val listener: Listener
) {
    interface Listener {
        fun onTogglePause()
        fun onSelectRegion()
        fun onClose()
    }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val themed = ContextThemeWrapper(ctx, R.style.Theme_Tarjemli)

    private var window: View? = null
    private var windowLp: WindowManager.LayoutParams? = null
    private var windowAttached = false
    private var bubble: View? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private var bubbleAttached = false

    private var shown = false
    private var suspended = false
    private var paused = false
    var minimized = false
        private set

    private var tvStatus: TextView? = null
    private var tvTranslation: TextView? = null
    private var scroll: ScrollView? = null
    private var btnPause: ImageView? = null
    private var icons: List<ImageView> = emptyList()

    private fun dp(v: Float) = ScreenUtils.dp(ctx, v)

    private val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

    fun show() {
        if (shown) return
        shown = true
        val s = ScreenUtils.realSize(ctx)

        // ---- main window ----
        val v = LayoutInflater.from(themed).inflate(R.layout.view_translation_overlay, null)
        window = v
        tvStatus = v.findViewById(R.id.tvStatus)
        tvTranslation = v.findViewById(R.id.tvTranslation)
        scroll = v.findViewById(R.id.scroll)
        btnPause = v.findViewById(R.id.btnPause)
        val btnSelect = v.findViewById<ImageView>(R.id.btnSelect)
        val btnMin = v.findViewById<ImageView>(R.id.btnMinimize)
        val btnClose = v.findViewById<ImageView>(R.id.btnClose)
        icons = listOfNotNull(btnPause, btnSelect, btnMin, btnClose, v.findViewById<ImageView>(R.id.resizeHandle))

        val w0 = if (settings.winW > 0) settings.winW else minOf((s.width * 0.9f).toInt(), dp(520f))
        val h0 = if (settings.winH > 0) settings.winH else dp(170f)
        val x0 = if (settings.winX >= 0) settings.winX else (s.width - w0) / 2
        val y0 = if (settings.winY >= 0) settings.winY else dp(72f)
        val lp = WindowManager.LayoutParams(w0, h0, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT)
        lp.gravity = Gravity.TOP or Gravity.LEFT
        lp.x = x0
        lp.y = y0
        windowLp = lp
        clampWindow()

        btnPause?.setOnClickListener { listener.onTogglePause() }
        btnSelect.setOnClickListener { listener.onSelectRegion() }
        btnMin.setOnClickListener { setMinimized(true) }
        btnClose.setOnClickListener { listener.onClose() }
        setupDrag(v.findViewById(R.id.header))
        setupResize(v.findViewById(R.id.resizeHandle))

        // ---- bubble ----
        val b = LayoutInflater.from(themed).inflate(R.layout.view_bubble, null)
        bubble = b
        val size = dp(52f)
        val bx = if (settings.bubbleX >= 0) settings.bubbleX else s.width - size - dp(8f)
        val by = if (settings.bubbleY >= 0) settings.bubbleY else dp(200f)
        val blp = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT)
        blp.gravity = Gravity.TOP or Gravity.LEFT
        blp.x = bx
        blp.y = by
        bubbleLp = blp
        clampBubble()
        setupBubbleTouch(b)

        applyStyle()
        setPaused(paused)
        attachActive()
    }

    fun hide() {
        detachWindow()
        detachBubble()
        shown = false
        window = null
        bubble = null
    }

    // ------------------------------------------------------------------ content

    fun setText(text: String) {
        val tv = tvTranslation ?: return
        tv.alpha = 1f
        tv.text = text
        scroll?.scrollTo(0, 0)
    }

    /** Shows a dimmed hint (instructions / waiting state) instead of a translation. */
    fun setPlaceholder(text: String) {
        val tv = tvTranslation ?: return
        tv.alpha = 0.6f
        tv.text = text
    }

    fun setStatus(text: String) {
        tvStatus?.text = text
    }

    fun setPaused(p: Boolean) {
        paused = p
        btnPause?.setImageResource(if (p) R.drawable.ic_play else R.drawable.ic_pause)
    }

    /** Re-reads opacity, colours, font size and text direction from settings. */
    fun applyStyle() {
        val v = window ?: return
        val base = SettingsStore.BG_COLORS[settings.overlayBg]
        val alpha = (settings.overlayAlpha * 255 / 100).coerceIn(0, 255)
        val bg = GradientDrawable().apply {
            setColor(ColorUtils.setAlphaComponent(base, alpha))
            cornerRadius = dp(14f).toFloat()
        }
        v.background = bg
        val textColor = if (ColorUtils.calculateLuminance(base) > 0.5) Color.BLACK else Color.WHITE
        val ar = settings.targetLang == "ar"
        tvTranslation?.apply {
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, settings.overlayTextSp.toFloat())
            textDirection = if (ar) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_FIRST_STRONG
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        }
        tvStatus?.setTextColor(ColorUtils.setAlphaComponent(textColor, 190))
        icons.forEach { it.setColorFilter(textColor) }
        v.layoutDirection = if (ar) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
    }

    // ------------------------------------------------------------------ visibility

    fun setMinimized(m: Boolean) {
        minimized = m
        if (shown) attachActive()
    }

    fun toggleMinimized() = setMinimized(!minimized)

    /** Temporarily hides everything (used while the region selector is on screen). */
    fun setSuspended(s: Boolean) {
        suspended = s
        if (!shown) return
        if (s) {
            detachWindow()
            detachBubble()
        } else {
            attachActive()
        }
    }

    private fun attachActive() {
        if (suspended) return
        if (minimized) {
            detachWindow()
            attachBubble()
        } else {
            detachBubble()
            attachWindow()
        }
    }

    /** Screen rectangle currently covered by our own window, or null if nothing is visible. */
    fun screenRect(): Rect? {
        if (!shown || suspended) return null
        return if (minimized) {
            val lp = bubbleLp ?: return null
            if (!bubbleAttached) null else Rect(lp.x, lp.y, lp.x + lp.width, lp.y + lp.height)
        } else {
            val lp = windowLp ?: return null
            if (!windowAttached) null else Rect(lp.x, lp.y, lp.x + lp.width, lp.y + lp.height)
        }
    }

    /** Keep the windows on screen after rotation / resolution changes. */
    fun onScreenChanged() {
        if (!shown) return
        clampWindow()
        clampBubble()
        windowLp?.let { if (windowAttached) safeUpdate(window, it) }
        bubbleLp?.let { if (bubbleAttached) safeUpdate(bubble, it) }
    }

    // ------------------------------------------------------------------ attach helpers

    private fun attachWindow() {
        val v = window ?: return
        val lp = windowLp ?: return
        if (windowAttached) return
        try {
            wm.addView(v, lp)
            windowAttached = true
        } catch (e: Exception) {
            // overlay permission revoked; the service will stop on the next check
        }
    }

    private fun detachWindow() {
        if (!windowAttached) return
        windowAttached = false
        try {
            wm.removeView(window)
        } catch (e: Exception) {
            // already gone
        }
    }

    private fun attachBubble() {
        val v = bubble ?: return
        val lp = bubbleLp ?: return
        if (bubbleAttached) return
        try {
            wm.addView(v, lp)
            bubbleAttached = true
        } catch (e: Exception) {
            // ignore
        }
    }

    private fun detachBubble() {
        if (!bubbleAttached) return
        bubbleAttached = false
        try {
            wm.removeView(bubble)
        } catch (e: Exception) {
            // already gone
        }
    }

    private fun safeUpdate(v: View?, lp: WindowManager.LayoutParams) {
        if (v == null) return
        try {
            wm.updateViewLayout(v, lp)
        } catch (e: Exception) {
            // ignore
        }
    }

    // ------------------------------------------------------------------ geometry

    private fun clampWindow() {
        val lp = windowLp ?: return
        val s = ScreenUtils.realSize(ctx)
        lp.width = lp.width.coerceIn(minOf(dp(180f), s.width), s.width)
        lp.height = lp.height.coerceIn(minOf(dp(90f), s.height), s.height)
        lp.x = lp.x.coerceIn(0, maxOf(0, s.width - lp.width))
        lp.y = lp.y.coerceIn(0, maxOf(0, s.height - lp.height))
    }

    private fun clampBubble() {
        val lp = bubbleLp ?: return
        val s = ScreenUtils.realSize(ctx)
        lp.x = lp.x.coerceIn(0, maxOf(0, s.width - lp.width))
        lp.y = lp.y.coerceIn(0, maxOf(0, s.height - lp.height))
    }

    private fun saveWindow() {
        val lp = windowLp ?: return
        settings.winX = lp.x
        settings.winY = lp.y
        settings.winW = lp.width
        settings.winH = lp.height
    }

    // ------------------------------------------------------------------ touch handling

    private fun setupDrag(header: View) {
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        header.setOnTouchListener { _, ev ->
            val lp = windowLp ?: return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x
                    startY = lp.y
                    touchX = ev.rawX
                    touchY = ev.rawY
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    lp.x = startX + (ev.rawX - touchX).toInt()
                    lp.y = startY + (ev.rawY - touchY).toInt()
                    clampWindow()
                    safeUpdate(window, lp)
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    saveWindow()
                    true
                }

                else -> false
            }
        }
    }

    private fun setupResize(handle: View) {
        var startW = 0
        var startH = 0
        var touchX = 0f
        var touchY = 0f
        handle.setOnTouchListener { _, ev ->
            val lp = windowLp ?: return@setOnTouchListener false
            val s = ScreenUtils.realSize(ctx)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startW = lp.width
                    startH = lp.height
                    touchX = ev.rawX
                    touchY = ev.rawY
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    lp.width = (startW + (ev.rawX - touchX).toInt()).coerceIn(minOf(dp(180f), s.width), maxOf(dp(180f), s.width - lp.x))
                    lp.height = (startH + (ev.rawY - touchY).toInt()).coerceIn(minOf(dp(90f), s.height), maxOf(dp(90f), s.height - lp.y))
                    safeUpdate(window, lp)
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    saveWindow()
                    true
                }

                else -> false
            }
        }
    }

    private fun setupBubbleTouch(b: View) {
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var dragged = false
        b.setOnTouchListener { _, ev ->
            val lp = bubbleLp ?: return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x
                    startY = lp.y
                    touchX = ev.rawX
                    touchY = ev.rawY
                    dragged = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - touchX
                    val dy = ev.rawY - touchY
                    if (dragged || abs(dx) > dp(8f) || abs(dy) > dp(8f)) {
                        dragged = true
                        lp.x = startX + dx.toInt()
                        lp.y = startY + dy.toInt()
                        clampBubble()
                        safeUpdate(bubble, lp)
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (dragged) {
                        settings.bubbleX = lp.x
                        settings.bubbleY = lp.y
                    } else {
                        setMinimized(false)
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
    }
}
