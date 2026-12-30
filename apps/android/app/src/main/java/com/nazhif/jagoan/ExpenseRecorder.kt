package com.nazhif.jagoan

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import com.nazhif.jagoan.overlay.OverlayCategory
import com.nazhif.jagoan.overlay.OverlayController
import com.nazhif.jagoan.overlay.OverlayTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.ConnectException
import java.net.UnknownHostException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Everything between "an expense was detected" and "it is in Notion": the pending list, the
 * server calls and the overlay.
 *
 * One instance per process, shared by [JagoanListenerService] (new expenses) and [MainActivity]
 * (re-entering missed ones), so there is never more than one overlay on screen.
 */
class ExpenseRecorder private constructor(private val context: Context) {
    private val tag = "JagoanSensor"
    private val httpClient = OkHttpClient()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.IO)

    // Server base URL for the webhook, set per build type in build.gradle.kts.
    // /confirm and /discard are derived from it.
    private val baseUrl = BuildConfig.SERVER_BASE_URL

    val pending = PendingExpenseStore(context)

    /** Server transaction id → the expense it was opened for. */
    private val openedFor = ConcurrentHashMap<String, PendingExpense>()

    private val overlay = OverlayController(
        context = context,
        onConfirm = ::confirm,
        onDiscard = ::discard,
    )

    /**
     * A new expense: remember it first, then ask what it was for. A [late] one was made while
     * the listener was dead, so the overlay also says when it was and what the bank wrote.
     */
    fun onExpenseDetected(amount: Double, text: String, timeMs: Long, late: Boolean = false) {
        val expense = PendingExpense(amount = amount, text = text, timeMs = timeMs)
        pending.add(expense)
        scope.launch { openOverlay(expense, note = if (late) noteFor(expense) else null) }
    }

    /** Money in / internal moves: the server only logs these. */
    fun reportIgnored(amount: Double, type: String) {
        scope.launch {
            try {
                postTransaction(amount, type)
            } catch (e: Exception) {
                Log.e(tag, "❌ Error sending to server: ${e.message}", e)
            }
        }
    }

    /**
     * Ask again for an expense from the pending list. Call from the main thread; [onResult] gets
     * an error message, or null when there is nothing to report.
     */
    fun reenter(expense: PendingExpense, onResult: (error: String?) -> Unit) {
        // One is still open (tucked away as the bubble): finish that one first.
        if (overlay.bringToFront()) {
            onResult("Selesaikan dulu pengeluaran yang masih terbuka.")
            return
        }
        scope.launch {
            val error = openOverlay(expense, note = noteFor(expense))
            mainHandler.post { onResult(error) }
        }
    }

    /**
     * Register the expense with the server and show the overlay. The server forgets a
     * transaction after an hour or a cancel, so every attempt gets a fresh one (this also
     * brings the current category list). Returns an error message, or null.
     */
    private fun openOverlay(expense: PendingExpense, note: String?): String? {
        val response = try {
            postTransaction(expense.amount, NotificationClassifier.OUTGOING)
        } catch (e: Exception) {
            Log.e(tag, "❌ Error sending to server: ${e.message}", e)
            return "Tidak dapat terhubung ke server."
        } ?: return "Server sedang bermasalah. Coba lagi nanti."

        if (response.optString("mode") != "overlay") {
            // Telegram mode: the bot asks from here on, and the app never hears the outcome.
            pending.remove(expense.id)
            return null
        }

        val transactionId = response.optString("transactionId")
        if (transactionId.isEmpty()) {
            Log.e(tag, "⚠️ Overlay response missing transactionId")
            return "Server sedang bermasalah. Coba lagi nanti."
        }
        if (!Settings.canDrawOverlays(context)) {
            Log.w(tag, "⚠️ Overlay permission not granted; skipping overlay for $transactionId")
            return "Izin tampil di atas aplikasi lain belum aktif."
        }

        openedFor[transactionId] = expense
        overlay.show(
            OverlayTransaction(
                transactionId = transactionId,
                amount = response.optDouble("amount", expense.amount),
                categories = parseCategories(response),
                note = note,
            )
        )
        return null
    }

    private fun noteFor(expense: PendingExpense) = "${formatTime(expense.timeMs)} · ${expense.text}"

    private fun parseCategories(response: JSONObject): List<OverlayCategory> {
        val array = response.optJSONArray("categories") ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val c = array.optJSONObject(i) ?: return@mapNotNull null
            val key = c.optString("key")
            val label = c.optString("label")
            if (key.isEmpty() || label.isEmpty()) null else OverlayCategory(key, label)
        }
    }

    /**
     * Submit the chosen purpose + category. Delivers the result on the main thread (the
     * overlay UI lives there).
     */
    private fun confirm(
        transactionId: String,
        name: String,
        categoryKey: String?,
        onResult: (success: Boolean, errorMessage: String?) -> Unit,
    ) {
        val expense = openedFor[transactionId]
        scope.launch {
            val error = try {
                val json = JSONObject().apply {
                    put("transactionId", transactionId)
                    put("name", name)
                    if (categoryKey != null) put("categoryKey", categoryKey)
                    expense?.let { lateEntryDate(it.timeMs, System.currentTimeMillis()) }
                        ?.let { put("date", it) }
                }
                post("$baseUrl/confirm", json) { code, _ ->
                    if (code in 200..299) {
                        expense?.let { pending.remove(it.id) }
                        openedFor.remove(transactionId)
                        null
                    } else {
                        Log.e(tag, "❌ Confirm failed: $code")
                        "Gagal menyimpan ($code)."
                    }
                }
            } catch (e: Exception) {
                Log.e(tag, "❌ Error confirming transaction: ${e.message}", e)
                // The request may have reached the server and only the answer got lost.
                val neverSent = e is UnknownHostException || e is ConnectException
                if (!neverSent) expense?.let { pending.markMaybeSaved(it.id) }
                "Tidak dapat terhubung ke server."
            }
            mainHandler.post { onResult(error == null, error) }
        }
    }

    /** Drop a cancelled transaction from the server cache. The expense itself stays pending. */
    private fun discard(transactionId: String) {
        openedFor.remove(transactionId)
        scope.launch {
            try {
                post("$baseUrl/discard", JSONObject().put("transactionId", transactionId)) { _, _ -> }
            } catch (e: Exception) {
                Log.e(tag, "❌ Error discarding transaction: ${e.message}", e)
            }
        }
    }

    /** Returns the server's answer, or null when it answered with an error. */
    private fun postTransaction(amount: Double, type: String): JSONObject? {
        val json = JSONObject().put("amount", amount).put("type", type)
        Log.d(tag, "📤 Sending to server: $json")
        return post(baseUrl, json) { code, body ->
            if (code in 200..299) {
                runCatching { JSONObject(body) }.getOrNull()
            } else {
                Log.e(tag, "❌ Server error: $code")
                null
            }
        }
    }

    private fun <T> post(url: String, json: JSONObject, read: (code: Int, body: String) -> T): T {
        val request = Request.Builder()
            .url(url)
            .post(json.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        return httpClient.newCall(request).execute().use { read(it.code, it.body?.string().orEmpty()) }
    }

    companion object {
        @Volatile
        private var instance: ExpenseRecorder? = null

        fun get(context: Context): ExpenseRecorder = instance ?: synchronized(this) {
            instance ?: ExpenseRecorder(context.applicationContext).also { instance = it }
        }

        private val timeFormat =
            DateTimeFormatter.ofPattern("d MMM, HH.mm", Locale.forLanguageTag("id-ID"))

        /** "23 Des, 12.23" */
        fun formatTime(timeMs: Long): String =
            timeFormat.format(Instant.ofEpochMilli(timeMs).atZone(ZoneId.systemDefault()))
    }
}
