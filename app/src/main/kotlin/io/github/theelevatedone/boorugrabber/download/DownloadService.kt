package io.github.theelevatedone.boorugrabber.download

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import io.github.theelevatedone.boorugrabber.App
import io.github.theelevatedone.boorugrabber.MainActivity
import io.github.theelevatedone.boorugrabber.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Foreground service that runs the download queue, with a progress notification. */
class DownloadService : LifecycleService() {
    private var job: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_PAUSE) {
            App.queue.pause()
            return START_NOT_STICKY
        }
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, build(this),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        )
        if (job?.isActive != true) {
            job = lifecycleScope.launch(kotlinx.coroutines.Dispatchers.Default) {
                App.profile.load()
                App.queue.run()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
                notifyFinished()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        App.queue.pause()
        stopSelf()
    }

    private fun notifyFinished() {
        val q = App.queue
        val done = q.singles.value.count { it.status == ItemStatus.Done } + q.groups.value.sumOf { it.counters.downloaded }
        val failed = q.singles.value.count { it.status == ItemStatus.Failed } + q.groups.value.count { it.status == ItemStatus.Failed }
        val n = NotificationCompat.Builder(this, App.CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(getString(R.string.downloads_finished))
            .setContentText(if (failed > 0) getString(R.string.downloads_summary_failed, done, failed) else getString(R.string.downloads_summary, done))
            .setContentIntent(openApp(this))
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_DONE_ID, n)
    }

    companion object {
        private const val NOTIFICATION_ID = 1
        private const val NOTIFICATION_DONE_ID = 2
        private const val ACTION_PAUSE = "pause"
        private var lastUpdate = 0L

        fun start(context: Context) {
            io.github.theelevatedone.boorugrabber.ui.components.BatteryPrompt.maybeAsk(context)
            ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
        }

        fun pause(context: Context) = App.queue.pause()

        private fun openApp(context: Context) = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).putExtra("tab", "downloads"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        fun build(context: Context): Notification {
            val q = App.queue
            val active = q.active.value.values.toList()
            val pending = q.pendingCount
            val group = q.groups.value.firstOrNull { it.status == ItemStatus.Running }
            val b = NotificationCompat.Builder(context, App.CHANNEL_DOWNLOADS)
                .setSmallIcon(R.drawable.ic_stat_download)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openApp(context))
                .addAction(0, context.getString(R.string.pause), PendingIntent.getService(
                    context, 1, Intent(context, DownloadService::class.java).setAction(ACTION_PAUSE), PendingIntent.FLAG_IMMUTABLE
                ))
            if (group != null) {
                b.setContentTitle(group.title)
                b.setContentText(context.getString(R.string.group_progress, group.processed, maxOf(group.found, group.processed)))
                b.setProgress(maxOf(1, group.total), group.processed, false)
            } else {
                b.setContentTitle(context.getString(R.string.downloading_n, pending))
                val a = active.firstOrNull()
                if (a != null) {
                    b.setContentText(a.title)
                    if (a.total > 0) b.setProgress(100, (a.done * 100 / a.total).toInt(), false) else b.setProgress(0, 0, true)
                }
            }
            return b.build()
        }

        /** Refreshes the notification (throttled) */
        fun update(context: Context) {
            val now = System.currentTimeMillis()
            if (now - lastUpdate < 500) return
            lastUpdate = now
            if (!App.queue.running.value) return
            try {
                context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(context))
            } catch (e: SecurityException) {
            }
        }
    }
}
