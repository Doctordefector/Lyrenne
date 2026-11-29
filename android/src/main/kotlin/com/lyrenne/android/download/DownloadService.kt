package com.lyrenne.android.download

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
import com.lyrenne.android.MainActivity
import com.lyrenne.android.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Keeps Lyrenne alive while the download queue drains, with one quiet progress notification, and
 * stops itself the moment the queue is empty or everything left has failed. The downloading
 * itself is [Downloads]; this only tells Android the work is wanted.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        }
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, ID, notification(0, 0, -1f), type)
        scope.launch {
            Downloads.active.collectLatest { active ->
                val working = active.values.filter { it.status !is DownloadStatus.Failed }
                if (working.isEmpty()) {
                    ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@collectLatest
                }
                val running = working.mapNotNull { (it.status as? DownloadStatus.Running)?.progress?.takeIf { p -> p >= 0 } }
                manager.notify(ID, notification(working.size, Downloads.done.value.size, running.average().toFloat().takeIf { running.isNotEmpty() } ?: -1f))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL_ALL) Downloads.cancelAll()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        running = false
        super.onDestroy()
    }

    private fun notification(left: Int, done: Int, progress: Float) = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_lyrenne)
        .setContentTitle(if (left > 0) "Downloading $left ${if (left == 1) "song" else "songs"}" else "Downloads")
        .setContentText(if (done > 0) "$done on this phone" else null)
        .setProgress(100, (progress.coerceAtLeast(0f) * 100).toInt(), progress < 0)
        .setOngoing(true)
        .setSilent(true)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .addAction(
            0, "Cancel all",
            PendingIntent.getService(this, 1, Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL_ALL), PendingIntent.FLAG_IMMUTABLE),
        )
        .build()

    companion object {
        private const val CHANNEL = "downloads"
        private const val ID = 4201
        private const val ACTION_CANCEL_ALL = "com.lyrenne.android.CANCEL_DOWNLOADS"
        @Volatile private var running = false

        /**
         * Asks for the service if it is not up. Android refuses a foreground service started from
         * the background (a queue restored while only playback is running); the downloads then
         * still run for as long as the process lives, which is the best that is allowed.
         */
        fun ensureRunning(context: Context) {
            if (running) return
            try {
                androidx.core.content.ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
                running = true
            } catch (e: Exception) {
                Timber.i("Downloads: no foreground service now (${e.message}); working in the app")
            }
        }
    }
}
