package com.solarium.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UndoBackspaceTest {

    @Test
    fun wellToWeLlSpaceThenBackspaceRevertsAndSuppressesReExpansion() {
        val tracker = UndoRevertTracker()
        val rec = tracker.record(
            originalWord = "well",
            committedText = "we'll ",
            fieldId = 1,
            startOffset = 0,
            endOffset = 6
        )
        assertEquals(1L, rec.sequence)
        assertEquals(0, rec.startOffset)
        assertEquals(6, rec.endOffset)

        // App delivers an async onUpdateSelection right after the replacement settles at index 6
        assertTrue(tracker.isStillAtReplacement(fieldId = 1, selStart = 6, selEnd = 6, textBeforeCursor = "we'll "))
        assertNotNull(tracker.pending)

        // Immediate backspace consumes the undo record and arms suppression for "well"
        val consumed = tracker.consumeForBackspace(fieldId = 1, selStart = 6, selEnd = 6, textBeforeCursor = "we'll ")
        assertNotNull(consumed)
        assertEquals("well", consumed!!.originalWord)
        assertEquals("we'll ", consumed.committedText)
        assertNull(tracker.pending)
        assertTrue("Restored token must be suppressed from immediate re-expansion", tracker.isSuppressed("well"))
        assertFalse(tracker.isSuppressed("dont"))

        // Second backspace has nothing left to revert
        assertNull(tracker.consumeForBackspace(fieldId = 1, selStart = 4, selEnd = 4, textBeforeCursor = "well"))
    }

    @Test
    fun cursorMoveAwayOrDifferentFieldInvalidatesPendingUndo() {
        val tracker = UndoRevertTracker()
        tracker.record(
            originalWord = "well",
            committedText = "we'll ",
            fieldId = 2,
            startOffset = 10,
            endOffset = 16
        )

        // Moving cursor elsewhere (e.g. index 3, text before cursor does not end with "we'll ")
        assertFalse(tracker.isStillAtReplacement(fieldId = 2, selStart = 3, selEnd = 3, textBeforeCursor = "hi "))
        // Different field ID fails check
        assertFalse(tracker.isStillAtReplacement(fieldId = 3, selStart = 16, selEnd = 16, textBeforeCursor = "we'll "))
        // Active selection (selStart != selEnd) fails check
        assertFalse(tracker.isStillAtReplacement(fieldId = 2, selStart = 10, selEnd = 16, textBeforeCursor = "we'll "))

        // Consume on mismatched text before cursor returns null and clears pending
        assertNull(tracker.consumeForBackspace(fieldId = 2, selStart = 16, selEnd = 16, textBeforeCursor = "hello "))
        assertNull(tracker.pending)
    }

    @Test
    fun shiftedOffsetsFromComposeOrEditTextStillPreserveUndoWhenTextMatches() {
        val tracker = UndoRevertTracker()
        tracker.record(
            originalWord = "dont",
            committedText = "don't ",
            fieldId = 1,
            startOffset = -1,
            endOffset = -1
        )

        // Field reports settled cursor at 12 with matching trailing text
        assertTrue(tracker.isStillAtReplacement(fieldId = 1, selStart = 12, selEnd = 12, textBeforeCursor = "I don't "))
        assertEquals(6, tracker.pending?.startOffset)
        assertEquals(12, tracker.pending?.endOffset)

        val consumed = tracker.consumeForBackspace(fieldId = 1, selStart = 12, selEnd = 12, textBeforeCursor = "I don't ")
        assertNotNull(consumed)
        assertEquals("dont", consumed!!.originalWord)
        assertEquals("don't ", consumed.committedText)
    }

    @Test
    fun typingFurtherClearsPendingAndSuppressionAndIncrementsSequence() {
        val tracker = UndoRevertTracker()
        val first = tracker.record("well", "we'll ", fieldId = 1, startOffset = 0, endOffset = 6)
        tracker.consumeForBackspace(fieldId = 1, selStart = 6, selEnd = 6, textBeforeCursor = "we'll ")
        assertTrue(tracker.isSuppressed("well"))

        tracker.clearAll()
        assertNull(tracker.pending)
        assertFalse(tracker.isSuppressed("well"))

        val second = tracker.record("im", "I'm ", fieldId = 1, startOffset = 5, endOffset = 9)
        assertTrue(second.sequence > first.sequence)
    }

    @Test
    fun duplicateWordRemovalLeavesSingleCleanCopyWithoutMultiplying() {
        fun applyRemove(input: String): String {
            val pill = GrammarAndAutocorrectProcessor.findGrammarPill(input, enabled = true)
                ?: throw AssertionError("Expected duplicate pill for '$input'")
            val (delLen, repl) = GrammarAndAutocorrectProcessor.applyGrammarReplacement(
                beforeCursor = input,
                originalText = pill.originalText,
                replacementText = pill.replacementText
            ) ?: throw AssertionError("Expected replacement edit for '$input'")
            return input.dropLast(delLen) + repl
        }

        // Exact "word word" -> "word"
        assertEquals("word", applyRemove("word word"))
        // Trailing space preserved: "word word " -> "word "
        assertEquals("word ", applyRemove("word word "))
        // Mixed case keeps original first-word casing: "Word word " -> "Word "
        assertEquals("Word ", applyRemove("Word word "))
        // Extra inter-word space & trailing punctuation: "hello  hello." -> "hello."
        assertEquals("hello.", applyRemove("hello  hello."))
        // Mid-sentence prefix untouched: "I think the the " -> "I think the "
        assertEquals("I think the ", applyRemove("I think the the "))
        // Sentence boundary is NOT treated as a duplicate
        assertNull(GrammarAndAutocorrectProcessor.findGrammarPill("done. Done ", enabled = true))
        // Stray space-bar-adjacent letter between two words: "do n you " -> "do you "
        assertEquals("do you ", applyRemove("do n you "))
        assertEquals("how are ", applyRemove("how b are "))
        // Valid single-letter words ("a", "I") must NOT be stripped
        assertNull(GrammarAndAutocorrectProcessor.findGrammarPill("have a nice ", enabled = true))
    }

    @Test
    fun learnedHyphenatedNameAndNextWordPreserveExactCasing() {
        WordPredictorEngine.learn(KeyboardLanguage.EN, "", "Muhammad-Taha", boost = 3)
        WordPredictorEngine.learn(KeyboardLanguage.EN, "Muhammad-Taha", "Ibrahim", boost = 3)

        val snap = WordPredictorEngine.predict(
            word = "",
            previous = "Muhammad-Taha",
            undo = null,
            lang = KeyboardLanguage.EN,
            capitalizeNext = false
        )
        assertNotNull(snap)
        val primary = snap!!.chips[1]
        assertEquals("Ibrahim", primary.displayText)
        assertEquals("Ibrahim", primary.commitWord)
    }

    @Test
    fun contextualPossessiveRecoveryFixesPeoplesAndRespectsPluralModifiers() {
        val peoplesPill = GrammarAndAutocorrectProcessor.findGrammarPill("most peoples ", enabled = true)
        assertNotNull(peoplesPill)
        assertEquals("people's", peoplesPill!!.replacementText)

        // Plural ethnic/group modifier should NOT force possessive
        assertNull(GrammarAndAutocorrectProcessor.findGrammarPill("indigenous peoples ", enabled = true))

        val childrensPill = GrammarAndAutocorrectProcessor.findGrammarPill("the childrens ", enabled = true)
        assertNotNull(childrensPill)
        assertEquals("children's", childrensPill!!.replacementText)

        val todaysPill = GrammarAndAutocorrectProcessor.findGrammarPill("todays ", enabled = true)
        assertNotNull(todaysPill)
        assertEquals("today's", todaysPill!!.replacementText)
    }
}
