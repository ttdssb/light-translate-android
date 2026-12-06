package com.lighttranslate.android.engine

/**
 * Fast, 100% offline language detector combining Unicode script counts and Latin-language heuristics.
 */
object LanguageDetector {

    private val frWords = setOf("le", "la", "les", "des", "est", "une", "pour", "dans", "avec", "nous", "vous", "bonjour", "merci", "mais")
    private val deWords = setOf("der", "die", "das", "und", "ist", "nicht", "ich", "ein", "eine", "mit", "auf", "für", "hallo", "danke")
    private val esWords = setOf("el", "los", "las", "por", "para", "con", "una", "que", "hola", "gracias", "como", "pero", "está")
    private val itWords = setOf("il", "lo", "gli", "che", "non", "per", "una", "sono", "ciao", "grazie", "come", "anche", "della")
    private val idWords = setOf("yang", "dan", "tidak", "ini", "untuk", "dengan", "dari", "terima", "kasih", "selamat", "saya")

    fun detect(text: String): String {
        val sample = text.trim()
        if (sample.isEmpty()) return "en"

        var kana = 0
        var hangul = 0
        var cjk = 0
        var cyrillic = 0
        var arabic = 0
        var thai = 0
        var vietnamese = 0
        var latin = 0
        var frAccents = 0
        var deAccents = 0
        var esAccents = 0

        for (ch in sample) {
            val code = ch.code
            when {
                code in 0x3040..0x30FF || code in 0x31F0..0x31FF -> kana++
                code in 0xAC00..0xD7AF || code in 0x1100..0x11FF -> hangul++
                code in 0x4E00..0x9FFF -> cjk++
                code in 0x0400..0x04FF -> cyrillic++
                code in 0x0600..0x06FF -> arabic++
                code in 0x0E00..0x0E7F -> thai++
                code in 0x1EA0..0x1EFF || ch == 'đ' || ch == 'Đ' || ch == 'ă' || ch == 'â' || ch == 'ơ' || ch == 'ư' -> vietnamese++
                ch in 'A'..'Z' || ch in 'a'..'z' -> latin++
            }
            when (ch) {
                'é', 'è', 'ê', 'ç', 'à', 'ù', 'ô', 'î', 'œ' -> frAccents++
                'ä', 'ö', 'ü', 'ß', 'Ä', 'Ö', 'Ü' -> deAccents++
                'ñ', '¿', '¡', 'á', 'í', 'ó', 'ú' -> esAccents++
            }
        }

        if (kana >= 1 && (kana + cjk) >= latin * 0.3) return "ja"
        if (hangul >= 1 && hangul >= cjk) return "ko"
        if (cjk >= 1 && cjk >= latin * 0.25) return "zh"
        if (cyrillic >= 2 && cyrillic >= latin) return "ru"
        if (arabic >= 2 && arabic >= latin) return "ar"
        if (thai >= 2 && thai >= latin) return "th"
        if (vietnamese >= 2) return "vi"

        // Latin-script disambiguation
        val tokens = sample.lowercase()
            .split(Regex("[^\\p{L}]+"))
            .filter { it.isNotEmpty() }

        var frScore = frAccents * 2 + tokens.count { it in frWords } * 2
        var deScore = deAccents * 2 + tokens.count { it in deWords } * 2
        var esScore = esAccents * 2 + tokens.count { it in esWords } * 2
        val itScore = tokens.count { it in itWords } * 2
        val idScore = tokens.count { it in idWords } * 2

        val best = listOf("fr" to frScore, "de" to deScore, "es" to esScore, "it" to itScore, "id" to idScore)
            .maxByOrNull { it.second }

        if (best != null && best.second >= 4) {
            return best.first
        }
        return "en"
    }
}
