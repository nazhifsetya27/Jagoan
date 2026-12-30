package com.nazhif.jagoan

import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * JagoanListenerService - The Notification Sensor
 * 
 * This service runs in the background and listens to all notifications.
 * When a notification from Jago bank app arrives, it extracts the transaction
 * amount and hands it to [ExpenseRecorder].
 * 
 * Key Concepts for Beginners:
 * - NotificationListenerService: A special Android service that receives notification events
 * - Regex: Pattern matching to find amounts like "IDR 50.000" or "IDR 50,000"
 */
class JagoanListenerService : NotificationListenerService() {

    // Tag for logging - helps us find our logs in Logcat
    private val TAG = "JagoanSensor"
    
    // Pending list, server calls and overlay (shared with MainActivity).
    private val recorder by lazy { ExpenseRecorder.get(this) }

    // Package name of the Jago banking app (verified via adb)
    private val JAGO_PACKAGE = "com.jago.digitalBanking"
    
    // Deduplication: Store pairs of (Time, Amount)
    // We keep a small history to prevent double-counting the EXACT same amount within a short window
    private val processedTransactions = mutableListOf<Pair<Long, Double>>()
    private val DEBOUNCE_TIME = 5000L // 5 seconds window for exact duplicate amounts

    /**
     * OUTGOING, INCOMING or INTERNAL — see [NotificationClassifier] for why unknown
     * notifications now default to OUTGOING.
     */
    private fun detectNotificationType(title: String, text: String): String {
        val result = NotificationClassifier.classify(title, text)
        Log.d(TAG, "🔍 ${result.type} (keyword: ${result.matched ?: "none, fail-open"})")
        return result.type
    }

    /**
     * This function is called whenever a new notification is posted
     * 
     * @param sbn StatusBarNotification - contains all notification data
     */
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // Safety check - make sure the notification is not null
        if (sbn == null) return

        // Get the package name of the app that posted this notification
        val packageName = sbn.packageName
        
        // Filter: Only process notifications from Jago bank app
        if (packageName != JAGO_PACKAGE) {
            return // Ignore notifications from other apps
        }

        Log.d(TAG, "📱 Jago notification received!")

        // Extract the notification content
        val notification = sbn.notification
        val extras = notification.extras
        
        // Get the notification title and text
        val title = extras.getString("android.title") ?: ""
        val text = extras.getCharSequence("android.text")?.toString() ?: ""
        
        Log.d(TAG, "Title: $title")
        Log.d(TAG, "Text: $text")

        // Detect notification type (OUTGOING, INCOMING or INTERNAL)
        val notificationType = detectNotificationType(title, text)
        Log.d(TAG, "📋 Notification type: $notificationType")

        // Try to extract the amount from the notification
        val amount = extractAmount(text)
        
        if (amount != null && notificationType == NotificationClassifier.INTERNAL) {
            // Moving money between own Pockets: the server logs and ignores it, no overlay.
            // Kept out of the dedup history so it can't swallow a real payment of the same
            // amount made right after (e.g. topping up a Pocket, then paying from it).
            recorder.reportIgnored(amount, notificationType)
        } else if (amount != null) {
            val currentTime = System.currentTimeMillis()
            
            // Cleanup: Remove transactions older than DEBOUNCE_TIME
            processedTransactions.removeAll { (time, _) -> 
                currentTime - time > DEBOUNCE_TIME 
            }
            
            // Check if we already processed this EXACT amount recently
            val isDuplicate = processedTransactions.any { (_, storedAmount) -> 
                storedAmount == amount 
            }
            
            if (isDuplicate) {
                Log.d(TAG, "♻️ Duplicate transaction amount ($amount) detected within ${DEBOUNCE_TIME/1000}s, ignoring...")
                return
            }

            // Add to processed list
            processedTransactions.add(Pair(currentTime, amount))
            
            Log.d(TAG, "💰 Amount extracted: $amount")
            if (notificationType == NotificationClassifier.OUTGOING) {
                recorder.onExpenseDetected(amount, text, sbn.postTime)
            } else {
                recorder.reportIgnored(amount, notificationType)
            }
        } else {
            Log.d(TAG, "⚠️ No amount found in notification")
        }
    }

    /**
     * Extract transaction amount from notification text
     * 
     * This function uses Regex (Regular Expression) to find patterns like:
     * - "IDR 50.000" (with dots as thousand separators)
     * - "IDR 50,000" (with commas as thousand separators)
     * - "Rp 50.000" or "Rp 50,000"
     * 
     * Regex Explanation for Beginners:
     * - (IDR|Rp): Matches either "IDR" or "Rp"
     * - \s*: Matches zero or more whitespace characters
     * - ([\d.,]+): Matches one or more digits, dots, or commas
     * 
     * @param text The notification text to search
     * @return The amount as a Double, or null if not found
     */
    private fun extractAmount(text: String): Double? {
        // Regex pattern to match Indonesian currency formats
        val pattern = Regex("(IDR|Rp)\\s*([\\d.,]+)")
        
        // Find the first match in the text
        val matchResult = pattern.find(text)
        
        if (matchResult != null) {
            // Extract the amount part (group 2)
            val amountString = matchResult.groupValues[2]
            
            // Clean up the amount string:
            // - Remove dots (thousand separators in Indonesian format)
            // - Remove commas (thousand separators in international format)
            val cleanAmount = amountString.replace(".", "").replace(",", "")
            
            // Convert to Double and return
            return cleanAmount.toDoubleOrNull()
        }
        
        return null
    }

    /**
     * Called when a notification is removed
     * We don't need to do anything here, but it's part of the NotificationListenerService
     */
    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        // Not needed for our use case
    }

    /**
     * Called when notification access is granted and the listener is bound. If the user
     * just enabled it from our in-app flow, bring Jagoan back to the foreground so they
     * don't have to navigate out of system settings manually.
     */
    override fun onListenerConnected() {
        super.onListenerConnected()
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_AWAITING_NOTIF, false)) return
        prefs.edit().putBoolean(KEY_AWAITING_NOTIF, false).apply()
        try {
            startActivity(
                Intent(this, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            )
            Log.d(TAG, "🔙 Notification access granted — returning to Jagoan")
        } catch (e: Exception) {
            Log.e(TAG, "Could not return to app: ${e.message}")
        }
    }

    companion object {
        const val PREFS = "jagoan_prefs"
        const val KEY_AWAITING_NOTIF = "awaiting_notif_grant"
    }
}
