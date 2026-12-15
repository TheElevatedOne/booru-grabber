package io.github.theelevatedone.boorugrabber.monitor

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.theelevatedone.boorugrabber.App
import io.github.theelevatedone.boorugrabber.MainActivity
import io.github.theelevatedone.boorugrabber.R
import io.github.theelevatedone.boorugrabber.core.AppLog
import io.github.theelevatedone.boorugrabber.core.Image
import io.github.theelevatedone.boorugrabber.core.Monitor
import io.github.theelevatedone.boorugrabber.core.Page
import io.github.theelevatedone.boorugrabber.core.PageInformation
import io.github.theelevatedone.boorugrabber.core.Profile
import io.github.theelevatedone.boorugrabber.core.nowUtc
import io.github.theelevatedone.boorugrabber.download.DownloadService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

/** Checks monitors for new images (like the desktop MonitoringCenter). */
object MonitorChecker {
    private val mutex = Mutex()
    val checking = MutableStateFlow<String?>(null)

    suspend fun checkDue(context: Context) = check(context) { it.nextCheck() <= nowUtc() }

    suspend fun checkAll(context: Context) = check(context) { true }

    suspend fun checkOne(context: Context, id: String) = check(context) { it.id == id }

    private suspend fun check(context: Context, which: (Monitor) -> Boolean) = mutex.withLock {
        val profile = App.profile
        profile.load()
        for (m in profile.monitors.value.filter(which)) {
            checking.value = m.id
            try {
                checkMonitor(context, profile, m)
            } catch (e: Exception) {
                AppLog.log("Monitor '${m.query}' failed: ${e.message}", AppLog.Level.Error)
            }
        }
        checking.value = null
    }

    private suspend fun checkMonitor(context: Context, profile: Profile, m: Monitor) {
        val siteUrls = m.sites.ifEmpty { profile.selectedSites() }
        val sites = siteUrls.mapNotNull { profile.site(it) }
        if (sites.isEmpty()) return
        val limit = nowUtc().minusSeconds(m.delay.toLong())
        val lastSuccess = m.lastSuccess
        val perPage = profile.settings.getInt("limit", 20).toInt()
        val found = ArrayList<Image>()
        var count = 0
        var newImages = 0
        var state = ""
        var success = true
        for (site in sites) {
            var countRun = 0
            var newRun = 0
            var page = 1
            var last = PageInformation()
            var first = true
            while (first || m.download) {
                first = false
                val p = Page(profile, site, sites, m.query, page, perPage, m.postFilters, last = last)
                if (!p.load()) break
                val images = p.images
                countRun += images.size
                var newHere = 0
                for (img in images) {
                    val created = img.createdAt
                    val isNew = if (created != null) (lastSuccess == null || created > lastSuccess) && (m.delay <= 0 || created <= limit)
                    else lastSuccess == null
                    if (isNew) {
                        found.add(img)
                        newHere++
                    }
                }
                newRun += newHere
                if (!p.hasNext || newHere != images.size || images.isEmpty() || page >= 50) break
                last = p.pageInformation()
                page++
            }
            count += countRun
            newImages += newRun
            if (countRun == 0) AppLog.log("No results for monitor '${m.query}' on site '${site.name}'", AppLog.Level.Warning)
            val newState = if (countRun == 0) "empty" else if (newRun == 0) "finished" else "ok"
            state = if (state.isEmpty() || state == newState) newState else "mixed"
            success = success && countRun != 0
        }
        // The first check only takes note of what is there
        if (lastSuccess == null) {
            newImages = 0
            found.clear()
        }
        if (m.notify && newImages > 0) notify(context, m, newImages, count)
        if (m.download && found.isNotEmpty()) {
            App.queue.addImages(found, m.filenameOverride.ifEmpty { App.queue.defaultFilename() }, m.pathOverride.ifEmpty { App.queue.searchFolder(m.query.tags) })
            DownloadService.start(context)
        }
        profile.updateMonitor(m.id) {
            it.copy(
                lastCheck = limit, lastSuccess = if (success) limit else it.lastSuccess, lastState = state,
                cumulated = it.cumulated + newImages, preciseCumulated = it.preciseCumulated && (count == 1 || newImages < count),
            )
        }
        AppLog.log("Monitor '${m.query}': $newImages new image(s)", AppLog.Level.Info)
    }

    private fun notify(context: Context, m: Monitor, newImages: Int, count: Int) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= 33
        ) return
        val text = if (newImages < count) context.getString(R.string.monitor_new, newImages) else context.getString(R.string.monitor_new_more, newImages)
        val intent = PendingIntent.getActivity(
            context, m.id.hashCode(), Intent(context, MainActivity::class.java).putExtra("search", m.query.toString()).putExtra("sites", m.sites.toTypedArray()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(context, App.CHANNEL_MONITORS)
            .setSmallIcon(R.drawable.ic_stat_monitor)
            .setContentTitle(m.query.toString())
            .setContentText(text)
            .setContentIntent(intent)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(m.id.hashCode(), n)
        } catch (e: SecurityException) {
        }
    }
}

class MonitorWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        MonitorChecker.checkDue(applicationContext)
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val minutes = App.profile.settings.getInt("Monitoring/workerInterval", 60).coerceAtLeast(15)
            val req = PeriodicWorkRequestBuilder<MonitorWorker>(minutes, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("monitors", ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}
