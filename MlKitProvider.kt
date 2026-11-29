package com.tarjemli.app.translate

import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.tarjemli.app.util.Text
import kotlinx.coroutines.tasks.await

/**
 * Google ML Kit on-device translation. Free, no API key. The language model (~30 MB per language)
 * is downloaded once (internet needed the first time only), then it works offline.
 * Quality is lower than the LLM providers and it ignores context/glossary.
 */
class MlKitProvider : TranslationProvider {
    override val id = "mlkit"
    override val online = false

    private val translators = HashMap<String, Translator>()
    private val langId by lazy {
        LanguageIdentification.getClient(LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.4f).build())
    }

    override suspend fun translate(req: TranslationRequest): String {
        var src = req.sourceLang
        if (src == "auto") {
            val tag = try {
                langId.identifyLanguage(req.text).await()
            } catch (e: Exception) {
                "und"
            }
            src = if (tag == "und") "en" else tag
        }
        val s = TranslateLanguage.fromLanguageTag(src)
            ?: throw TranslationException("اللغة المصدر غير مدعومة في الترجمة على الجهاز")
        val t = TranslateLanguage.fromLanguageTag(req.targetLang)
            ?: throw TranslationException("اللغة الهدف غير مدعومة في الترجمة على الجهاز")
        if (s == t) return req.text

        val translator = translators.getOrPut("$s>$t") {
            Translation.getClient(
                TranslatorOptions.Builder().setSourceLanguage(s).setTargetLanguage(t).build()
            )
        }
        try {
            translator.downloadModelIfNeeded().await()
        } catch (e: Exception) {
            throw TranslationException("تعذّر تنزيل نموذج الترجمة — اتصل بالإنترنت لمرة واحدة")
        }
        return try {
            val parts = ArrayList<String>()
            for (chunk in Text.split(req.text, 600)) parts.add(translator.translate(chunk).await())
            parts.joinToString("\n")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw TranslationException("فشلت الترجمة على الجهاز")
        }
    }

    override fun close() {
        translators.values.forEach { it.close() }
        translators.clear()
        try {
            langId.close()
        } catch (e: Exception) {
            // ignore
        }
    }
}
