package com.tarjemli.app.translate

import org.json.JSONArray
import org.json.JSONObject

/** Any OpenAI-compatible Chat Completions endpoint (OpenAI, OpenRouter, Groq, local servers...). */
class OpenAiProvider(
    private val baseUrl: String,
    private val apiKey: String,
    private val model: String
) : TranslationProvider {
    override val id = "openai"
    override val online = true

    override suspend fun translate(req: TranslationRequest): String {
        if (apiKey.isBlank()) throw TranslationException("مفتاح API غير مُدخل في الإعدادات")
        if (model.isBlank()) throw TranslationException("اسم النموذج فارغ")
        if (baseUrl.isBlank()) throw TranslationException("عنوان الخادم فارغ")

        val body = JSONObject()
            .put("model", model)
            .put("temperature", 0.3)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", Prompts.system(req)))
                    .put(JSONObject().put("role", "user").put("content", Prompts.user(req)))
            )

        val url = baseUrl.trim().trimEnd('/') + "/chat/completions"
        val resp = Http.postJson(url, body.toString(), mapOf("Authorization" to "Bearer $apiKey"))

        val choices = JSONObject(resp).optJSONArray("choices")
        val out = choices?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty().trim()
        if (out.isEmpty()) throw TranslationException("أعاد المزوّد نتيجة فارغة")
        return out
    }
}
