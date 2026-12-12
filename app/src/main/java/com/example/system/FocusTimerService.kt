package com.example.system

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.example.LockScreenFocusActivity
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class FocusTimerService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var tickerJob: Job? = null
    private var lastKnownForegroundPkg: String = ""
    private var lastBlockedPkg: String = ""
    private var lastBlockedMs: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            FocusOverlayManager.dismissOverlay(this)
            stopSelf()
            return START_NOT_STICKY
        }

        ensureNotificationChannel()
        val initialState = LocalFocusStore.refreshState(this)
        val notification = buildNotification(initialState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        startTicker()
        return START_STICKY
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = serviceScope.launch {
            var halfSecondTicks = 0
            while (isActive) {
                val state = LocalFocusStore.refreshState(this@FocusTimerService)
                if (!state.active) {
                    FocusOverlayManager.dismissOverlay(this@FocusTimerService)
                    sendCompletionNotification()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    break
                }

                // Update notification every 1 second
                if (halfSecondTicks % 2 == 0) {
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildNotification(state))
                }

                // Real-time UsageEvents foreground monitor every 500ms whenever Usage Access is granted!
                // Works even if AccessibilityService was not turned on yet.
                if (PermissionsHelper.hasUsageStatsPermission(this@FocusTimerService)) {
                    checkForegroundAppViaUsageEvents()
                }

                halfSecondTicks++
                delay(500L)
            }
        }
    }

    private fun checkForegroundAppViaUsageEvents() {
        val usm = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return
        val now = System.currentTimeMillis()
        val events = runCatching {
            usm.queryEvents(now - 60_000L, now)
        }.getOrNull() ?: return

        val event = UsageEvents.Event()
        var latestResumedPkg: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val isForegroundEvent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                event.eventType == UsageEvents.Event.ACTIVITY_RESUMED
            } else {
                @Suppress("DEPRECATION")
                event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
            }
            if (isForegroundEvent && !event.packageName.isNullOrBlank()) {
                latestResumedPkg = event.packageName
            }
        }

        if (!latestResumedPkg.isNullOrBlank()) {
            lastKnownForegroundPkg = latestResumedPkg
        }

        val currentPkg = lastKnownForegroundPkg
        if (currentPkg.isBlank()) return

        val blockedSet = LocalFocusStore.getBlockedPackages(this)
        val isBlockedForeground = currentPkg != packageName &&
            !LocalFocusStore.isTemporarilyAllowedForEmergency(this, currentPkg) &&
            currentPkg in blockedSet &&
            !InstalledAppsManager.isPermanentlyUnblockable(this, currentPkg)

        if (!isBlockedForeground) {
            if (!latestResumedPkg.isNullOrBlank() &&
                FocusOverlayManager.isShowing() &&
                !FocusOverlayManager.isTestPreview()
            ) {
                FocusOverlayManager.dismissOverlay(this)
            }
            return
        }

        val appName = InstalledAppsManager.getAppName(this, currentPkg)
        val shouldRecordAttempt = (currentPkg != lastBlockedPkg) || ((now - lastBlockedMs) >= 2500L)
        if (shouldRecordAttempt) {
            lastBlockedPkg = currentPkg
            lastBlockedMs = now
            LocalFocusStore.recordBlockedAttempt(this, appName)
        }

        // Instant WindowManager overlay shield works on Android 10-16 even when background startActivity is restricted!
        if (Settings.canDrawOverlays(this)) {
            FocusOverlayManager.showBlockingOverlay(this, appName)
        } else {
            val shieldIntent = Intent(this, LockScreenFocusActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(LockScreenFocusActivity.EXTRA_BLOCKED_APP_NAME, appName)
            }
            runCatching { startActivity(shieldIntent) }
        }
    }

    private fun buildNotification(state: ActiveFocusState): Notification {
        val openIntent = Intent(this, LockScreenFocusActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val formatted = formatHms(state.remainingSeconds)
        val strictSuffix = if (state.strictEnforced) " • Strict Mode On" else ""
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("${state.label.ifBlank { state.mode.label }} • $formatted")
            .setContentText("Distracting apps blocked$strictSuffix")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pending)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .build()
    }

    private fun sendCompletionNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val note = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Focus session complete")
            .setContentText("Your apps are now unblocked. Great work staying focused.")
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIFICATION_ID + 1, note)
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Vela Focus Timer",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Live countdown timer during study and work sessions"
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    override fun onDestroy() {
        tickerJob?.cancel()
        serviceScope.cancel()
        FocusOverlayManager.dismissOverlay(this)
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "vela_focus_timer"
        const val NOTIFICATION_ID = 4102
        const val ACTION_START = "com.example.action.START_FOCUS"
        const val ACTION_STOP = "com.example.action.STOP_FOCUS"

        fun start(context: Context) {
            val intent = Intent(context, FocusTimerService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching { context.startForegroundService(intent) }
            } else {
                runCatching { context.startService(intent) }
            }
        }

        fun stop(context: Context) {
            FocusOverlayManager.dismissOverlay(context)
            val intent = Intent(context, FocusTimerService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.stopService(intent) }
        }

        fun formatHms(totalSeconds: Long): String {
            val safe = totalSeconds.coerceAtLeast(0L)
            val h = safe / 3600
            val m = (safe % 3600) / 60
            val s = safe % 60
            return String.format("%02d:%02d:%02d", h, m, s)
        }
    }
}
