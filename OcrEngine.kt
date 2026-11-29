package com.tarjemli.app.ocr

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tarjemli.app.OcrScript
import kotlinx.coroutines.tasks.await

/** On-device OCR (ML Kit, bundled models, works offline). Only ever receives the cropped region. */
class OcrEngine {
    private val recognizers = HashMap<OcrScript, TextRecognizer>()

    private fun recognizer(script: OcrScript): TextRecognizer = recognizers.getOrPut(script) {
        when (script) {
            OcrScript.LATIN -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            OcrScript.JAPANESE -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
            OcrScript.CHINESE -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            OcrScript.KOREAN -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        }
    }

    /** [quality]: 0 = fast, 1 = balanced, 2 = high (upscales small text). */
    suspend fun recognize(source: Bitmap, script: OcrScript, quality: Int): String {
        val prepared = prepare(source, quality)
        try {
            val result = recognizer(script).process(InputImage.fromBitmap(prepared, 0)).await()
            return assemble(result, script != OcrScript.LATIN)
        } finally {
            if (prepared !== source) prepared.recycle()
        }
    }

    private fun prepare(src: Bitmap, quality: Int): Bitmap {
        val longest = maxOf(src.width, src.height).toFloat()
        val scale = when (quality) {
            0 -> if (longest > 1000f) 1000f / longest else 1f
            1 -> if (longest > 1600f) 1600f / longest else 1f
            else -> if (longest < 1600f) minOf(1.5f, 2400f / longest) else if (longest > 2400f) 2400f / longest else 1f
        }
        if (kotlin.math.abs(scale - 1f) < 0.02f) return src
        val w = (src.width * scale).toInt().coerceAtLeast(16)
        val h = (src.height * scale).toInt().coerceAtLeast(16)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    /** Joins lines inside a block into a paragraph, keeps separate blocks on separate lines. */
    private fun assemble(result: Text, cjk: Boolean): String {
        val sb = StringBuilder()
        for (block in result.textBlocks) {
            val lines = block.lines.map { it.text.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            val para = StringBuilder()
            for (line in lines) {
                if (para.isEmpty()) {
                    para.append(line)
                } else if (cjk) {
                    para.append(line)
                } else if (para.endsWith("-") && line.first().isLowerCase()) {
                    para.setLength(para.length - 1)
                    para.append(line)
                } else {
                    para.append(' ').append(line)
                }
            }
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(para)
        }
        return sb.toString()
    }

    fun close() {
        recognizers.values.forEach {
            try { it.close() } catch (e: Exception) { /* ignore */ }
        }
        recognizers.clear()
    }
}
