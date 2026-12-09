package com.solarium.keyboard

/**
  * Dictation cleanup without AI or the internet, used when there is no key: removes filler words ("uh", "um"), stutters and
  * immediately repeated words or word pairs, fixes spaces and the capital. Speech slips ("in two, no, in three") cannot
  * be reliably caught by rules — only the AI with a key cleans those.
 */
object LocalSpeechClean {
    private val RU_FILLERS = listOf(
        "э+м*", "э-э+", "м+м*", "а+м+", "х+м+", "ну+", "типа", "как бы", "это самое", "так сказать", "короче", "в общем-то", "собственно"
    )
    private val EN_FILLERS = listOf("u+m+", "u+h+m*", "e+r+m*", "a+h+", "h+m+", "you know", "i mean", "sort of", "kind of")

    private fun fillersFor(lang: String): List<String> = when (lang) {
        "ru", "uk", "be" -> RU_FILLERS
        "en" -> EN_FILLERS
        else -> emptyList()
    }

    fun clean(text: String, lang: String): String {
        var t = text.trim()
        if (t.isEmpty()) return t
        for (f in fillersFor(lang)) {
            // a filler word as a whole, together with the comma after it; "uh" at the start of a phrase and "you know" inside — both cases
            t = Regex("(?<![\\p{L}\\p{N}-])$f(?![\\p{L}\\p{N}-])\\s*,?", RegexOption.IGNORE_CASE).replace(t, " ")
        }
        t = dropRepeats(t)
        t = t.replace(Regex("\\s+"), " ")
            .replace(Regex("\\s+([,.!?;:])"), "$1")
            .replace(Regex("([,;:])\\s*(?=[.!?])"), "")
            .replace(Regex(",\\s*,+"), ",")
            .trim()
            .trimStart(',', ' ')
        if (t.isEmpty()) return t
        // the phrase starts with a capital after cleanup if the original did
        if (text.trim().first().isUpperCase()) t = t.replaceFirstChar { it.uppercase() }
        return t
    }

    /** "i i went" → "i went"; "to the shop to the shop" → "to the shop". */
    private fun dropRepeats(text: String): String {
        val w = text.split(' ').filter { it.isNotEmpty() }.toMutableList()
        fun key(s: String) = s.trim(',', '.', '!', '?', ';', ':').lowercase()
        var i = 0
        while (i < w.size) {
            // word pairs first, then single words
            if (i + 3 < w.size && key(w[i]) == key(w[i + 2]) && key(w[i + 1]) == key(w[i + 3]) && key(w[i]).isNotEmpty()) {
                w.removeAt(i); w.removeAt(i)
                continue
            }
            if (i + 1 < w.size && key(w[i]).isNotEmpty() && key(w[i]) == key(w[i + 1]) && !key(w[i]).all { it.isDigit() }) {
                w.removeAt(i)
                continue
            }
            i++
        }
        return w.joinToString(" ")
    }
}
