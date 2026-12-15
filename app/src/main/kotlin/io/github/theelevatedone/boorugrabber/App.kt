package io.github.theelevatedone.boorugrabber

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.gif.AnimatedImageDecoder
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import io.github.theelevatedone.boorugrabber.core.Profile
import io.github.theelevatedone.boorugrabber.download.DownloadQueue
import io.github.theelevatedone.boorugrabber.download.DownloadService
import io.github.theelevatedone.boorugrabber.monitor.MonitorWorker
import io.github.theelevatedone.boorugrabber.net.CloudflareSolver
import io.github.theelevatedone.boorugrabber.net.Net
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        instance = this
        CloudflareSolver.init(this)
        profile = Profile(this)
        queue = DownloadQueue(profile)
        queue.onStateChanged = { DownloadService.update(this) }
        createChannels()
        scope.launch {
            profile.load()
            MonitorWorker.schedule(this@App)
        }
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_DOWNLOADS, getString(R.string.channel_downloads), NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_MONITORS, getString(R.string.channel_monitors), NotificationManager.IMPORTANCE_DEFAULT))
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = { Net.mediaClient }))
            add(AnimatedImageDecoder.Factory())
        }
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.25).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("images")).maxSizeBytes(512L * 1024 * 1024).build() }
        .crossfade(true)
        .build()

    companion object {
        const val CHANNEL_DOWNLOADS = "downloads"
        const val CHANNEL_MONITORS = "monitors"
        lateinit var instance: App
            private set
        lateinit var profile: Profile
            private set
        lateinit var queue: DownloadQueue
            private set
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}
