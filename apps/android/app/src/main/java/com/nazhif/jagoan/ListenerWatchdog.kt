package com.nazhif.jagoan

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.util.Log
import androidx.core.app.NotificationCompat

/**
 * Brings [JagoanListenerService] back after Android killed the process.
 *
 * On the S24 FE the process is killed for LOW_MEMORY several times a day, and sometimes the
 * system never restarts the listener: it still counts it as bound, so toggling notification
 * access does nothing ("Not registering … is already bound") and `requestRebind()` only undoes
 * a `requestUnbind()`. Found 2026-12-30, after 4+ hours of silently missed expenses.
 *
 * What does work from inside the app is binding to our own service: that starts the same
 * service record the system is still attached to, and the system's binding is served with it.
 *
 * Do NOT "fix" this by disabling and re-enabling the service component: Android then revokes
 * notification access (tested 2026-12-30). When the revive fails, the user gets a notification,
 * because a dead listener is otherwise invisible until an expense goes missing.
 */
object ListenerWatchdog {
    private const val TAG = "JagoanWatchdog"
    private const val JOB_ID = 1001

    /** The shortest period Android allows for a periodic job. */
    private const val PERIOD_MS = 15 * 60 * 1000L

    /** How long our own binding is held while the system reconnects. */
    private const val HOLD_MS = 10_000L

    private const val CHANNEL_ID = "listener_dead"
    private const val NOTIFICATION_ID = 1

    private val mainHandler = Handler(Looper.getMainLooper())
    private var reviving = false

    /** Schedule the periodic check. Keeps an existing schedule, so calling often is fine. */
    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (scheduler.getPendingJob(JOB_ID) != null) return
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, ListenerWatchdogJob::class.java))
            .setPeriodic(PERIOD_MS)
            .setPersisted(true)
            .build()
        val result = scheduler.schedule(job)
        Log.d(TAG, "Watchdog scheduled: ${result == JobScheduler.RESULT_SUCCESS}")
    }

    /** Reconnect the listener if it is dead. Main thread only; [onDone] runs when finished. */
    fun reviveIfDead(context: Context, onDone: () -> Unit = {}) {
        val app = context.applicationContext
        if (JagoanListenerService.isConnected || reviving || !isAccessGranted(app)) {
            onDone()
            return
        }
        Log.w(TAG, "Listener is not connected, reviving it")
        reviving = true
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) = Unit
            override fun onServiceDisconnected(name: ComponentName?) = Unit
        }
        val intent = Intent(NotificationListenerService.SERVICE_INTERFACE)
            .setClass(app, JagoanListenerService::class.java)
        val bound = runCatching { app.bindService(intent, connection, Context.BIND_AUTO_CREATE) }
            .onFailure { Log.e(TAG, "Bind failed: ${it.message}", it) }
            .getOrDefault(false)
        mainHandler.postDelayed({
            // Needed even when bindService returned false.
            runCatching { app.unbindService(connection) }
            reviving = false
            val connected = JagoanListenerService.isConnected
            Log.w(TAG, "Revive finished: bound=$bound connected=$connected")
            if (!connected) warnUser(app)
            onDone()
        }, HOLD_MS)
    }

    /** The listener is connected again, so an earlier warning no longer applies. */
    fun clearWarning(context: Context) =
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)

    /** Force stop is what clears the stale binding, and only the user can do that. */
    private fun warnUser(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Jagoan berhenti memantau", NotificationManager.IMPORTANCE_HIGH)
        )
        val appInfo = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        )
        val text = "Pengeluaran Jago tidak akan memunculkan pop-up. " +
            "Ketuk, lalu pilih Paksa berhenti untuk menyambungkan lagi."
        manager.notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Jagoan berhenti memantau")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(
                    PendingIntent.getActivity(context, 0, appInfo, PendingIntent.FLAG_IMMUTABLE)
                )
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build(),
        )
    }

    private fun isAccessGranted(context: Context): Boolean =
        Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            .orEmpty()
            .split(':')
            .any { ComponentName.unflattenFromString(it)?.packageName == context.packageName }
}

/** Periodic check. Starting this job is also what restarts the process after a kill. */
class ListenerWatchdogJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        if (JagoanListenerService.isConnected) return false
        ListenerWatchdog.reviveIfDead(this) { jobFinished(params, false) }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
