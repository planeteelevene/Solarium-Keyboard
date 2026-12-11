package com.solarium.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DefaultDictionaryTest {

    private fun locateDictionaryFile(): File = listOf(
        File("src/main/assets/default_personal_dictionary.json"),
        File("Solarium Keyboard/src/main/assets/default_personal_dictionary.json"),
        File("../Solarium Keyboard/src/main/assets/default_personal_dictionary.json"),
        File("/Users/mac/StudioProjects/Solarium Keyboard/Solarium Keyboard/src/main/assets/default_personal_dictionary.json")
    ).firstOrNull { it.exists() } ?: throw AssertionError("default_personal_dictionary.json not found")

    /** Strict RFC 8259 JSON parser (avoids Android stubbed org.json in local JVM tests). */
    private class StrictJsonParser(private val src: String) {
        private var pos = 0

        fun parse(): Any? {
            skipWs()
            val value = parseValue()
            skipWs()
            if (pos != src.length) error("Unexpected trailing character '${src[pos]}' at index $pos")
            return value
        }

        private fun skipWs() {
            while (pos < src.length && src[pos] in charArrayOf(' ', '\t', '\r', '\n')) pos++
        }

        private fun parseValue(): Any? {
            skipWs()
            if (pos >= src.length) error("Unexpected end of JSON at index $pos")
            return when (src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                else -> error("Unexpected token '${src[pos]}' at index $pos (unquoted string or invalid JSON)")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                val key = parseString()
                skipWs()
                expect(':')
                val value = parseValue()
                map[key] = value
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> error("Expected ',' or '}' at index $pos")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            val list = ArrayList<Any?>()
            skipWs()
            if (peek() == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> error("Expected ',' or ']' at index $pos")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (pos >= src.length) error("Unterminated escape at index $pos")
                        when (val esc = src[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                val hex = src.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> error("Invalid escape '\\$esc' at index $pos")
                        }
                    }
                    c.code < 0x20 -> error("Unescaped control char at index ${pos - 1}")
                    else -> sb.append(c)
                }
            }
            error("Unterminated string literal")
        }

        private fun expect(ch: Char) {
            if (pos >= src.length || src[pos] != ch) {
                error("Expected '$ch' at index $pos, found '${src.getOrNull(pos)}'")
            }
            pos++
        }

        private fun peek(): Char? = src.getOrNull(pos)
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseEntries(file: File): List<WordPredictorEngine.DefaultDictEntry> {
        val root = StrictJsonParser(file.readText()).parse() as Map<String, Any?>
        val rawEntries = root["entries"] as? List<Map<String, Any?>>
            ?: throw AssertionError("Missing 'entries' array")
        return rawEntries.map { obj ->
            val word = obj["word"] as? String ?: throw AssertionError("Entry missing string 'word': $obj")
            val shortcuts = (obj["shortcuts"] as? List<Any?> ?: throw AssertionError("Entry missing 'shortcuts' array: $obj"))
                .map { it as? String ?: throw AssertionError("Shortcut must be string in $obj") }
            WordPredictorEngine.DefaultDictEntry(word, shortcuts)
        }
    }

    @Test
    fun defaultDictionaryJsonIsStrictlyValidAndIntegratesAllEntries() {
        val file = locateDictionaryFile()
        val entries = parseEntries(file)
        assertTrue("Dictionary should contain entries", entries.isNotEmpty())

        for (entry in entries) {
            assertTrue("Word must not be blank", entry.word.isNotBlank())
            for (sc in entry.shortcuts) {
                assertTrue("Shortcut must not be blank for ${entry.word}", sc.isNotBlank())
                assertFalse("Shortcut must not contain whitespace: '$sc'", sc.any { it.isWhitespace() })
            }
        }

        val sync = WordPredictorEngine.mergeDefaultDictionary(
            existingWords = emptyList(),
            existingShortcuts = emptyMap(),
            prevSeededWords = emptySet(),
            prevSeededShortcuts = emptyMap(),
            newEntries = entries
        )

        val uniqueWords = entries.map { it.word.trim() }.distinct()
        assertEquals(uniqueWords.size, sync.mergedWords.size)
        assertTrue(sync.mergedWords.containsAll(uniqueWords))

        // Verify newly quoted and manually updated entries
        assertEquals("Umrah", sync.mergedShortcuts["Umrah"])
        assertEquals("Vinicius", sync.mergedShortcuts["Vini"])
        assertEquals("Wahala", sync.mergedShortcuts["Waha"])
        assertEquals("wahala", sync.mergedShortcuts["waha"])
        assertEquals("Wakandan", sync.mergedShortcuts["Waka"])
        assertEquals("Wale's", sync.mergedShortcuts["Wales"])
        assertEquals("When're", sync.mergedShortcuts["Whenre"])
        assertEquals("What've", sync.mergedShortcuts["Whatve"])
        assertEquals("Yazdan", sync.mergedShortcuts["Yaz"])
        assertEquals("You're welcome", sync.mergedShortcuts["Youre"])
        assertEquals("Zamrah", sync.mergedShortcuts["Zam"])
        assertEquals("In Sha Allah", sync.mergedShortcuts["Insha"])
        assertEquals("In Sha Allah", sync.mergedShortcuts["Ins"])
        assertFalse(sync.mergedShortcuts.containsKey("In"))
        assertEquals("planete.elevene@gmail.com", sync.mergedShortcuts["planete"])
        assertEquals("planete.elevene@gmail.com", sync.mergedShortcuts["planet"])
        assertEquals("Aren't", sync.mergedShortcuts["Arent"])
        assertEquals("aren't", sync.mergedShortcuts["arent"])
    }

    @Test
    fun mergeDefaultDictionaryUpdatesDefaultsWhilePreservingUserEntries() {
        val v1 = listOf(
            WordPredictorEngine.DefaultDictEntry("OldDefault", listOf("oldsc")),
            WordPredictorEngine.DefaultDictEntry("SharedWord", listOf("sh"))
        )
        val first = WordPredictorEngine.mergeDefaultDictionary(
            existingWords = listOf("UserCustomWord"),
            existingShortcuts = mapOf("uc" to "UserCustomPhrase", "sh" to "UserOverride"),
            prevSeededWords = emptySet(),
            prevSeededShortcuts = emptyMap(),
            newEntries = v1
        )

        assertEquals(listOf("UserCustomWord", "OldDefault", "SharedWord"), first.mergedWords)
        assertEquals("UserCustomPhrase", first.mergedShortcuts["uc"])
        assertEquals("UserOverride", first.mergedShortcuts["sh"])
        assertEquals("OldDefault", first.mergedShortcuts["oldsc"])

        val v2 = listOf(
            WordPredictorEngine.DefaultDictEntry("SharedWord", listOf("sh")),
            WordPredictorEngine.DefaultDictEntry("NewDefault", listOf("newsc"))
        )
        val second = WordPredictorEngine.mergeDefaultDictionary(
            existingWords = first.mergedWords,
            existingShortcuts = first.mergedShortcuts,
            prevSeededWords = first.seededWords.toSet(),
            prevSeededShortcuts = first.seededShortcuts,
            newEntries = v2
        )

        assertEquals(listOf("UserCustomWord", "SharedWord", "NewDefault"), second.mergedWords)
        assertFalse(second.mergedShortcuts.containsKey("oldsc"))
        assertEquals("NewDefault", second.mergedShortcuts["newsc"])
        assertEquals("UserCustomPhrase", second.mergedShortcuts["uc"])
        assertEquals("UserOverride", second.mergedShortcuts["sh"])
    }

    @Test
    fun removedDefaultWordsAndShortcutsStayPermanentlyDeletedAcrossUpdates() {
        val v1 = listOf(
            WordPredictorEngine.DefaultDictEntry("In Sha Allah", listOf("Insha", "Ins")),
            WordPredictorEngine.DefaultDictEntry("Vinicius", listOf("Vini"))
        )
        val synced = WordPredictorEngine.mergeDefaultDictionary(
            existingWords = emptyList(),
            existingShortcuts = emptyMap(),
            prevSeededWords = emptySet(),
            prevSeededShortcuts = emptyMap(),
            newEntries = v1,
            removedDefaultWords = setOf("Vinicius"),
            removedDefaultShortcuts = setOf("Ins", "In")
        )

        assertFalse(synced.mergedWords.contains("Vinicius"))
        assertTrue(synced.mergedWords.contains("In Sha Allah"))
        assertEquals("In Sha Allah", synced.mergedShortcuts["Insha"])
        assertFalse(synced.mergedShortcuts.containsKey("Ins"))
        assertFalse(synced.mergedShortcuts.containsKey("In"))

        // Even after a future dictionary update changes the asset hash, tombstoned defaults stay deleted
        val v2 = v1 + WordPredictorEngine.DefaultDictEntry("Zamrah", listOf("Zam"))
        val afterUpdate = WordPredictorEngine.mergeDefaultDictionary(
            existingWords = synced.mergedWords,
            existingShortcuts = synced.mergedShortcuts,
            prevSeededWords = synced.seededWords.toSet(),
            prevSeededShortcuts = synced.seededShortcuts,
            newEntries = v2,
            removedDefaultWords = setOf("Vinicius"),
            removedDefaultShortcuts = setOf("Ins", "In")
        )

        assertFalse(afterUpdate.mergedWords.contains("Vinicius"))
        assertTrue(afterUpdate.mergedWords.contains("Zamrah"))
        assertFalse(afterUpdate.mergedShortcuts.containsKey("Ins"))
        assertFalse(afterUpdate.mergedShortcuts.containsKey("In"))
        assertEquals("Zamrah", afterUpdate.mergedShortcuts["Zam"])
    }

    @Test
    fun typingInDoesNotSuggestMultiWordPhraseInShaAllah() {
        WordPredictorEngine.installDictionary(
            lang = KeyboardLanguage.EN,
            words = listOf("the", "in", "into", "in sha allah"),
            mine = mapOf("in sha allah" to "In Sha Allah")
        )
        val snapUpper = WordPredictorEngine.predict("In", "", null, KeyboardLanguage.EN, capitalizeNext = false)
        val snapLower = WordPredictorEngine.predict("in", "", null, KeyboardLanguage.EN, capitalizeNext = false)
        assertTrue(snapUpper != null && snapUpper.chips.none { it.commitWord.equals("In Sha Allah", ignoreCase = true) })
        assertTrue(snapLower != null && snapLower.chips.none { it.commitWord.equals("In Sha Allah", ignoreCase = true) })
        assertTrue(WordPredictorEngine.personalShortcuts.isEmpty())
    }
}
