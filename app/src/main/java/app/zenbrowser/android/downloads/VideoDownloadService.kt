package app.zenbrowser.android.downloads

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.zenbrowser.android.BrowserApplication
import app.zenbrowser.android.data.DownloadEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Foreground service that keeps YouTube (yt-dlp) downloads alive when the browser is in the
 * background. It shows one ongoing notification with live progress and a Cancel action.
 *
 * Downloads run one at a time in the order they were started; the notification shows how many
 * are waiting. Cancel stops the download that is currently running and the next one begins.
 * Results are still recorded in the Room `downloads` table by [YtDlpDownloader], so the in-app
 * Downloads screen stays the source of truth.
 */
class VideoDownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueLock = Mutex()
    private val pending = AtomicInteger(0)
    private val activeRowId = AtomicLong(NO_ROW)
    private val doneNotificationId = AtomicInteger(DONE_NOTIFICATION_BASE)

    @Volatile private var running = false
    @Volatile private var cancelBeforeRowKnown = false
    @Volatile private var activeQualityLabel = ""
    @Volatile private var lastPercent = -1
    private var lastNotifyAt = 0L

    private val notificationManager: NotificationManager
        get() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private val downloader: YtDlpDownloader
        get() = (application as BrowserApplication).ytDlpDownloader

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> enqueue(intent)
            ACTION_CANCEL -> cancelCurrent()
            else -> {
                if (pending.get() == 0) {
                    promoteBrieflyAndStop()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // Never leave a yt-dlp process running without a notification to cancel it.
        activeRowId.get().takeIf { it != NO_ROW }?.let { downloader.cancel(it) }
        scope.cancel()
        super.onDestroy()
    }

    private fun promoteBrieflyAndStop() {
        ServiceCompat.startForeground(
            this,
            ONGOING_NOTIFICATION_ID,
            buildProgressNotification("", percent = -1, waiting = 0),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun enqueue(intent: Intent) {
        val video = videoFromIntent(intent)
        if (video == null) {
            if (pending.get() == 0) promoteBrieflyAndStop()
            return
        }

        val waiting = pending.incrementAndGet() - 1
        // Must be promoted to the foreground right away (Android allows only a few seconds).
        ServiceCompat.startForeground(
            this,
            ONGOING_NOTIFICATION_ID,
            buildProgressNotification(video.quality.label, percent = -1, waiting = waiting),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )

        scope.launch {
            try {
                queueLock.withLock { runDownload(video) }
            } finally {
                if (pending.decrementAndGet() == 0) {
                    // Service lifecycle calls belong on the main thread.
                    ContextCompat.getMainExecutor(this@VideoDownloadService).execute {
                        if (pending.get() == 0) {
                            ServiceCompat.stopForeground(
                                this@VideoDownloadService,
                                ServiceCompat.STOP_FOREGROUND_REMOVE
                            )
                            stopSelf()
                        }
                    }
                }
            }
        }
    }

    private suspend fun runDownload(video: DetectedVideo) {
        running = true
        cancelBeforeRowKnown = false
        activeRowId.set(NO_ROW)
        activeQualityLabel = video.quality.label
        lastPercent = -1
        updateOngoing(percent = -1, force = true)

        val result = try {
            downloader.download(
                video,
                onStarted = { rowId ->
                    activeRowId.set(rowId)
                    // The user may have tapped Cancel while the engine was still starting up.
                    if (cancelBeforeRowKnown) downloader.cancel(rowId)
                },
                onProgress = { percent -> updateOngoing(percent.toInt()) }
            )
        } finally {
            running = false
            activeRowId.set(NO_ROW)
        }

        result.fold(
            onSuccess = { postFinished(it) },
            onFailure = { error ->
                if (error !is DownloadCancelledException) postFailed(error.message)
            }
        )
    }

    private fun cancelCurrent() {
        if (!running) {
            if (pending.get() == 0) stopSelf()
            return
        }
        val rowId = activeRowId.get()
        if (rowId != NO_ROW) {
            downloader.cancel(rowId)
        } else {
            cancelBeforeRowKnown = true
        }
    }

    // --- Notifications -------------------------------------------------------------------

    private fun updateOngoing(percent: Int, force: Boolean = false) {
        val now = System.currentTimeMillis()
        // Android rate-limits notification updates; one per ~0.8s is plenty for a progress bar.
        if (!force && (percent == lastPercent || now - lastNotifyAt < 800)) return
        lastNotifyAt = now
        lastPercent = percent
        val waiting = (pending.get() - 1).coerceAtLeast(0)
        notificationManager.notify(
            ONGOING_NOTIFICATION_ID,
            buildProgressNotification(activeQualityLabel, percent, waiting)
        )
    }

    private fun buildProgressNotification(qualityLabel: String, percent: Int, waiting: Int): Notification {
        val indeterminate = percent < 0
        val text = buildString {
            append(qualityLabel)
            if (!indeterminate) append(" · ").append(percent.coerceIn(0, 100)).append('%')
            if (waiting > 0) append(" · ").append(waiting).append(" waiting")
        }
        val cancelIntent = PendingIntent.getService(
            this,
            REQUEST_CANCEL,
            Intent(this, VideoDownloadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading video")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setProgress(100, percent.coerceIn(0, 100), indeterminate)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelIntent)
        launcherPendingIntent()?.let { builder.setContentIntent(it) }
        return builder.build()
    }

    private fun postFinished(entity: DownloadEntity) {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Download complete")
            .setContentText(entity.filename)
            .setAutoCancel(true)
        val id = doneNotificationId.getAndIncrement()
        openFileIntent(entity, id)?.let { builder.setContentIntent(it) }
            ?: launcherPendingIntent()?.let { builder.setContentIntent(it) }
        notificationManager.notify(id, builder.build())
    }

    private fun postFailed(message: String?) {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Video download failed")
            .setContentText(message?.takeIf { it.isNotBlank() } ?: "Something went wrong.")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(message?.takeIf { it.isNotBlank() } ?: "Something went wrong.")
            )
            .setAutoCancel(true)
        launcherPendingIntent()?.let { builder.setContentIntent(it) }
        notificationManager.notify(doneNotificationId.getAndIncrement(), builder.build())
    }

    private fun openFileIntent(entity: DownloadEntity, requestCode: Int): PendingIntent? {
        // Only content:// URIs are ever handed to other apps, matching the rest of the app.
        val uri = entity.localUri.takeIf { it.startsWith("content://") }?.let { Uri.parse(it) } ?: return null
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, entity.mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return PendingIntent.getActivity(
            this,
            requestCode,
            view,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun launcherPendingIntent(): PendingIntent? {
        val launch = packageManager.getLaunchIntentForPackage(packageName) ?: return null
        return PendingIntent.getActivity(
            this,
            REQUEST_OPEN_APP,
            launch,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Video downloads",
            NotificationManager.IMPORTANCE_LOW
        ).apply { description = "Progress and results of YouTube video downloads" }
        notificationManager.createNotificationChannel(channel)
    }

    private fun videoFromIntent(intent: Intent): DetectedVideo? {
        val url = intent.getStringExtra(EXTRA_URL) ?: return null
        // Re-validate: only single YouTube video URLs are ever accepted.
        val base = VideoDetector.detectPlatformPage(url) ?: return null
        val quality = VideoQuality.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_QUALITY) }
            ?: VideoQuality.P720
        return base.copy(quality = quality)
    }

    companion object {
        const val ACTION_START = "app.zenbrowser.android.action.START_VIDEO_DOWNLOAD"
        const val ACTION_CANCEL = "app.zenbrowser.android.action.CANCEL_VIDEO_DOWNLOAD"

        private const val EXTRA_URL = "url"
        private const val EXTRA_QUALITY = "quality"
        private const val CHANNEL_ID = "video_downloads"
        private const val ONGOING_NOTIFICATION_ID = 4101
        private const val DONE_NOTIFICATION_BASE = 4200
        private const val REQUEST_CANCEL = 1
        private const val REQUEST_OPEN_APP = 2
        private const val NO_ROW = -1L

        /** Starts (or queues) a YouTube download in the foreground service. */
        fun start(context: Context, video: DetectedVideo) {
            val intent = Intent(context, VideoDownloadService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_URL, video.url)
                .putExtra(EXTRA_QUALITY, video.quality.name)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
