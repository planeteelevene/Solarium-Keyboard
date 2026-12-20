package com.solarium.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartQuotesTest {

    @Test
    fun straightAndCurlyQuotesPairIndependently() {
        assertEquals(AutoPairAction.InsertPair('"', '"'), resolveAutoPairAction('"', null, null))
        assertEquals(AutoPairAction.InsertPair('“', '”'), resolveAutoPairAction('“', null, null))
        assertEquals(AutoPairAction.InsertPair('\'', '\''), resolveAutoPairAction('\'', null, null))
        assertEquals(AutoPairAction.InsertPair('‘', '’'), resolveAutoPairAction('‘', null, null))
    }

    @Test
    fun overtypeMatchesStrictlyExactClosingCharacter() {
        // Exact matches skip closing character
        assertEquals(AutoPairAction.SkipClosing, resolveAutoPairAction('"', 'o', '"'))
        assertEquals(AutoPairAction.SkipClosing, resolveAutoPairAction('”', 'o', '”'))
        assertEquals(AutoPairAction.SkipClosing, resolveAutoPairAction('\'', '\'', '\''))
        assertEquals(AutoPairAction.SkipClosing, resolveAutoPairAction('’', 'o', '’'))

        // Mismatched styles do NOT overtype each other (and adjacent letter inserts single quote)
        assertEquals(AutoPairAction.Bypass, resolveAutoPairAction('"', 'o', '”'))
        assertEquals(AutoPairAction.Bypass, resolveAutoPairAction('"', 'o', null))
        assertEquals(AutoPairAction.Bypass, resolveAutoPairAction('"', null, 'h'))
        assertEquals(AutoPairAction.Bypass, resolveAutoPairAction('“', 'o', null))
        assertEquals(AutoPairAction.Bypass, resolveAutoPairAction('“', null, 'h'))
        assertEquals(AutoPairAction.Bypass, resolveAutoPairAction('\'', null, 'h'))
        assertEquals(AutoPairAction.Bypass, resolveAutoPairAction('‘', null, 'h'))
        assertEquals(AutoPairAction.InsertPair('"', '"'), resolveAutoPairAction('"', ' ', ' '))
        assertEquals(AutoPairAction.Bypass, resolveAutoPairAction('”', 'o', '"'))
        assertEquals(AutoPairAction.Bypass, resolveAutoPairAction('\'', '‘', '’'))
        assertEquals(AutoPairAction.Bypass, resolveAutoPairAction('’', 'o', '\''))
    }

    @Test
    fun singleQuoteAfterLetterOrDigitBypassesAutoPair() {
        // Contractions and possessives: don't, it's, 90's
        assertEquals(AutoPairAction.Bypass, resolveAutoPairAction('\'', 'n', null))
        assertEquals(AutoPairAction.Bypass, resolveAutoPairAction('\'', 't', ' '))
        assertEquals(AutoPairAction.Bypass, resolveAutoPairAction('\'', '0', null))
        assertEquals(AutoPairAction.Bypass, resolveAutoPairAction('‘', 'n', null))
        assertEquals(AutoPairAction.Bypass, resolveAutoPairAction('‘', '9', null))
        // Even if a closing quote happens to follow, apostrophe after letter bypasses paired-symbol logic
        assertEquals(AutoPairAction.Bypass, resolveAutoPairAction('\'', 'n', '\''))
    }

    @Test
    fun singleQuotePairsOnlyAtStartOrAfterWhitespaceOrOpeningBracket() {
        assertTrue(shouldAutoPairSingleQuote(null))
        assertTrue(shouldAutoPairSingleQuote(' '))
        assertTrue(shouldAutoPairSingleQuote('\n'))
        assertTrue(shouldAutoPairSingleQuote('('))
        assertTrue(shouldAutoPairSingleQuote('['))
        assertTrue(shouldAutoPairSingleQuote('{'))
        assertTrue(shouldAutoPairSingleQuote('«'))
        assertTrue(shouldAutoPairSingleQuote('"'))
        assertTrue(shouldAutoPairSingleQuote('“'))

        assertFalse(shouldAutoPairSingleQuote('a'))
        assertFalse(shouldAutoPairSingleQuote('5'))
        assertFalse(shouldAutoPairSingleQuote('.'))
        assertFalse(shouldAutoPairSingleQuote(','))

        assertEquals(AutoPairAction.InsertPair('\'', '\''), resolveAutoPairAction('\'', ' ', null))
        assertEquals(AutoPairAction.InsertPair('‘', '’'), resolveAutoPairAction('‘', '(', ')'))
        assertEquals(AutoPairAction.Bypass, resolveAutoPairAction('\'', '.', null))
    }

    @Test
    fun backspaceDetectsAllEmptyQuoteAndBracketPairs() {
        assertTrue(isEmptyAutoPair('"', '"'))
        assertTrue(isEmptyAutoPair('“', '”'))
        assertTrue(isEmptyAutoPair('\'', '\''))
        assertTrue(isEmptyAutoPair('‘', '’'))
        assertTrue(isEmptyAutoPair('(', ')'))
        assertTrue(isEmptyAutoPair('[', ']'))
        assertTrue(isEmptyAutoPair('{', '}'))
        assertTrue(isEmptyAutoPair('«', '»'))

        // Mismatched pairs must NOT be treated as an empty pair
        assertFalse(isEmptyAutoPair('"', '”'))
        assertFalse(isEmptyAutoPair('“', '"'))
        assertFalse(isEmptyAutoPair('\'', '’'))
        assertFalse(isEmptyAutoPair('‘', '\''))
        assertFalse(isEmptyAutoPair('a', '\''))
        assertFalse(isEmptyAutoPair(null, '"'))
    }

    @Test
    fun angleBracketsAndSingleGuillemetsPairSkipAndDeleteCleanly() {
        // Auto-pair < -> <> and ‹ -> ‹›
        assertEquals(AutoPairAction.InsertPair('<', '>'), resolveAutoPairAction('<', null, null))
        assertEquals(AutoPairAction.InsertPair('‹', '›'), resolveAutoPairAction('‹', null, null))

        // Exact skip-closing without clashing between > and ›
        assertEquals(AutoPairAction.SkipClosing, resolveAutoPairAction('>', 'x', '>'))
        assertEquals(AutoPairAction.SkipClosing, resolveAutoPairAction('›', 'x', '›'))
        assertEquals(AutoPairAction.Bypass, resolveAutoPairAction('>', 'x', '›'))
        assertEquals(AutoPairAction.Bypass, resolveAutoPairAction('›', 'x', '>'))

        // Backspace detects empty <> and ‹› pairs without clashing
        assertTrue(isEmptyAutoPair('<', '>'))
        assertTrue(isEmptyAutoPair('‹', '›'))
        assertFalse(isEmptyAutoPair('<', '›'))
        assertFalse(isEmptyAutoPair('‹', '>'))

        // Single quotes after < or ‹ can still pair cleanly
        assertTrue(shouldAutoPairSingleQuote('<'))
        assertTrue(shouldAutoPairSingleQuote('‹'))
    }
}
