package com.tarjemli.app

enum class OcrScript { LATIN, JAPANESE, CHINESE, KOREAN }

data class Lang(val code: String, val nameAr: String, val nameEn: String, val script: OcrScript)

object Languages {
    val sources: List<Lang> = listOf(
        Lang("auto", "تلقائي (حروف لاتينية)", "the source language (detect it automatically)", OcrScript.LATIN),
        Lang("en", "الإنجليزية", "English", OcrScript.LATIN),
        Lang("fr", "الفرنسية", "French", OcrScript.LATIN),
        Lang("es", "الإسبانية", "Spanish", OcrScript.LATIN),
        Lang("de", "الألمانية", "German", OcrScript.LATIN),
        Lang("it", "الإيطالية", "Italian", OcrScript.LATIN),
        Lang("pt", "البرتغالية", "Portuguese", OcrScript.LATIN),
        Lang("tr", "التركية", "Turkish", OcrScript.LATIN),
        Lang("ja", "اليابانية", "Japanese", OcrScript.JAPANESE),
        Lang("zh", "الصينية", "Chinese", OcrScript.CHINESE),
        Lang("ko", "الكورية", "Korean", OcrScript.KOREAN)
    )

    val targets: List<Lang> = listOf(
        Lang("ar", "العربية", "Arabic", OcrScript.LATIN),
        Lang("en", "الإنجليزية", "English", OcrScript.LATIN),
        Lang("fr", "الفرنسية", "French", OcrScript.LATIN),
        Lang("es", "الإسبانية", "Spanish", OcrScript.LATIN),
        Lang("tr", "التركية", "Turkish", OcrScript.LATIN),
        Lang("de", "الألمانية", "German", OcrScript.LATIN)
    )

    fun source(code: String): Lang = sources.firstOrNull { it.code == code } ?: sources[1]
    fun target(code: String): Lang = targets.firstOrNull { it.code == code } ?: targets[0]
}
