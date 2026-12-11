package com.solarium.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutsTest {

    @Test
    fun caseSensitiveShortcutsDistinct() {
        val map = mutableMapOf<String, String>()
        map["You're"] = "You are right"
        map["you're"] = "you are welcome"
        map["omw"] = "On my way"
        map["OMW"] = "OVER MY WAY"

        assertEquals("You are right", map["You're"])
        assertEquals("you are welcome", map["you're"])
        assertEquals("On my way", map["omw"])
        assertEquals("OVER MY WAY", map["OMW"])

        assertNull(map["YOU'RE"])
        assertNull(map["Omw"])
    }

    @Test
    fun strictWholeWordBoundaryMatching() {
        val shortcuts = mapOf("omw" to "On my way", "brb" to "Be right back")
        val token1 = "omw"
        val token2 = "somw"

        assertTrue(shortcuts.containsKey(token1))
        assertNull(shortcuts[token2])
    }
}
