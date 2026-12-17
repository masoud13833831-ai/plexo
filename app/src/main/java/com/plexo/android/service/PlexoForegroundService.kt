package com.plexo.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.plexo.android.MainActivity
import com.plexo.android.PlexoApp
import com.plexo.android.R
import com.plexo.android.data.model.formatSpeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground service keeping DualNetworkController and LocalBondingProxy alive
 * while showing live combined speed in the user's selected SpeedUnit (MB/s or Mbps).
 */
class PlexoForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var notificationJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as PlexoApp

        if (intent?.action == ACTION_STOP) {
            app.proxy.stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        startForeground(NOTIFICATION_ID, buildNotification("Starting proxy...", "Initializing Wi-Fi + Cellular"))

        serviceScope.launch {
            val settings = app.settingsRepository.settingsFlow.first()
            app.networkController.updateCellularDataCapMb(settings.cellularDataCapMb)
            app.networkController.startMonitoring()
            app.proxy.start(settings)
            startNotificationUpdater(app)
        }

        return START_STICKY
    }

    private fun startNotificationUpdater(app: PlexoApp) {
        notificationJob?.cancel()
        notificationJob = serviceScope.launch {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            while (isActive) {
                val netState = app.networkController.state.value
                val proxyStatus = app.proxy.status.value
                val unit = app.settingsRepository.settingsFlow.first().speedUnit
                val title = "Plexo • ${formatSpeed(netState.combinedBytesPerSec, unit)} combined"
                val content = buildString {
                    if (proxyStatus.isRunning) {
                        append("Proxy ${proxyStatus.address} | ")
                    }
                    append("Wi-Fi ${formatSpeed(netState.wifi.currentBytesPerSec, unit)} • ")
                    if (netState.cellularCapReached) {
                        append("Cell PAUSED (cap)")
                    } else {
                        append("Cell ${formatSpeed(netState.cellular.currentBytesPerSec, unit)}")
                    }
                }
                nm.notify(NOTIFICATION_ID, buildNotification(title, content))
                delay(1_000L)
            }
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, PlexoForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(0, getString(R.string.action_stop), stopPending)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        notificationJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "plexo_bonding_channel"
        const val NOTIFICATION_ID = 4201
        const val ACTION_START = "com.plexo.android.action.START_PROXY"
        const val ACTION_STOP = "com.plexo.android.action.STOP_PROXY"

        fun start(context: Context) {
            val intent = Intent(context, PlexoForegroundService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, PlexoForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
