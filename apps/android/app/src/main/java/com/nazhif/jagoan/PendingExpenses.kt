package com.nazhif.jagoan

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** An expense that was detected but is not in Notion yet. */
data class PendingExpense(
    val amount: Double,
    /** Original notification text: the only hint of what it was when it is filled in days later. */
    val text: String,
    val timeMs: Long,
    val id: String = UUID.randomUUID().toString(),
    /** A save timed out after it was sent, so the row may already exist in Notion. */
    val maybeSaved: Boolean = false,
)

/**
 * The expense's own date (yyyy-MM-dd) when it is saved on a later day, else null.
 *
 * Notion stamps `created_at` by itself; the Date column is only filled for rows whose
 * transaction day differs from the day they were entered.
 */
fun lateEntryDate(expenseTimeMs: Long, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String? {
    val expenseDay = Instant.ofEpochMilli(expenseTimeMs).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    return if (expenseDay == today) null else expenseDay.toString()
}

/**
 * On-device list of expenses still waiting to be recorded, newest first.
 *
 * An expense goes in the moment it is detected and only leaves when it is saved or deleted by
 * hand. That way every reason for missing the overlay (cancelled, timed out, another one was
 * open, no network, process killed) ends up in the same list.
 */
class PendingExpenseStore(context: Context) {
    private val prefs = context.getSharedPreferences("pending_expenses", Context.MODE_PRIVATE)
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<PendingExpense>> = _items.asStateFlow()

    fun add(expense: PendingExpense) = update { it + expense }

    fun remove(id: String) = update { list -> list.filter { it.id != id } }

    fun markMaybeSaved(id: String) =
        update { list -> list.map { if (it.id == id) it.copy(maybeSaved = true) else it } }

    @Synchronized
    private fun update(change: (List<PendingExpense>) -> List<PendingExpense>) {
        val updated = change(_items.value).sortedByDescending { it.timeMs }
        // commit, not apply: the process may be killed right after a notification.
        prefs.edit().putString(KEY_ITEMS, encode(updated)).commit()
        _items.value = updated
    }

    private fun load(): List<PendingExpense> {
        val array = runCatching { JSONArray(prefs.getString(KEY_ITEMS, "[]")) }.getOrNull()
            ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            runCatching {
                val o = array.getJSONObject(i)
                PendingExpense(
                    amount = o.getDouble("amount"),
                    text = o.getString("text"),
                    timeMs = o.getLong("timeMs"),
                    id = o.getString("id"),
                    maybeSaved = o.optBoolean("maybeSaved"),
                )
            }.getOrNull()
        }
    }

    private fun encode(items: List<PendingExpense>): String =
        JSONArray(
            items.map {
                JSONObject()
                    .put("id", it.id)
                    .put("amount", it.amount)
                    .put("text", it.text)
                    .put("timeMs", it.timeMs)
                    .put("maybeSaved", it.maybeSaved)
            }
        ).toString()

    private companion object {
        const val KEY_ITEMS = "items"
    }
}
