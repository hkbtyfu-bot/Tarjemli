package com.tarjemli.app.util

object Text {

    /** Collapses whitespace but keeps line breaks between non-empty lines. */
    fun clean(s: String): String =
        s.lines()
            .map { it.replace(Regex("[ \\t\\u00A0]+"), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")

    /** A text is worth translating if it has at least two letters/digits (or one CJK character). */
    fun meaningful(s: String): Boolean {
        var count = 0
        for (ch in s) {
            if (ch.isLetterOrDigit()) {
                if (isCjk(ch)) return true
                count++
                if (count >= 2) return true
            }
        }
        return false
    }

    private fun isCjk(ch: Char): Boolean {
        val b = Character.UnicodeBlock.of(ch)
        return b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
            b == Character.UnicodeBlock.HIRAGANA ||
            b == Character.UnicodeBlock.KATAKANA ||
            b == Character.UnicodeBlock.HANGUL_SYLLABLES
    }

    /** Normalised comparison key: lower-case letters and digits only. */
    fun key(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) if (ch.isLetterOrDigit()) sb.append(ch.lowercaseChar())
        return sb.toString()
    }

    /** True when two keys are the same text (allowing tiny OCR jitter on longer texts). */
    fun isSame(a: String, b: String): Boolean {
        if (a == b) return true
        if (a.isEmpty() || b.isEmpty()) return false
        if (minOf(a.length, b.length) < 20) return false
        return similarity(a, b) >= 0.93
    }

    fun similarity(a0: String, b0: String): Double {
        val a = if (a0.length > 1500) a0.substring(0, 1500) else a0
        val b = if (b0.length > 1500) b0.substring(0, 1500) else b0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val maxLen = maxOf(a.length, b.length)
        if (kotlin.math.abs(a.length - b.length).toDouble() / maxLen > 0.2) return 0.0
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return 1.0 - prev[b.length].toDouble() / maxLen
    }

    /** Splits text into chunks no longer than [maxLen], preferring sentence/line boundaries. */
    fun split(text: String, maxLen: Int): List<String> {
        if (text.length <= maxLen) return listOf(text)
        val parts = text.split(Regex("(?<=[.!?。！？…])\\s+|\\n+")).filter { it.isNotBlank() }
        val out = ArrayList<String>()
        val sb = StringBuilder()
        for (p in parts) {
            if (sb.isNotEmpty() && sb.length + p.length + 1 > maxLen) {
                out.add(sb.toString())
                sb.setLength(0)
            }
            if (p.length > maxLen) {
                var i = 0
                while (i < p.length) {
                    out.add(p.substring(i, minOf(p.length, i + maxLen)))
                    i += maxLen
                }
            } else {
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(p)
            }
        }
        if (sb.isNotEmpty()) out.add(sb.toString())
        return out
    }
}
