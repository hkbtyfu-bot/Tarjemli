package com.tarjemli.app.translate

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal object Http {

    suspend fun postJson(url: String, body: String, headers: Map<String, String>): String =
        withContext(Dispatchers.IO) {
            val conn = try {
                URL(url).openConnection() as HttpURLConnection
            } catch (e: Exception) {
                throw TranslationException("عنوان الخادم غير صالح")
            }
            try {
                conn.requestMethod = "POST"
                conn.connectTimeout = 8000
                conn.readTimeout = 30000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                if (code !in 200..299) throw TranslationException(describe(code, text))
                text
            } catch (e: IOException) {
                throw TranslationException("تعذّر الاتصال بالمزوّد — تحقق من الإنترنت")
            } finally {
                conn.disconnect()
            }
        }

    private fun describe(code: Int, body: String): String {
        val detail = try {
            JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
        } catch (e: Exception) {
            ""
        }.take(160)
        val base = when (code) {
            400 -> "طلب غير صالح (تحقق من اسم النموذج)"
            401, 403 -> "المفتاح غير صالح أو لا يملك صلاحية"
            404 -> "النموذج أو العنوان غير موجود"
            429 -> "تجاوزت حد الاستخدام أو الحصة"
            in 500..599 -> "خطأ مؤقت في خادم المزوّد"
            else -> "خطأ HTTP $code"
        }
        return if (detail.isNotEmpty()) "$base: $detail" else base
    }
}
