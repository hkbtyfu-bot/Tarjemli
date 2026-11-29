package com.tarjemli.app.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Full-screen dim layer where the user draws a rectangle with a finger, then moves it (drag inside)
 * or resizes it (drag an edge or corner).
 */
class SelectionView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /** Called with `true` when the current rectangle is large enough to be confirmed. */
    var onChanged: ((Boolean) -> Unit)? = null

    private enum class Mode { NONE, DRAW, MOVE, RESIZE }

    private val density = resources.displayMetrics.density
    private val slop = 30f * density
    private val minSize = 48f * density

    private val rect = RectF()
    private var hasRect = false
    private var mode = Mode.NONE
    private var edgeL = false
    private var edgeT = false
    private var edgeR = false
    private var edgeB = false
    private var downX = 0f
    private var downY = 0f
    private val startRect = RectF()

    private val dimPaint = Paint().apply { color = 0x99000000.toInt() }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF2DD4BF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    fun setRect(r: RectF) {
        rect.set(r)
        clampToView()
        hasRect = true
        invalidate()
        notifyChanged()
    }

    /** The selected rectangle in this view's coordinates, or null if it is not valid yet. */
    fun getRect(): RectF? = if (isValid()) RectF(rect) else null

    private fun isValid() = hasRect && rect.width() >= minSize && rect.height() >= minSize

    private fun notifyChanged() {
        onChanged?.invoke(isValid())
    }

    private fun clampToView() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        rect.left = rect.left.coerceIn(0f, w)
        rect.right = rect.right.coerceIn(0f, w)
        rect.top = rect.top.coerceIn(0f, h)
        rect.bottom = rect.bottom.coerceIn(0f, h)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (!hasRect) {
            canvas.drawRect(0f, 0f, w, h, dimPaint)
            return
        }
        canvas.drawRect(0f, 0f, w, rect.top, dimPaint)
        canvas.drawRect(0f, rect.bottom, w, h, dimPaint)
        canvas.drawRect(0f, rect.top, rect.left, rect.bottom, dimPaint)
        canvas.drawRect(rect.right, rect.top, w, rect.bottom, dimPaint)
        canvas.drawRect(rect, borderPaint)

        val r = 7f * density
        val cx = (rect.left + rect.right) / 2f
        val cy = (rect.top + rect.bottom) / 2f
        for (x in floatArrayOf(rect.left, cx, rect.right)) {
            for (y in floatArrayOf(rect.top, cy, rect.bottom)) {
                if (x == cx && y == cy) continue
                canvas.drawCircle(x, y, r, handlePaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x
                downY = y
                if (hasRect && isValid()) {
                    val inV = y >= rect.top - slop && y <= rect.bottom + slop
                    val inH = x >= rect.left - slop && x <= rect.right + slop
                    edgeL = abs(x - rect.left) <= slop && inV
                    edgeR = abs(x - rect.right) <= slop && inV
                    edgeT = abs(y - rect.top) <= slop && inH
                    edgeB = abs(y - rect.bottom) <= slop && inH
                    if (edgeL && edgeR) {
                        if (abs(x - rect.left) < abs(x - rect.right)) edgeR = false else edgeL = false
                    }
                    if (edgeT && edgeB) {
                        if (abs(y - rect.top) < abs(y - rect.bottom)) edgeB = false else edgeT = false
                    }
                    if (edgeL || edgeR || edgeT || edgeB) {
                        mode = Mode.RESIZE
                        startRect.set(rect)
                        return true
                    }
                    if (rect.contains(x, y)) {
                        mode = Mode.MOVE
                        startRect.set(rect)
                        return true
                    }
                }
                mode = Mode.DRAW
                hasRect = false
                rect.set(x, y, x, y)
                notifyChanged()
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val w = width.toFloat()
                val h = height.toFloat()
                when (mode) {
                    Mode.DRAW -> {
                        hasRect = true
                        rect.set(
                            min(downX, x).coerceIn(0f, w), min(downY, y).coerceIn(0f, h),
                            max(downX, x).coerceIn(0f, w), max(downY, y).coerceIn(0f, h)
                        )
                    }

                    Mode.MOVE -> {
                        val rw = startRect.width()
                        val rh = startRect.height()
                        val nl = (startRect.left + (x - downX)).coerceIn(0f, max(0f, w - rw))
                        val nt = (startRect.top + (y - downY)).coerceIn(0f, max(0f, h - rh))
                        rect.set(nl, nt, nl + rw, nt + rh)
                    }

                    Mode.RESIZE -> {
                        val dx = x - downX
                        val dy = y - downY
                        var l = startRect.left
                        var t = startRect.top
                        var r = startRect.right
                        var b = startRect.bottom
                        if (edgeL) l = (startRect.left + dx).coerceIn(0f, startRect.right - minSize)
                        if (edgeR) r = (startRect.right + dx).coerceIn(startRect.left + minSize, w)
                        if (edgeT) t = (startRect.top + dy).coerceIn(0f, startRect.bottom - minSize)
                        if (edgeB) b = (startRect.bottom + dy).coerceIn(startRect.top + minSize, h)
                        rect.set(l, t, r, b)
                    }

                    Mode.NONE -> Unit
                }
                notifyChanged()
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (mode == Mode.DRAW && !isValid()) {
                    hasRect = false // a tap or a too-small drag: start over
                }
                mode = Mode.NONE
                notifyChanged()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
