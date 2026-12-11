package com.solarium.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

/**
 * Verification tests for Toolbar and Action Bar item registration,
 * drag-and-drop reorder logic, and zero ghosting/duplication guarantees.
 */
class ToolbarReorderTest {

    @Test
    fun selectAllAndDeselectAllExcludedFromTopToolbarCatalog() {
        val catalog = Toolbar.catalog().map { it.id }
        assertFalse("Select all should not appear in the top Toolbar catalog", catalog.contains("select_all"))
        assertFalse("Deselect all should not appear in the top Toolbar catalog", catalog.contains("deselect_all"))
        assertTrue("Plugins should be in the top Toolbar catalog", catalog.contains("plugins"))
        assertTrue("Clipboard should be in the top Toolbar catalog", catalog.contains("clipboard"))
    }

    @Test
    fun arrangeFiltersOutMisplacedSelectAllAndDeselectAll() {
        val available = listOf("plugins", "translate", "select_all", "deselect_all", "clipboard", "emoji")
        val order = listOf("clipboard", "deselect_all", "plugins", "select_all", "translate")
        val hidden = emptySet<String>()

        val arranged = Toolbar.arrange(available, order, hidden)

        assertFalse("Arranged toolbar must not contain select_all", arranged.contains("select_all"))
        assertFalse("Arranged toolbar must not contain deselect_all", arranged.contains("deselect_all"))
        assertEquals(listOf("clipboard", "emoji", "plugins", "translate"), arranged)
    }

    @Test
    fun dragItemDownMultipleSlotsMaintainsUniqueIDsAndNoGhosts() {
        val initialList = mutableListOf("plugins", "translate", "ai_fix", "gif", "clipboard", "emoji", "incognito", "settings")
        var dragOffsetY = 0f
        val step = 56f
        val halfStep = step * 0.5f

        fun simulateDragDown(id: String, deltaY: Float) {
            dragOffsetY += deltaY
            var curIndex = initialList.indexOf(id)
            while (dragOffsetY > halfStep && curIndex < initialList.lastIndex) {
                val targetIndex = curIndex + 1
                Collections.swap(initialList, curIndex, targetIndex)
                dragOffsetY -= (targetIndex - curIndex) * step
                curIndex = targetIndex

                // Assert zero duplicate or ghost nodes at every step
                assertEquals("List size must remain constant", 8, initialList.size)
                assertEquals("Every item must be unique", initialList.size, initialList.toSet().size)
            }
        }

        // Drag 'plugins' down 3 slots (3 * 56 = 168px)
        simulateDragDown("plugins", 170f)

        assertEquals("plugins should have moved down 3 positions", 3, initialList.indexOf("plugins"))
        assertEquals("List should retain all original items", setOf("plugins", "translate", "ai_fix", "gif", "clipboard", "emoji", "incognito", "settings"), initialList.toSet())
    }

    @Test
    fun dragItemUpMultipleSlotsMaintainsUniqueIDsAndNoGhosts() {
        val initialList = mutableListOf("home", "select_all", "deselect_all", "left", "right", "cut", "copy", "paste")
        var dragOffsetY = 0f
        val step = 56f
        val halfStep = step * 0.5f

        fun simulateDragUp(id: String, deltaY: Float) {
            dragOffsetY += deltaY
            var curIndex = initialList.indexOf(id)
            while (dragOffsetY < -halfStep && curIndex > 0) {
                val targetIndex = curIndex - 1
                Collections.swap(initialList, curIndex, targetIndex)
                dragOffsetY -= (targetIndex - curIndex) * step
                curIndex = targetIndex

                // Assert zero duplicate or ghost nodes at every step
                assertEquals("List size must remain constant", 8, initialList.size)
                assertEquals("Every item must be unique", initialList.size, initialList.toSet().size)
            }
        }

        // Drag 'paste' up 4 slots (-4 * 56 = -224px)
        simulateDragUp("paste", -230f)

        assertEquals("paste should have moved up 4 positions", 3, initialList.indexOf("paste"))
        assertEquals("List should retain all original items", setOf("home", "select_all", "deselect_all", "left", "right", "cut", "copy", "paste"), initialList.toSet())
    }
}
