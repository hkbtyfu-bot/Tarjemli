package com.tarjemli.app

import android.content.Context
import android.util.LruCache
import com.tarjemli.app.translate.Providers
import com.tarjemli.app.translate.TranslationException
import com.tarjemli.app.translate.TranslationProvider
import com.tarjemli.app.translate.TranslationRequest
import com.tarjemli.app.util.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Receives OCR text, removes duplicates, translates (cache first), keeps dialogue context and makes sure
 * only the newest request can ever reach the screen (older in-flight requests are cancelled).
 * Must be used from the main thread.
 */
class TranslationPipeline(
    ctx: Context,
    private val scope: CoroutineScope,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun onTranslating()
        fun onResult(source: String, translation: String, fromCache: Boolean)
        fun onError(message: String)
        fun onCleared()

        /** Ask the capture loop to look at the region again after [delayMs] (used to retry after errors). */
        fun onRetry(delayMs: Long)
    }

    private val appCtx = ctx.applicationContext
    private val db = Db.get(appCtx)
    private val settings = SettingsStore(appCtx)
    private var provider: TranslationProvider = Providers.create(settings)

    private val memCache = LruCache<String, String>(300)
    private val context = ArrayDeque<Pair<String, String>>()
    private var job: Job? = null
    private var lastKey = ""
    private var emptyStreak = 0
    private var errorStreak = 0

    /** Re-reads settings (provider, languages...) and forces the current text to be translated again. */
    fun reload() {
        job?.cancel()
        provider.close()
        provider = Providers.create(settings)
        lastKey = ""
        emptyStreak = 0
        errorStreak = 0
        context.clear()
    }

    /** Forget what is currently displayed (e.g. region changed) so the next text is always treated as new. */
    fun forgetCurrent() {
        job?.cancel()
        lastKey = ""
        emptyStreak = 0
    }

    fun onOcrText(raw: String) {
        val clean = Text.clean(raw)
        if (!Text.meaningful(clean)) {
            emptyStreak++
            if (emptyStreak >= 2 && lastKey.isNotEmpty() && settings.clearOnEmpty) {
                job?.cancel()
                lastKey = ""
                callbacks.onCleared()
            }
            return
        }
        emptyStreak = 0
        val key = Text.key(clean)
        if (Text.isSame(key, lastKey)) return // same text as what is already shown (or being translated)
        lastKey = key
        translate(clean)
    }

    private fun translate(text: String) {
        job?.cancel()
        val src = settings.sourceLang
        val tgt = settings.targetLang
        val providerNow = provider
        val cacheKey = Db.cacheKey(providerNow.id, src, tgt, text)

        job = scope.launch {
            // 1) cache
            val cached = memCache.get(cacheKey) ?: withContext(Dispatchers.IO) { db.getCached(cacheKey) }
            if (cached != null) {
                memCache.put(cacheKey, cached)
                remember(text, cached)
                errorStreak = 0
                callbacks.onResult(text, cached, true)
                return@launch
            }

            // 2) translate (the previous translation stays visible while waiting)
            callbacks.onTranslating()
            try {
                val result = providerNow.translate(
                    TranslationRequest(
                        text = text,
                        sourceLang = src,
                        targetLang = tgt,
                        context = context.toList(),
                        glossary = settings.glossary,
                        hint = settings.gameHint
                    )
                ).trim()
                if (result.isEmpty()) throw TranslationException("أعاد المزوّد نتيجة فارغة")

                memCache.put(cacheKey, result)
                withContext(Dispatchers.IO) {
                    db.putCached(cacheKey, result)
                    db.addHistory(text, result, providerNow.id)
                }
                remember(text, result)
                errorStreak = 0
                callbacks.onResult(text, result, false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: TranslationException) {
                fail(e.message ?: "خطأ في الترجمة")
            } catch (e: Exception) {
                fail("خطأ غير متوقع في الترجمة")
            }
        }
    }

    private fun fail(message: String) {
        lastKey = "" // allow the same text to be tried again
        errorStreak++
        callbacks.onError(message)
        if (errorStreak <= 3) callbacks.onRetry(3000L * errorStreak)
    }

    private fun remember(src: String, translation: String) {
        context.addLast(src to translation)
        while (context.size > 6) context.removeFirst()
    }

    fun close() {
        job?.cancel()
        provider.close()
    }
}
