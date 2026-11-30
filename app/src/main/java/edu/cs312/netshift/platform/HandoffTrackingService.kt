package edu.cs312.netshift.platform

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import edu.cs312.netshift.NetShiftApplication
import edu.cs312.netshift.R
import edu.cs312.netshift.measurement.HandoffTrackingController
import edu.cs312.netshift.measurement.TrackingState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * User-started foreground service that keeps one [HandoffTrackingController] session alive in the
 * background. It owns no tracking logic: it shows the notification, starts/stops the controller, and
 * shuts itself down when the session becomes idle (stop, timeout, or the network source ending).
 * START_NOT_STICKY: it is never restarted automatically. Start it from a visible Activity only.
 */
class HandoffTrackingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateJob: Job? = null

    private val controller: HandoffTrackingController
        get() = (application as NetShiftApplication).container.handoffTrackingController

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                controller.stop()
                // No state collector means this instance never started tracking: nothing else will end it.
                if (stateJob == null) stopSelf()
            }
            else -> startTracking()
        }
        return START_NOT_STICKY
    }

    private fun startTracking() {
        // Must come first: the platform kills the app if startForeground is late.
        enterForeground(buildNotification(controller.state.value))
        controller.start() // no-op when a session is already active
        if (stateJob == null) {
            stateJob = scope.launch {
                controller.state.collect { state ->
                    when (state) {
                        is TrackingState.Tracking -> notificationManager().notify(NOTIFICATION_ID, buildNotification(state))
                        TrackingState.Idle -> shutDown()
                    }
                }
            }
        }
    }

    // The special-use type constant is API 34, but its value is what API 29-33 accept for this manifest flag too.
    @SuppressLint("InlinedApi")
    private fun enterForeground(notification: Notification) {
        createChannel()
        if (Build.VERSION.SDK_INT >= 29) {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun shutDown() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stateJob = null
        scope.cancel()
        // Destroyed while tracking (system or app teardown): end the session so no collector keeps running.
        controller.stop()
        super.onDestroy()
    }

    private fun notificationManager() = getSystemService(NotificationManager::class.java)

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Handoff tracking", NotificationManager.IMPORTANCE_LOW)
        channel.description = "Shown while NetShift is logging network switches"
        channel.setShowBadge(false)
        notificationManager().createNotificationChannel(channel)
    }

    private fun buildNotification(state: TrackingState): Notification {
        val stopIntent = PendingIntent.getService(
            this,
            REQUEST_STOP,
            Intent(this, HandoffTrackingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_handoff)
            .setContentTitle("NetShift is tracking network handoffs")
            .setContentText("Logging Wi-Fi and mobile data switches on this phone")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Stop", stopIntent)
        packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            builder.setContentIntent(
                PendingIntent.getActivity(this, REQUEST_OPEN, launch, PendingIntent.FLAG_IMMUTABLE),
            )
        }
        if (state is TrackingState.Tracking) {
            builder.setShowWhen(true)
                .setWhen(state.endsAtEpochMs)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
        }
        return builder.build()
    }

    companion object {
        const val ACTION_START = "edu.cs312.netshift.action.START_HANDOFF_TRACKING"
        const val ACTION_STOP = "edu.cs312.netshift.action.STOP_HANDOFF_TRACKING"
        private const val CHANNEL_ID = "handoff_tracking"
        private const val NOTIFICATION_ID = 1001
        private const val REQUEST_STOP = 1
        private const val REQUEST_OPEN = 2

        /** Call only while an Activity is visible (background-start limits). Notification permission is the caller's job. */
        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, HandoffTrackingService::class.java).setAction(ACTION_START),
            )
        }

        fun stop(context: Context) {
            context.startService(Intent(context, HandoffTrackingService::class.java).setAction(ACTION_STOP))
        }
    }
}
