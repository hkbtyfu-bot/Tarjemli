package com.tarjemli.app.translate

import com.tarjemli.app.Languages
import com.tarjemli.app.SettingsStore

data class TranslationRequest(
    val text: String,
    val sourceLang: String,
    val targetLang: String,
    /** Recent (source, translation) pairs, oldest first. Used only by context-aware providers. */
    val context: List<Pair<String, String>> = emptyList(),
    /** Lines in the form "Term=Translation". */
    val glossary: String = "",
    /** Free text describing the game/story. */
    val hint: String = ""
)

class TranslationException(message: String) : Exception(message)

/** A pluggable translation engine. Add a new provider by implementing this and registering it in [Providers]. */
interface TranslationProvider {
    val id: String

    /** Whether this provider sends text over the internet. */
    val online: Boolean

    suspend fun translate(req: TranslationRequest): String

    fun close() {}
}

object Providers {
    fun create(settings: SettingsStore): TranslationProvider = when (settings.provider) {
        "gemini" -> GeminiProvider(settings.geminiKey, settings.geminiModel)
        "openai" -> OpenAiProvider(settings.openAiBase, settings.openAiKey, settings.openAiModel)
        else -> MlKitProvider()
    }
}

/** Builds the prompts shared by the LLM-based providers. */
object Prompts {
    fun system(req: TranslationRequest): String {
        val src = Languages.source(req.sourceLang).nameEn
        val tgt = Languages.target(req.targetLang).nameEn
        val sb = StringBuilder()
        sb.append("You are a professional translator specialised in video-game dialogue, subtitles and stories.\n")
        sb.append("Translate the user's text from ").append(src).append(" into ").append(tgt).append(".\n")
        sb.append("Rules:\n")
        sb.append("- Produce a natural, fluent, idiomatic translation that keeps the tone, emotion and meaning. Never translate word for word.\n")
        sb.append("- Keep character names, place names and invented terms consistent; transliterate names instead of translating them.\n")
        sb.append("- The text was captured by OCR from a screen: silently fix obvious recognition errors (broken words, wrong line breaks, stray symbols) and ignore UI noise such as isolated icons or fragments.\n")
        sb.append("- Use the previous lines only as context to resolve meaning (pronouns, gender, terms). Never translate or repeat them.\n")
        sb.append("- Keep line breaks where they separate speakers or sentences.\n")
        if (req.targetLang == "ar") {
            sb.append("- Write clear, natural Modern Standard Arabic suitable for subtitles; casual speech may be rendered in simple, natural Arabic.\n")
        }
        sb.append("- Output ONLY the translation: no quotes, notes, explanations or the source text.\n")
        if (req.glossary.isNotBlank()) {
            sb.append("\nMandatory glossary (always use these translations):\n").append(req.glossary.trim()).append('\n')
        }
        if (req.hint.isNotBlank()) {
            sb.append("\nAbout the game/story: ").append(req.hint.trim()).append('\n')
        }
        return sb.toString()
    }

    fun user(req: TranslationRequest): String {
        val sb = StringBuilder()
        if (req.context.isNotEmpty()) {
            sb.append("Previous lines (context only, do not translate):\n")
            req.context.forEachIndexed { i, (s, t) ->
                sb.append('[').append(i + 1).append("] ").append(s.replace('\n', ' ')).append(" => ").append(t.replace('\n', ' ')).append('\n')
            }
            sb.append('\n')
        }
        sb.append("Text to translate:\n<<<\n").append(req.text).append("\n>>>")
        return sb.toString()
    }
}
