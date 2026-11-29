package com.tarjemli.app.translate

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** Google Gemini via the public REST API. Requires internet and the user's own API key. */
class GeminiProvider(private val apiKey: String, private val model: String) : TranslationProvider {
    override val id = "gemini"
    override val online = true

    override suspend fun translate(req: TranslationRequest): String {
        if (apiKey.isBlank()) throw TranslationException("مفتاح Gemini API غير مُدخل في الإعدادات")
        if (model.isBlank()) throw TranslationException("اسم نموذج Gemini فارغ")

        val safety = JSONArray()
        for (cat in listOf("HARM_CATEGORY_HARASSMENT", "HARM_CATEGORY_HATE_SPEECH", "HARM_CATEGORY_SEXUALLY_EXPLICIT", "HARM_CATEGORY_DANGEROUS_CONTENT")) {
            safety.put(JSONObject().put("category", cat).put("threshold", "BLOCK_ONLY_HIGH"))
        }
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", Prompts.system(req)))))
            .put(
                "contents",
                JSONArray().put(
                    JSONObject().put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", Prompts.user(req))))
                )
            )
            .put("generationConfig", JSONObject().put("temperature", 0.3))
            .put("safetySettings", safety)

        val url = "https://generativelanguage.googleapis.com/v1beta/models/" +
            URLEncoder.encode(model.removePrefix("models/"), "UTF-8") + ":generateContent"
        val resp = Http.postJson(url, body.toString(), mapOf("x-goog-api-key" to apiKey))

        val json = JSONObject(resp)
        val candidates = json.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) {
            throw TranslationException("رفض المزوّد الترجمة (قد يكون المحتوى محظوراً)")
        }
        val parts = candidates.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts")
        val sb = StringBuilder()
        if (parts != null) {
            for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
        }
        val out = sb.toString().trim()
        if (out.isEmpty()) throw TranslationException("أعاد المزوّد نتيجة فارغة")
        return out
    }
}
