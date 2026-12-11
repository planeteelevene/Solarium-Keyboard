package com.solarium.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

/**
 * Multi-slot continuous drag verification tests ensuring parent-level pointer input
 * processes multiple slot swaps (4 slots down, 3 slots up) without interrupting the gesture,
 * with zero ghost/duplicate row entries, and accurate final reordered list state.
 */
class ToolbarMultiSlotDragTest {

    @Test
    fun continuousDragMovingItemDown4SlotsMaintainsSingleInstancePerID() {
        val initialList = mutableListOf("plugins", "translate", "ai_fix", "gif", "clipboard", "emoji", "one_handed", "floating", "incognito", "settings")
        val draggedId = "plugins"
        val totalItems = initialList.size
        var columnHeightPx = 560f // 56px stride * 10 items
        var dragFingerY = 28f // center of slot 0 (0 * 56 + 28)

        fun simulateParentDragMove(deltaY: Float) {
            dragFingerY += deltaY
            val stride = columnHeightPx / totalItems
            val currentIndex = initialList.indexOf(draggedId)
            assertTrue("Dragged item must exist in list", currentIndex >= 0)

            val targetIndex = (dragFingerY / stride).toInt().coerceIn(0, initialList.lastIndex)
            if (targetIndex != currentIndex) {
                val fromIndex = initialList.indexOf(draggedId)
                val targetId = initialList[targetIndex]
                val toIndex = initialList.indexOf(targetId)
                Collections.swap(initialList, fromIndex, toIndex)
            }

            // Assertions at every step of continuous move:
            assertEquals("List size must remain strictly constant", 10, initialList.size)
            assertEquals("Every item ID must appear exactly once (zero ghost/duplicate cards)", 10, initialList.toSet().size)
            assertTrue("Dragged item must exist exactly once", initialList.count { it == draggedId } == 1)
        }

        // Move 4 slots down in continuous increments without interrupting gesture:
        // Slot 0 -> Slot 1 (+56px)
        simulateParentDragMove(56f)
        assertEquals(1, initialList.indexOf(draggedId))

        // Slot 1 -> Slot 2 (+56px)
        simulateParentDragMove(56f)
        assertEquals(2, initialList.indexOf(draggedId))

        // Slot 2 -> Slot 3 (+56px)
        simulateParentDragMove(56f)
        assertEquals(3, initialList.indexOf(draggedId))

        // Slot 3 -> Slot 4 (+56px)
        simulateParentDragMove(56f)
        assertEquals(4, initialList.indexOf(draggedId))

        // Final verification: plugins moved 4 slots down to index 4
        assertEquals(listOf("translate", "ai_fix", "gif", "clipboard", "plugins", "emoji", "one_handed", "floating", "incognito", "settings"), initialList)
    }

    @Test
    fun continuousDragMovingItemUp3SlotsMaintainsSingleInstancePerID() {
        val initialList = mutableListOf("home", "end", "select_all", "deselect_all", "up", "left", "resize", "right", "down", "cut", "copy", "paste")
        val draggedId = "paste"
        val totalItems = initialList.size
        var columnHeightPx = 672f // 56px stride * 12 items
        var dragFingerY = 11 * 56f + 28f // center of slot 11

        fun simulateParentDragMove(deltaY: Float) {
            dragFingerY += deltaY
            val stride = columnHeightPx / totalItems
            val currentIndex = initialList.indexOf(draggedId)
            assertTrue("Dragged item must exist in list", currentIndex >= 0)

            val targetIndex = (dragFingerY / stride).toInt().coerceIn(0, initialList.lastIndex)
            if (targetIndex != currentIndex) {
                val fromIndex = initialList.indexOf(draggedId)
                val targetId = initialList[targetIndex]
                val toIndex = initialList.indexOf(targetId)
                Collections.swap(initialList, fromIndex, toIndex)
            }

            // Assertions at every step of continuous move:
            assertEquals("List size must remain strictly constant", 12, initialList.size)
            assertEquals("Every item ID must appear exactly once (zero ghost/duplicate cards)", 12, initialList.toSet().size)
            assertTrue("Dragged item must exist exactly once", initialList.count { it == draggedId } == 1)
        }

        // Move 3 slots up in continuous increments (-3 * 56 = -168px):
        // Slot 11 -> Slot 10 (-56px)
        simulateParentDragMove(-56f)
        assertEquals(10, initialList.indexOf(draggedId))

        // Slot 10 -> Slot 9 (-56px)
        simulateParentDragMove(-56f)
        assertEquals(9, initialList.indexOf(draggedId))

        // Slot 9 -> Slot 8 (-56px)
        simulateParentDragMove(-56f)
        assertEquals(8, initialList.indexOf(draggedId))

        // Final verification: paste moved 3 slots up to index 8
        assertEquals(8, initialList.indexOf("paste"))
        assertEquals(12, initialList.toSet().size)
    }

    @Test
    fun rowStrideFactorsIn6DpSpacingAndDraggingEmojiDown4SlotsPersistsCleanly() {
        val initialOrder = listOf(
            "plugins", "translate", "ai_fix", "gif", "clipboard",
            "emoji", "one_handed", "floating", "incognito", "settings", "hide"
        )
        val itemCount = initialOrder.size
        val rowHeightPx = 156f
        val spacingPx = 18f // 6.dp at 3x density
        // N rows + (N - 1) gaps
        val columnHeightPx = itemCount * rowHeightPx + (itemCount - 1) * spacingPx
        val stride = computeReorderRowStridePx(columnHeightPx, itemCount, spacingPx, 186f)
        assertEquals(rowHeightPx + spacingPx, stride, 0.001f)

        var workingItems = initialOrder
        var savedPrefsOrder = initialOrder
        val draggedId = "emoji"
        var activeDragId: String? = draggedId
        val startIndex = workingItems.indexOf(draggedId)
        assertEquals(5, startIndex)
        val grabOffsetY = rowHeightPx * 0.5f
        var fingerY = startIndex * stride + grabOffsetY

        // Drag emoji down 4 slots in smooth 20px increments, persisting on every swap
        val totalDragPx = 4f * stride
        var dragged = 0f
        while (dragged < totalDragPx) {
            val step = minOf(20f, totalDragPx - dragged)
            dragged += step
            fingerY += step
            val currentIndex = workingItems.indexOf(draggedId)
            val cardCenterY = (fingerY - grabOffsetY) + (stride - spacingPx) * 0.5f
            val targetIndex = (cardCenterY / stride).toInt().coerceIn(0, workingItems.lastIndex)
            if (targetIndex != currentIndex) {
                val next = reorderListItem(workingItems, draggedId, workingItems[targetIndex])
                assertTrue("Reorder must succeed", next != null)
                workingItems = next!!
                savedPrefsOrder = workingItems
            }
            assertEquals(itemCount, workingItems.size)
            assertEquals(itemCount, workingItems.toSet().size)
        }

        // Simulate release/cancel guard and verify state is cleared & persisted
        fun finishDrag() {
            if (activeDragId != null) {
                savedPrefsOrder = workingItems
                activeDragId = null
            }
        }
        finishDrag()
        assertEquals(null, activeDragId)
        assertEquals(9, workingItems.indexOf("emoji"))
        assertEquals(workingItems, savedPrefsOrder)
        assertEquals(
            listOf(
                "plugins", "translate", "ai_fix", "gif", "clipboard",
                "one_handed", "floating", "incognito", "settings", "emoji", "hide"
            ),
            savedPrefsOrder
        )
    }
}
