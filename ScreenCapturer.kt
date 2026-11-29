package com.tarjemli.app.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import com.tarjemli.app.util.ScreenSize
import com.tarjemli.app.util.ScreenUtils
import java.nio.ByteBuffer

/** Result of cropping the monitored region: the bitmap for OCR and a coarse luminance signature for change detection. */
class Crop(val bitmap: Bitmap, val sig: IntArray)

/**
 * Captures the screen with MediaProjection (user-approved) and exposes only a cropped region.
 * The full frame is never converted to a Bitmap: only the selected region is copied out of the image buffer.
 */
class ScreenCapturer(
    private val ctx: Context,
    private val projection: MediaProjection,
    private val onStopped: () -> Unit
) {
    private val lock = Any()
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var pinned: Image? = null
    private var released = false

    private val thread = HandlerThread("tarjemli-capture").apply { start() }
    private val handler = Handler(thread.looper)

    var size: ScreenSize = ScreenUtils.realSize(ctx)
        private set

    private val callback = object : MediaProjection.Callback() {
        override fun onStop() {
            release()
            onStopped()
        }
    }

    fun start() {
        // Android 14+: a callback must be registered before creating the virtual display.
        projection.registerCallback(callback, handler)
        val s = ScreenUtils.realSize(ctx)
        size = s
        val r = ImageReader.newInstance(s.width, s.height, PixelFormat.RGBA_8888, 3)
        reader = r
        display = projection.createVirtualDisplay(
            "tarjemli", s.width, s.height, s.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, handler
        )
    }

    /** True if the real screen size no longer matches the capture size (rotation / resolution change). */
    fun needsResize(): Boolean {
        val s = ScreenUtils.realSize(ctx)
        return s.width != size.width || s.height != size.height
    }

    /** Resizes the virtual display (the same projection token is reused). Returns true if something changed. */
    fun resize(): Boolean = synchronized(lock) {
        if (released) return false
        val s = ScreenUtils.realSize(ctx)
        if (s.width == size.width && s.height == size.height) return false
        val d = display ?: return false
        pinned?.close()
        pinned = null
        val newReader = ImageReader.newInstance(s.width, s.height, PixelFormat.RGBA_8888, 3)
        d.resize(s.width, s.height, s.densityDpi)
        d.surface = newReader.surface
        val old = reader
        reader = newReader
        old?.close()
        size = s
        true
    }

    /** Takes the newest frame, if any, and keeps it. Returns true when a newer frame arrived. */
    fun pollNewFrame(): Boolean = synchronized(lock) {
        if (released) return false
        val r = reader ?: return false
        val img = try {
            r.acquireLatestImage()
        } catch (e: Exception) {
            null
        } ?: return false
        pinned?.close()
        pinned = img
        true
    }

    fun hasFrame(): Boolean = synchronized(lock) { pinned != null }

    /**
     * Copies [region] (screen pixels) out of the newest frame. Pixels inside [mask] (our own floating window)
     * are painted black so the translation never feeds back into OCR.
     */
    fun crop(region: Rect, mask: Rect?): Crop? = synchronized(lock) {
        if (released) return null
        val img = pinned ?: return null
        val iw = img.width
        val ih = img.height
        val l = region.left.coerceIn(0, iw - 1)
        val t = region.top.coerceIn(0, ih - 1)
        val r = region.right.coerceIn(l + 1, iw)
        val b = region.bottom.coerceIn(t + 1, ih)
        val w = r - l
        val h = b - t
        if (w < 8 || h < 8) return null

        val plane = img.planes[0]
        val buf: ByteBuffer = plane.buffer
        val rowStride = plane.rowStride
        val pixStride = plane.pixelStride

        val out = ByteBuffer.allocate(w * h * 4)
        val row = ByteArray(w * 4)

        // signature grid
        val gx = SIG_X
        val gy = SIG_Y
        val sums = IntArray(gx * gy)
        val counts = IntArray(gx * gy)
        val colCell = IntArray(w) { it * gx / w }

        val maskL = mask?.let { (it.left - l).coerceIn(0, w) } ?: 0
        val maskR = mask?.let { (it.right - l).coerceIn(0, w) } ?: 0
        val maskT = mask?.let { it.top - t } ?: 0
        val maskB = mask?.let { it.bottom - t } ?: 0

        for (y in 0 until h) {
            val rowStart = (t + y) * rowStride + l * pixStride
            if (pixStride == 4) {
                buf.position(rowStart)
                buf.get(row, 0, w * 4)
            } else {
                for (x in 0 until w) {
                    buf.position(rowStart + x * pixStride)
                    buf.get(row, x * 4, 4)
                }
            }
            if (mask != null && y >= maskT && y < maskB && maskR > maskL) {
                var i = maskL * 4
                val end = maskR * 4
                while (i < end) {
                    row[i] = 0
                    row[i + 1] = 0
                    row[i + 2] = 0
                    row[i + 3] = 0xFF.toByte()
                    i += 4
                }
            }
            val rowCell = (y * gy / h) * gx
            var p = 0
            for (x in 0 until w) {
                val rr = row[p].toInt() and 0xFF
                val gg = row[p + 1].toInt() and 0xFF
                val bb = row[p + 2].toInt() and 0xFF
                val lum = (rr * 77 + gg * 151 + bb * 28) shr 8
                val c = rowCell + colCell[x]
                sums[c] += lum
                counts[c]++
                p += 4
            }
            out.put(row, 0, w * 4)
        }
        out.rewind()

        val sig = IntArray(gx * gy) { if (counts[it] > 0) sums[it] / counts[it] else 0 }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(out)
        Crop(bmp, sig)
    }

    fun release() {
        synchronized(lock) {
            if (released) return
            released = true
            try { pinned?.close() } catch (e: Exception) { /* ignore */ }
            pinned = null
            try { display?.release() } catch (e: Exception) { /* ignore */ }
            display = null
            try { reader?.close() } catch (e: Exception) { /* ignore */ }
            reader = null
            try { projection.unregisterCallback(callback) } catch (e: Exception) { /* ignore */ }
            try { projection.stop() } catch (e: Exception) { /* ignore */ }
        }
        thread.quitSafely()
    }

    companion object {
        const val SIG_X = 48
        const val SIG_Y = 24

        /** True if two signatures differ enough to mean the text in the region changed. */
        fun changed(a: IntArray, b: IntArray): Boolean {
            if (a.size != b.size) return true
            var over = 0
            for (i in a.indices) {
                val d = kotlin.math.abs(a[i] - b[i])
                if (d > 35) return true
                if (d > 10) over++
            }
            return over >= 2
        }
    }
}
