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
    
    // The same amount announced twice within 5 seconds is one transaction.
    private val dedup = AmountDedup()

    // What was already handled, so a reconnect only picks up what was missed.
    private val seen by lazy { SeenNotifications(this) }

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
        handle(sbn, late = false)
    }

    /** [late] = found on screen after a reconnect instead of being delivered when posted. */
    private fun handle(sbn: StatusBarNotification, late: Boolean) {
        process(sbn, late)
        // Marked last: being killed halfway should ask twice, not lose the expense.
        seen.add(NotificationRef(sbn.key, sbn.postTime))
    }

    private fun process(sbn: StatusBarNotification, late: Boolean) {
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
            if (dedup.isDuplicate(amount, sbn.postTime)) {
                Log.d(TAG, "♻️ Duplicate transaction amount ($amount), ignoring...")
                return
            }

            Log.d(TAG, "💰 Amount extracted: $amount")
            if (notificationType == NotificationClassifier.OUTGOING) {
                recorder.onExpenseDetected(amount, text, sbn.postTime, late)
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
     * Called when the listener is bound: after notification access is granted, after a reboot,
     * and after the process was killed. If the user just enabled access from our in-app flow,
     * bring Jagoan back to the foreground so they don't have to navigate out of system
     * settings manually.
     */
    override fun onListenerConnected() {
        super.onListenerConnected()
        isConnected = true
        ListenerWatchdog.schedule(this)
        ListenerWatchdog.clearWarning(this)
        catchUp()
        returnToAppAfterGrant()
    }

    override fun onListenerDisconnected() {
        isConnected = false
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        isConnected = false
        super.onDestroy()
    }

    /** Handle Jago notifications posted while the listener was dead and still on screen. */
    private fun catchUp() {
        val since = seen.since(System.currentTimeMillis())
        val active = runCatching { activeNotifications }.getOrNull().orEmpty()
            .filter { it.packageName == JAGO_PACKAGE }
        val missed = missedNotifications(active, seen.all(), since) { NotificationRef(it.key, it.postTime) }
        Log.d(TAG, "🔌 Listener connected, ${missed.size} missed Jago notification(s)")
        missed.forEach { handle(it, late = true) }
    }

    private fun returnToAppAfterGrant() {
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

        /** Whether the system is delivering notifications to this process right now. */
        @Volatile
        var isConnected = false
            private set
    }
}
