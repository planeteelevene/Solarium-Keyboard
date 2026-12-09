package com.solarium.keyboard

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Апострофы в английском: слова из словаря, исправление «dont» → «don't» и свайп, где апостроф прозрачен.
 */
class ContractionsTest {
    private val keyW = 100f
    private val keyH = 190f

    private fun enWords(): List<String> =
        File("src/main/assets/dict/en.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() }

    @Test
    fun contractionsAreInsertedAmongFrequentWords() {
        val words = WordPredictorEngine.addEnglishContractions(LinkedHashSet(enWords())).toList()
        assertTrue(words.contains("don't"))
        assertTrue(words.contains("it's"))
        assertTrue(words.contains("you're"))
        // не в конец словаря: иначе считались бы редкими и не выигрывали у «dont»
        assertTrue(words.indexOf("don't") < 400)
        assertTrue(words.indexOf("don't") < words.indexOf("dont"))
    }

    @Test
    fun swipeDecodesContractionWithTransparentApostrophe() {
        val keys = Languages.EN.keyPositions.filterKeys { it.isLetter() }
            .mapValues { (_, p) -> Offset((p.second + 0.5f) * keyW, (p.first + 0.5f) * keyH) }
        val path = listOf('d', 'o', 'n', 't').map { keys.getValue(it) }
        // «dont» в словаре тоже есть, но правильное слово частотнее — как после добавления сокращений
        val lexicon = listOf("don't" to 1f, "dont" to 5f, "done" to 9f)
        assertEquals("don't", GlideDecoder.decode(path, keys, keyW, lexicon, 1).firstOrNull())
    }

    @Test
    fun dontIsCorrectedAndDonTApostropheIsKept() {
        val en = Languages.EN
        val words = WordPredictorEngine.addEnglishContractions(LinkedHashSet(enWords())).toList()
        WordPredictorEngine.installDictionary(en, words, typos = mapOf("dont" to "don't"))
        WordPredictorEngine.clearUserData()
        assertEquals("don't", WordPredictorEngine.autoCorrectionFor("dont", en, "NORMAL"))
        assertNull(WordPredictorEngine.autoCorrectionFor("don't", en, "NORMAL"))
    }

    @Test
    fun unapostrophedContractionsAreCorrected() {
        val en = Languages.EN
        WordPredictorEngine.clearUserData()
        assertEquals("I'm", WordPredictorEngine.autoCorrectionFor("im", en, "NORMAL"))
        assertEquals("won't", WordPredictorEngine.autoCorrectionFor("wont", en, "NORMAL"))
        assertEquals("can't", WordPredictorEngine.autoCorrectionFor("cant", en, "NORMAL"))
        assertEquals("you're", WordPredictorEngine.autoCorrectionFor("youre", en, "NORMAL"))
        assertEquals("they've", WordPredictorEngine.autoCorrectionFor("theyve", en, "NORMAL"))
        assertEquals("o'clock", WordPredictorEngine.autoCorrectionFor("oclock", en, "NORMAL"))
    }

    @Test
    fun capitalizedIllAndIdBecomeContractions() {
        val en = Languages.EN
        WordPredictorEngine.clearUserData()
        assertEquals("I'll", WordPredictorEngine.autoCorrectionFor("Ill", en, "NORMAL"))
        assertEquals("I'd", WordPredictorEngine.autoCorrectionFor("Id", en, "NORMAL"))
        // со строчной это обычные слова («I feel ill») — не трогаем
        assertNull(WordPredictorEngine.autoCorrectionFor("ill", en, "NORMAL"))
        assertNull(WordPredictorEngine.autoCorrectionFor("id", en, "NORMAL"))
    }

    /** Как prepare(): слово из «Моего словаря» встаёт на ранг 1500, частые базовые слова — до него. */
    private fun installWithMine(en: KeyboardLanguage, mine: Set<String>): List<String> {
        val base = WordPredictorEngine.addEnglishContractions(LinkedHashSet(enWords())).toList()
        val at = minOf(base.size, 1500)
        val merged = base.subList(0, at) + mine + base.subList(at, base.size)
        WordPredictorEngine.installDictionary(en, merged, mine = mine.associateWith { it }, frequentBase = base.take(3000).toSet())
        return merged
    }

    @Test
    fun savedMisspellingDoesNotBlockContractionCorrection() {
        val en = Languages.EN
        WordPredictorEngine.clearUserData()
        installWithMine(en, setOf("youre", "youve", "wouldnt"))
        assertEquals("you're", WordPredictorEngine.autoCorrectionFor("youre", en, "NORMAL"))
        assertEquals("You're", WordPredictorEngine.autoCorrectionFor("Youre", en, "NORMAL"))
        assertEquals("you've", WordPredictorEngine.autoCorrectionFor("youve", en, "NORMAL"))
        assertEquals("wouldn't", WordPredictorEngine.autoCorrectionFor("wouldnt", en, "NORMAL"))
    }

    @Test
    fun frequentRealWordsStillBeatOmission() {
        val en = Languages.EN
        WordPredictorEngine.clearUserData()
        installWithMine(en, setOf("well", "were"))
        // «well» и «were» — частые настоящие слова, даже сохранённые пользователем
        assertNull(WordPredictorEngine.autoCorrectionFor("well", en, "NORMAL"))
        assertNull(WordPredictorEngine.autoCorrectionFor("were", en, "NORMAL"))
    }
}
