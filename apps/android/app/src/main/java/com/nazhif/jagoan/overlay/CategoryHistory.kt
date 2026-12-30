package com.nazhif.jagoan.overlay

import android.content.Context
import org.json.JSONArray

/** Pure ordering rules for the category picker (no Android types, so it is unit-testable). */
object CategoryOrder {
    private const val MAX_HISTORY = 30

    /** Most recently used first; categories never used keep the server's order after them. */
    fun rank(categories: List<OverlayCategory>, recentLabels: List<String>): List<OverlayCategory> {
        val position = recentLabels.withIndex().associate { (i, label) -> normalize(label) to i }
        return categories.sortedBy { position[normalize(it.label)] ?: Int.MAX_VALUE }
    }

    /** Put [key] first, leaving the rest in place. Unknown keys change nothing. */
    fun moveToFront(categories: List<OverlayCategory>, key: String): List<OverlayCategory> {
        val (picked, rest) = categories.partition { it.key == key }
        return picked + rest
    }

    /** History after [label] was used. */
    fun remember(recentLabels: List<String>, label: String): List<String> =
        (listOf(label) + recentLabels.filter { normalize(it) != normalize(label) })
            .take(MAX_HISTORY)

    private fun normalize(label: String) = label.trim().lowercase()
}

/**
 * On-device record of which categories were used last.
 *
 * Stores **labels**, not keys: a key is the Notion page id of that month's Budgeting row, so it
 * changes every cycle while "Rokok" or "week 1" stay the same.
 */
class CategoryHistory(context: Context, name: String) {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    fun recentLabels(): List<String> {
        val raw = prefs.getString(KEY_RECENT, null) ?: return emptyList()
        return try {
            JSONArray(raw).let { arr -> List(arr.length()) { arr.getString(it) } }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun record(label: String) {
        val updated = CategoryOrder.remember(recentLabels(), label)
        prefs.edit().putString(KEY_RECENT, JSONArray(updated).toString()).apply()
    }

    private companion object {
        const val KEY_RECENT = "recent_labels"
    }
}
