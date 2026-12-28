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
            t = Regex("(?<![\\p{L}\\p{N}-])$f(?![\\p{L}\\p{N}-])[ \\t]*,?", RegexOption.IGNORE_CASE).replace(t, " ")
        }
        t = dropRepeats(t)
        // spaces only: line breaks from spoken "new line" / "new paragraph" survive the cleanup
        t = t.replace(Regex("[ \\t]+"), " ")
            .replace(Regex("[ \\t]+([,.!?;:])"), "$1")
            .replace(Regex("([,;:])[ \\t]*(?=[.!?])"), "")
            .replace(Regex(",[ \\t]*,+"), ",")
            .trim()
            .trimStart(',', ' ')
        if (t.isEmpty()) return t
        // the phrase starts with a capital after cleanup if the original did
        if (text.trim().first().isUpperCase()) t = t.replaceFirstChar { it.uppercase() }
        return t
    }

    // ------------------------------------------------------------------ spoken punctuation (British English)

    /** Words before a command that show it is meant literally ("the full stop", "say comma"). */
    private const val LITERAL_WORDS = "the|a|an|word|say|said|says|type|typed|called"
    private const val GUARD_BEFORE = "(?<!\\b(?:$LITERAL_WORDS))(?<!\\b(?:$LITERAL_WORDS)\\s)"
    /** Words after a command that show it is meant literally ("full stop sign", "comma key"). */
    private const val GUARD_AFTER = "(?![ \\t]+(?:sign|signs|symbol|symbols|key|keys|character|button)\\b)"

    private enum class Gap { BEFORE_REMOVED, AFTER_REMOVED, BOTH_REMOVED }

    private data class Spoken(val words: String, val mark: String, val gap: Gap)

    private val EN_SPOKEN = listOf(
        Spoken("new paragraph", "\n\n", Gap.BOTH_REMOVED),
        Spoken("new line|newline|next line", "\n", Gap.BOTH_REMOVED),
        Spoken("full stop|full-stop", ".", Gap.BEFORE_REMOVED),
        Spoken("question mark", "?", Gap.BEFORE_REMOVED),
        Spoken("exclamation mark|exclamation point", "!", Gap.BEFORE_REMOVED),
        Spoken("semicolon|semi colon|semi-colon", ";", Gap.BEFORE_REMOVED),
        Spoken("colon", ":", Gap.BEFORE_REMOVED),
        Spoken("comma", ",", Gap.BEFORE_REMOVED),
        Spoken("open brackets?|open parenthesis|left bracket", "(", Gap.AFTER_REMOVED),
        Spoken("close brackets?|close parenthesis|right bracket", ")", Gap.BEFORE_REMOVED),
        Spoken("hyphen", "-", Gap.BOTH_REMOVED),
        Spoken("apostrophe", "'", Gap.BOTH_REMOVED)
    )

    private val SPOKEN_REGEX: List<Pair<Regex, Spoken>> by lazy {
        EN_SPOKEN.map { s ->
            val after = if (s.gap == Gap.BEFORE_REMOVED) "" else "[ \\t]*"
            Regex("$GUARD_BEFORE[ \\t]*(?<![\\p{L}\\p{N}'])(?:${s.words})(?![\\p{L}\\p{N}'])$GUARD_AFTER$after", RegexOption.IGNORE_CASE) to s
        }
    }

    /**
     * Spoken commands become punctuation with proper spacing: "hello comma how are you question mark" →
     * "hello, how are you?"; "new line" / "new paragraph" insert line breaks; the word after . ? ! or a line break
     * gets a capital. Literal mentions ("the full stop sign", "say comma") stay as words.
     */
    fun spokenPunctuation(text: String, lang: String): String {
        if (lang != "en" || text.isBlank()) return text
        var t = text
        for ((re, s) in SPOKEN_REGEX) {
            t = re.replace(t) {
                when (s.gap) {
                    Gap.AFTER_REMOVED -> " " + s.mark
                    else -> s.mark
                }
            }
        }
        t = t.replace(Regex("[ \\t]*\\n[ \\t]*"), "\n")
            .replace(Regex("[ \\t]+([,.?!;:)])"), "$1")
            .replace(Regex("\\([ \\t]+"), "(")
            .replace(Regex("[ \\t]{2,}"), " ")
            .replace(Regex("([,;:])(?=[.?!])"), "")
            .trim(' ', '\t')
        if (t.startsWith("(")) t = t.trimStart(' ')
        return capitaliseSentences(t)
    }

    /** A capital after . ? ! followed by a space, and after a line break. */
    private fun capitaliseSentences(text: String): String =
        Regex("([.?!][ \\t]+|\\n)(\\p{Ll})").replace(text) { it.groupValues[1] + it.groupValues[2].uppercase() }

    // ------------------------------------------------------------------ automatic punctuation (British English)

    private val QUESTION_STARTS = setOf(
        "what", "why", "how", "when", "where", "who", "whom", "whose", "which", "is", "are", "am", "was", "were",
        "do", "does", "did", "can", "could", "would", "will", "should", "shall", "have", "has", "had", "may", "might",
        "isn't", "aren't", "don't", "doesn't", "didn't", "can't", "won't", "shouldn't", "wouldn't", "couldn't", "haven't", "hasn't"
    )
    private val INTERJECTIONS = "yes|yeah|okay|ok|hi|hello|hey|oh|anyway|actually"
    private val NO_COMMA_BEFORE_BUT = setOf("all", "nothing", "anything", "everything", "last", "none", "anyone", "everyone")

    /**
     * Light, local punctuation for a recognised phrase: "I" in capitals, a comma after a leading interjection
     * ("hello, how…") and before "but", and a full stop or question mark at the end of a phrase of three or more words.
     */
    fun autoPunctuate(text: String, lang: String): String {
        if (lang != "en") return text
        var t = text.trim(' ', '\t')
        if (t.isEmpty()) return t
        t = Regex("(?<![\\p{L}\\p{N}'])i(?![\\p{L}\\p{N}])").replace(t, "I")
        t = Regex("^((?i:$INTERJECTIONS))(?=[ \\t]+\\p{L})").replace(t) { it.value + "," }
        t = Regex("(\\p{L}+)[ \\t]+but(?=[ \\t]+\\p{L})").replace(t) { m ->
            if (m.groupValues[1].lowercase() in NO_COMMA_BEFORE_BUT) m.value else "${m.groupValues[1]}, but"
        }
        val last = t.last()
        val words = t.split(Regex("\\s+")).filter { it.any(Char::isLetterOrDigit) }
        if ((last.isLetterOrDigit() || last == '\'') && words.size >= 3) {
            val lastLine = t.substringAfterLast('\n')
            val first = lastLine.split(Regex("[\\s,]+")).firstOrNull { it.isNotEmpty() }?.lowercase()?.replace('’', '\'')
            val lead = first?.takeUnless { Regex("(?:$INTERJECTIONS)").matches(it) }
                ?: lastLine.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }.getOrNull(1)?.lowercase()
            t += if (lead != null && lead in QUESTION_STARTS) "?" else "."
        }
        return capitaliseSentences(t)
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
