package com.nazhif.jagoan

import com.nazhif.jagoan.overlay.CategoryOrder
import com.nazhif.jagoan.overlay.OverlayCategory
import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryOrderTest {
    private fun cats(vararg labels: String) = labels.map { OverlayCategory("id-$it", it) }
    private fun List<OverlayCategory>.labels() = map { it.label }

    @Test
    fun noHistory_keepsServerOrder() {
        assertEquals(listOf("bpjs", "Rokok", "week 1"),
            CategoryOrder.rank(cats("bpjs", "Rokok", "week 1"), emptyList()).labels())
    }

    @Test
    fun recentFirst_thenUnusedInServerOrder() {
        assertEquals(listOf("week 4", "Rokok", "bpjs", "Kosan"),
            CategoryOrder.rank(cats("bpjs", "Kosan", "Rokok", "week 4"), listOf("week 4", "Rokok")).labels())
    }

    @Test
    fun newMonth_matchesByLabelNotKey() {
        // Next month's Budgeting rows have new page ids and slightly different typing.
        val nextMonth = listOf(OverlayCategory("new-1", "bpjs"), OverlayCategory("new-2", "rokok "))
        assertEquals("new-2", CategoryOrder.rank(nextMonth, listOf("Cicilan HP", "Rokok")).first().key)
    }

    @Test
    fun remember_movesRepeatedLabelToFrontWithoutDuplicate() {
        assertEquals(listOf("Rokok", "week 4"),
            CategoryOrder.remember(listOf("week 4", "rokok"), "Rokok"))
    }

    @Test
    fun remember_isCapped() {
        val full = (1..30).map { "c$it" }
        val updated = CategoryOrder.remember(full, "new")
        assertEquals(30, updated.size)
        assertEquals("new", updated.first())
    }

    @Test
    fun moveToFront_pinsPickedCategory() {
        assertEquals(listOf("Kosan", "bpjs", "Rokok"),
            CategoryOrder.moveToFront(cats("bpjs", "Kosan", "Rokok"), "id-Kosan").labels())
    }
}
