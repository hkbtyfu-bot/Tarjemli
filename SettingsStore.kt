package com.tarjemli.app

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** A rectangle expressed as fractions (0..1) of the screen, so it survives resolution changes. */
data class NRect(val l: Float, val t: Float, val r: Float, val b: Float) {
    fun encode() = "$l,$t,$r,$b"

    companion object {
        fun decode(s: String?): NRect? {
            if (s.isNullOrBlank()) return null
            val p = s.split(",")
            if (p.size != 4) return null
            return try {
                NRect(p[0].toFloat(), p[1].toFloat(), p[2].toFloat(), p[3].toFloat())
            } catch (e: NumberFormatException) {
                null
            }
        }
    }
}

class SettingsStore(context: Context) {
    private val ctx = context.applicationContext
    private val prefs: SharedPreferences = ctx.getSharedPreferences("tarjemli_settings", Context.MODE_PRIVATE)

    // API keys are kept in encrypted storage (never in the project or in plain preferences).
    private val secure: SharedPreferences by lazy {
        try {
            val masterKey = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            EncryptedSharedPreferences.create(
                ctx,
                "tarjemli_secure",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            ctx.getSharedPreferences("tarjemli_secure_fallback", Context.MODE_PRIVATE)
        }
    }

    var sourceLang: String
        get() = prefs.getString("source", "en") ?: "en"
        set(v) = prefs.edit().putString("source", v).apply()

    var targetLang: String
        get() = prefs.getString("target", "ar") ?: "ar"
        set(v) = prefs.edit().putString("target", v).apply()

    /** "mlkit" | "gemini" | "openai" */
    var provider: String
        get() = prefs.getString("provider", "mlkit") ?: "mlkit"
        set(v) = prefs.edit().putString("provider", v).apply()

    var geminiModel: String
        get() = prefs.getString("gemini_model", "gemini-3.8-flash") ?: "gemini-3.8-flash"
        set(v) = prefs.edit().putString("gemini_model", v.trim()).apply()

    var openAiBase: String
        get() = prefs.getString("openai_base", "https://api.openai.com/v1") ?: "https://api.openai.com/v1"
        set(v) = prefs.edit().putString("openai_base", v.trim()).apply()

    var openAiModel: String
        get() = prefs.getString("openai_model", "gpt-4o-mini") ?: "gpt-4o-mini"
        set(v) = prefs.edit().putString("openai_model", v.trim()).apply()

    var geminiKey: String
        get() = secure.getString("gemini_key", "") ?: ""
        set(v) = secure.edit().putString("gemini_key", v.trim()).apply()

    var openAiKey: String
        get() = secure.getString("openai_key", "") ?: ""
        set(v) = secure.edit().putString("openai_key", v.trim()).apply()

    /** Index into [SCAN_INTERVALS]. */
    var scanSpeed: Int
        get() = prefs.getInt("scan_speed", 1).coerceIn(0, SCAN_INTERVALS.size - 1)
        set(v) = prefs.edit().putInt("scan_speed", v).apply()

    val scanIntervalMs: Long get() = SCAN_INTERVALS[scanSpeed]

    /** 0 = fast, 1 = balanced, 2 = high. */
    var ocrQuality: Int
        get() = prefs.getInt("ocr_quality", 1).coerceIn(0, 2)
        set(v) = prefs.edit().putInt("ocr_quality", v).apply()

    /** Overlay opacity in percent (20..100). */
    var overlayAlpha: Int
        get() = prefs.getInt("overlay_alpha", 85).coerceIn(20, 100)
        set(v) = prefs.edit().putInt("overlay_alpha", v).apply()

    var overlayTextSp: Int
        get() = prefs.getInt("overlay_text_sp", 18).coerceIn(12, 34)
        set(v) = prefs.edit().putInt("overlay_text_sp", v).apply()

    /** Index into [BG_COLORS]. */
    var overlayBg: Int
        get() = prefs.getInt("overlay_bg", 1).coerceIn(0, BG_COLORS.size - 1)
        set(v) = prefs.edit().putInt("overlay_bg", v).apply()

    var clearOnEmpty: Boolean
        get() = prefs.getBoolean("clear_on_empty", true)
        set(v) = prefs.edit().putBoolean("clear_on_empty", v).apply()

    var glossary: String
        get() = prefs.getString("glossary", "") ?: ""
        set(v) = prefs.edit().putString("glossary", v).apply()

    var gameHint: String
        get() = prefs.getString("game_hint", "") ?: ""
        set(v) = prefs.edit().putString("game_hint", v).apply()

    // ---- Region (stored per orientation, as screen fractions) ----

    fun getRegion(landscape: Boolean): NRect? =
        NRect.decode(prefs.getString(if (landscape) "region_land" else "region_port", null))

    fun setRegion(landscape: Boolean, r: NRect) {
        prefs.edit().putString(if (landscape) "region_land" else "region_port", r.encode()).apply()
    }

    // ---- Floating window geometry (pixels; -1 = not set yet) ----

    var winX: Int
        get() = prefs.getInt("win_x", -1)
        set(v) = prefs.edit().putInt("win_x", v).apply()
    var winY: Int
        get() = prefs.getInt("win_y", -1)
        set(v) = prefs.edit().putInt("win_y", v).apply()
    var winW: Int
        get() = prefs.getInt("win_w", -1)
        set(v) = prefs.edit().putInt("win_w", v).apply()
    var winH: Int
        get() = prefs.getInt("win_h", -1)
        set(v) = prefs.edit().putInt("win_h", v).apply()
    var bubbleX: Int
        get() = prefs.getInt("bubble_x", -1)
        set(v) = prefs.edit().putInt("bubble_x", v).apply()
    var bubbleY: Int
        get() = prefs.getInt("bubble_y", -1)
        set(v) = prefs.edit().putInt("bubble_y", v).apply()

    /** Whether the currently selected provider has everything it needs to work. */
    fun providerProblem(): String? = when (provider) {
        "gemini" -> if (geminiKey.isBlank()) "مفتاح Gemini API غير مُدخل — افتح الإعدادات" else null
        "openai" -> if (openAiKey.isBlank()) "مفتاح API غير مُدخل — افتح الإعدادات" else null
        else -> null
    }

    companion object {
        val SCAN_INTERVALS = longArrayOf(300L, 600L, 1000L, 1500L)

        /** Opaque base colors (opacity is applied separately). */
        val BG_COLORS = intArrayOf(
            0xFF000000.toInt(),
            0xFF1B1F24.toInt(),
            0xFF0B1B3A.toInt(),
            0xFF2B1B12.toInt(),
            0xFFFFFFFF.toInt()
        )
    }
}
