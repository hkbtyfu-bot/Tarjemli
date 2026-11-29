package com.tarjemli.app

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.tarjemli.app.capture.ScreenCapturer
import com.tarjemli.app.ocr.OcrEngine
import com.tarjemli.app.overlay.RegionSelectorOverlay
import com.tarjemli.app.overlay.TranslationOverlay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground service (type mediaProjection) that owns the whole pipeline:
 * screen capture -> crop to the user's region -> change detection -> OCR -> translation -> floating window.
 * All state is confined to the main thread; heavy work runs in withContext(Default/IO) or in ML Kit.
 */
class TranslatorService : Service() {

    private var scope = newScope()
    private lateinit var settings: SettingsStore

    private var capturer: ScreenCapturer? = null
    private val ocr = OcrEngine()
    private var pipeline: TranslationPipeline? = null
    private var overlay: TranslationOverlay? = null
    private var selector: RegionSelectorOverlay? = null
    private var loopJob: Job? = null

    /** Monitored region in screen pixels for the current orientation. */
    private var region: Rect? = null
    private var paused = false
    private var selecting = false
    private var resetDetection = true
    private var hasTranslation = false
    private var stopped = false

    private fun newScope() = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action != ACTION_START && capturer == null) {
            // Not running: nothing to control. (Also covers a null intent after a process restart.)
            stopSelf()
            return START_NOT_STICKY
        }
        when (action) {
            ACTION_START -> handleStart(intent!!)
            ACTION_STOP -> shutdown()
            ACTION_TOGGLE_PAUSE -> togglePause()
            ACTION_SELECT_REGION -> openSelector()
            ACTION_TOGGLE_OVERLAY -> overlay?.toggleMinimized()
            ACTION_RELOAD -> reload()
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        syncScreen()
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ start / stop

    private fun handleStart(intent: Intent) {
        if (stopped) {
            scope = newScope()
            stopped = false
        }
        if (capturer != null) {
            if (intent.getBooleanExtra(EXTRA_SELECT, false)) openSelector()
            return
        }

        startInForeground()

        val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        if (code != Activity.RESULT_OK || data == null) {
            failStart("لم تتم الموافقة على التقاط الشاشة")
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            failStart("صلاحية العرض فوق التطبيقات الأخرى غير ممنوحة")
            return
        }

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = try {
            mpm.getMediaProjection(code, data)
        } catch (e: Exception) {
            null
        }
        if (projection == null) {
            failStart("تعذّر الحصول على إذن التقاط الشاشة")
            return
        }

        val cap = ScreenCapturer(this, projection) { scope.launch { shutdown() } }
        try {
            cap.start()
        } catch (e: Exception) {
            cap.release()
            failStart("تعذّر بدء التقاط الشاشة")
            return
        }
        capturer = cap

        paused = false
        selecting = false
        hasTranslation = false
        resetDetection = true
        pipeline = TranslationPipeline(this, scope, pipelineCallbacks)
        selector = RegionSelectorOverlay(this)
        overlay = TranslationOverlay(this, settings, overlayListener).also { it.show() }
        region = loadRegion()

        AppState.update { UiState(running = true, paused = false, hasRegion = region != null, status = "يعمل") }

        val problem = settings.providerProblem()
        when {
            problem != null -> overlay?.setPlaceholder(problem)
            region == null -> overlay?.setPlaceholder("حدّد منطقة الترجمة بزر ⛶")
            else -> overlay?.setPlaceholder("بانتظار نص داخل المنطقة المحددة…")
        }
        overlay?.setStatus("ترجملي")

        loopJob = scope.launch { runLoop() }
        if (region == null || intent.getBooleanExtra(EXTRA_SELECT, false)) openSelector()
    }

    private fun failStart(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        AppState.update { UiState(status = message) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun shutdown() {
        if (stopped) return
        stopped = true
        loopJob?.cancel()
        loopJob = null
        selector?.hide()
        selector = null
        selecting = false
        overlay?.hide()
        overlay = null
        pipeline?.close()
        pipeline = null
        capturer?.release()
        capturer = null
        ocr.close()
        region = null
        AppState.update { UiState() }
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ------------------------------------------------------------------ control

    private fun togglePause() {
        paused = !paused
        overlay?.setPaused(paused)
        overlay?.setStatus(if (paused) "متوقفة مؤقتاً" else "ترجملي")
        if (!paused) resetDetection = true
        AppState.update { it.copy(paused = paused) }
        notifyUpdate()
    }

    private fun reload() {
        pipeline?.reload()
        overlay?.applyStyle()
        resetDetection = true
        val problem = settings.providerProblem()
        if (problem != null) overlay?.setPlaceholder(problem)
    }

    private fun openSelector() {
        val sel = selector ?: return
        if (sel.isShowing || capturer == null) return
        selecting = true
        overlay?.setSuspended(true)
        sel.show(region) { rect -> scope.launch { onSelectorDone(rect) } }
    }

    private suspend fun onSelectorDone(rect: Rect?) {
        // Give the system a moment to remove the dim layer before we look at the screen again.
        delay(350)
        overlay?.setSuspended(false)
        val cap = capturer
        if (cap != null && rect != null) {
            val s = cap.size
            val r = Rect(
                rect.left.coerceIn(0, s.width - 1), rect.top.coerceIn(0, s.height - 1),
                rect.right.coerceIn(1, s.width), rect.bottom.coerceIn(1, s.height)
            )
            if (r.width() >= 8 && r.height() >= 8) {
                region = r
                saveRegion(r)
                resetDetection = true
                pipeline?.forgetCurrent()
                hasTranslation = false
                AppState.update { it.copy(hasRegion = true) }
                overlay?.setPlaceholder("بانتظار نص داخل المنطقة المحددة…")
                overlay?.setStatus("ترجملي")
            }
        }
        selecting = false
    }

    private fun loadRegion(): Rect? {
        val s = capturer?.size ?: return null
        val n = settings.getRegion(s.landscape) ?: settings.getRegion(!s.landscape) ?: return null
        val l = (n.l * s.width).toInt().coerceIn(0, s.width - 1)
        val t = (n.t * s.height).toInt().coerceIn(0, s.height - 1)
        val r = (n.r * s.width).toInt().coerceIn(l + 1, s.width)
        val b = (n.b * s.height).toInt().coerceIn(t + 1, s.height)
        return if (r - l >= 8 && b - t >= 8) Rect(l, t, r, b) else null
    }

    private fun saveRegion(r: Rect) {
        val s = capturer?.size ?: return
        settings.setRegion(
            s.landscape,
            NRect(r.left.toFloat() / s.width, r.top.toFloat() / s.height, r.right.toFloat() / s.width, r.bottom.toFloat() / s.height)
        )
    }

    /** Handles rotation / resolution changes: resizes the capture and restores the region for the new orientation. */
    private fun syncScreen() {
        val cap = capturer ?: return
        if (cap.needsResize()) {
            if (selector?.isShowing == true) {
                selector?.hide()
                selecting = false
                overlay?.setSuspended(false)
            }
            if (cap.resize()) {
                region = loadRegion()
                resetDetection = true
                pipeline?.forgetCurrent()
                AppState.update { it.copy(hasRegion = region != null) }
            }
        }
        overlay?.onScreenChanged()
    }

    // ------------------------------------------------------------------ main loop

    private suspend fun runLoop() {
        var prevSig: IntArray? = null
        var lastOcrSig: IntArray? = null
        var pending = 0

        while (true) {
            delay(settings.scanIntervalMs)
            syncScreen()
            val cap = capturer ?: return

            // Always drain frames, even while paused/selecting, so the newest frame is the one we hold.
            val newFrame = cap.pollNewFrame()

            val reg = region
            if (paused || selecting || reg == null) continue

            if (resetDetection) {
                resetDetection = false
                prevSig = null
                lastOcrSig = null
                pending = 0
            }
            // Nothing changed on screen since the last time we looked: skip all work.
            if (!newFrame && pending == 0 && lastOcrSig != null) continue

            val mask = overlay?.screenRect()
            val crop = withContext(Dispatchers.Default) { cap.crop(reg, mask) } ?: continue

            val sig = crop.sig
            val last = lastOcrSig
            if (last != null && !ScreenCapturer.changed(sig, last)) {
                pending = 0
                prevSig = sig
                crop.bitmap.recycle()
                continue
            }

            // Text on screen differs from what was last read. Wait until it stops changing
            // (typewriter effects, fades), but never wait forever on animated backgrounds.
            val prev = prevSig
            prevSig = sig
            val stable = prev != null && !ScreenCapturer.changed(sig, prev)
            if (!stable && pending < MAX_PENDING) {
                pending++
                crop.bitmap.recycle()
                continue
            }
            pending = 0
            lastOcrSig = sig

            val script = Languages.source(settings.sourceLang).script
            val text: String? = try {
                ocr.recognize(crop.bitmap, script, settings.ocrQuality)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastOcrSig = null
                overlay?.setStatus("تعذّر قراءة النص")
                null
            } finally {
                crop.bitmap.recycle()
            }
            if (text != null) pipeline?.onOcrText(text)
        }
    }

    // ------------------------------------------------------------------ callbacks

    private val pipelineCallbacks = object : TranslationPipeline.Callbacks {
        override fun onTranslating() {
            overlay?.setStatus("جارٍ الترجمة…")
        }

        override fun onResult(source: String, translation: String, fromCache: Boolean) {
            hasTranslation = true
            overlay?.setText(translation)
            overlay?.setStatus(if (fromCache) "ترجملي • من الذاكرة" else "ترجملي")
        }

        override fun onError(message: String) {
            overlay?.setStatus("⚠ $message")
            if (!hasTranslation) overlay?.setPlaceholder(message)
        }

        override fun onCleared() {
            hasTranslation = false
            overlay?.setPlaceholder("بانتظار نص جديد…")
            overlay?.setStatus("ترجملي")
        }

        override fun onRetry(delayMs: Long) {
            scope.launch {
                delay(delayMs)
                resetDetection = true
            }
        }
    }

    private val overlayListener = object : TranslationOverlay.Listener {
        override fun onTogglePause() = togglePause()
        override fun onSelectRegion() = openSelector()
        override fun onClose() = shutdown()
    }

    // ------------------------------------------------------------------ notification

    private fun startInForeground() {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun notifyUpdate() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        fun act(action: String, code: Int): PendingIntent =
            PendingIntent.getService(this, code, Intent(this, TranslatorService::class.java).setAction(action), flags)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_translate)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, getString(if (paused) R.string.notif_resume else R.string.notif_pause), act(ACTION_TOGGLE_PAUSE, 1))
            .addAction(0, getString(R.string.notif_region), act(ACTION_SELECT_REGION, 2))
            .addAction(0, getString(R.string.notif_toggle), act(ACTION_TOGGLE_OVERLAY, 3))
            .addAction(0, getString(R.string.notif_stop), act(ACTION_STOP, 4))
            .build()
    }

    companion object {
        const val ACTION_START = "com.tarjemli.app.START"
        const val ACTION_STOP = "com.tarjemli.app.STOP"
        const val ACTION_TOGGLE_PAUSE = "com.tarjemli.app.TOGGLE_PAUSE"
        const val ACTION_SELECT_REGION = "com.tarjemli.app.SELECT_REGION"
        const val ACTION_TOGGLE_OVERLAY = "com.tarjemli.app.TOGGLE_OVERLAY"
        const val ACTION_RELOAD = "com.tarjemli.app.RELOAD"

        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_RESULT_DATA = "result_data"
        private const val EXTRA_SELECT = "select_region"

        private const val CHANNEL_ID = "tarjemli_service"
        private const val NOTIF_ID = 1001
        private const val MAX_PENDING = 4

        /** Starts capture with the MediaProjection permission result the user just granted. */
        fun start(ctx: Context, resultCode: Int, data: Intent, selectRegion: Boolean) {
            val i = Intent(ctx, TranslatorService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
                .putExtra(EXTRA_SELECT, selectRegion)
            ContextCompat.startForegroundService(ctx, i)
        }

        /** Sends a control action to the running service. */
        fun send(ctx: Context, action: String) {
            ctx.startService(Intent(ctx, TranslatorService::class.java).setAction(action))
        }
    }
}
