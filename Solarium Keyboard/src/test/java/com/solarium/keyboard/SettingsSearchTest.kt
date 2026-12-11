package com.solarium.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {

    @Test
    fun actionBarResolvesToToolbar() {
        val results = SettingsSearch.find("Action bar")
        assertTrue("Results should not be empty for 'Action bar'", results.isNotEmpty())
        assertTrue("Results should resolve to Toolbar settings page", results.any { it.page == SettingsPage.TOOLBAR })
        assertEquals("action_bar", results.first { it.page == SettingsPage.TOOLBAR }.targetId)
    }

    @Test
    fun toolbarResolvesToToolbar() {
        val results = SettingsSearch.find("Toolbar")
        assertTrue("Results should not be empty for 'Toolbar'", results.isNotEmpty())
        assertTrue("Results should resolve to Toolbar settings page", results.any { it.page == SettingsPage.TOOLBAR })
    }

    @Test
    fun searchResultTargetIdsAndNavigation() {
        val keyHeightResults = SettingsSearch.find("Key height")
        assertTrue(keyHeightResults.isNotEmpty())
        val match = keyHeightResults.first { it.targetId == "key_height" }
        assertEquals(SettingsPage.SIZE, match.page)
        assertEquals("key_height", match.targetId)

        // Simulate navigation with target and clearing target
        var targetSettingId: String? = match.targetId
        val clearTarget = { targetSettingId = null }

        assertEquals("key_height", targetSettingId)
        clearTarget()
        assertEquals(null, targetSettingId)
    }
}
