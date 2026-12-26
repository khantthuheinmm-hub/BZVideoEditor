package com.example.batchvideoeditor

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
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.util.UnstableApi

@androidx.annotation.OptIn(UnstableApi::class)
class ExportForegroundService : Service() {
    data class ExportUpdate(val status: String, val progress: Int, val exporting: Boolean)

    companion object {
        @Volatile
        var latestUpdate = ExportUpdate("Select videos and configure any optional overlays.", 0, false)
            private set
        @Volatile
        var hasUpdate = false
            private set

        const val ACTION_START = "com.example.batchvideoeditor.START_EXPORT"
        const val ACTION_CANCEL = "com.example.batchvideoeditor.CANCEL_EXPORT"
        const val BROADCAST_UPDATE = "com.example.batchvideoeditor.EXPORT_UPDATE"

        const val EXTRA_VIDEOS = "videos"
        const val EXTRA_LOGO_URI = "logo_uri"
        const val EXTRA_LOGO_ENABLED = "logo_enabled"
        const val EXTRA_LOGO_POSITION = "logo_position"
        const val EXTRA_LOGO_SCALE = "logo_scale"

        const val EXTRA_INTRO_OUTRO_PHOTO_URI = "intro_outro_photo_uri"
        const val EXTRA_INTRO_OUTRO_POSITION = "intro_outro_position"
        const val EXTRA_INTRO_OUTRO_DURATION = "intro_outro_duration"

        const val EXTRA_TICKER_ENABLED = "ticker_enabled"
        const val EXTRA_TICKER_TEXT = "ticker_text"
        const val EXTRA_TICKER_DIRECTION = "ticker_direction"
        const val EXTRA_TICKER_POSITION = "ticker_position"
        const val EXTRA_TICKER_REPEAT = "ticker_repeat"
        const val EXTRA_TICKER_REPEAT_COUNT = "ticker_repeat_count"
        const val EXTRA_TICKER_INTERVAL = "ticker_interval"
        const val EXTRA_TICKER_COLOR = "ticker_color"
        const val EXTRA_TICKER_STYLE = "ticker_style"

        const val EXTRA_WATERMARK_ENABLED = "watermark_enabled"
        const val EXTRA_WATERMARK_TEXT = "watermark_text"
        const val EXTRA_WATERMARK_SIZE = "watermark_size"
        const val EXTRA_WATERMARK_MOTION = "watermark_motion"
        const val EXTRA_WATERMARK_FIXED_POSITION = "watermark_fixed_position"
        const val EXTRA_WATERMARK_REPEAT = "watermark_repeat"
        const val EXTRA_WATERMARK_OPACITY = "watermark_opacity"

        const val EXTRA_OUTPUT_FPS = "output_fps"
        const val EXTRA_OUTPUT_RESOLUTION = "output_resolution"
        const val EXTRA_STATUS = "status"
        const val EXTRA_PROGRESS = "progress"
        const val EXTRA_EXPORTING = "exporting"

        private const val CHANNEL_ID = "bz_video_export"
        private const val NOTIFICATION_ID = 501
        private const val WAKE_LOCK_TIMEOUT = 12L * 60L * 60L * 1000L
        private const val MAX_FAILURE_REPORT_CHARS = 12000
    }

    private var exportManager: BatchExportManager? = null
    private var exportWakeLock: PowerManager.WakeLock? = null
    private var lastNotificationProgress = -1
    private var stoppedBySystemTimeLimit = false

    private val failureMessages = mutableListOf<String>()

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        when (intent?.action) {

            ACTION_CANCEL -> {
                if (exportManager == null) stopSelf() else exportManager?.cancel()
                return START_NOT_STICKY
            }

            ACTION_START -> {

                if (exportManager != null) {
                    return START_NOT_STICKY
                }

                stoppedBySystemTimeLimit = false

                val serviceType = when {
                    Build.VERSION.SDK_INT >= 35 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
                    Build.VERSION.SDK_INT >= 29 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    else -> 0
                }
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    buildNotification(
                        "Preparing export...",
                        0,
                        true
                    ),
                    serviceType
                )

                acquireExportWakeLock()

                startExport(intent)
            }
        }

        return START_NOT_STICKY
    }

    private fun acquireExportWakeLock() {

        if (exportWakeLock?.isHeld == true) return

        val powerManager =
            getSystemService(Context.POWER_SERVICE) as PowerManager

        exportWakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "$packageName:VideoExport"
        ).apply {

            setReferenceCounted(false)
            acquire(WAKE_LOCK_TIMEOUT)
        }
    }

    private fun releaseExportWakeLock() {

        try {

            exportWakeLock?.let {
                if (it.isHeld) {
                    it.release()
                }
            }

        } catch (_: RuntimeException) {

        } finally {

            exportWakeLock = null
        }
    }

    private fun startExport(intent: Intent) {

        val videos = getUriList(intent)

        if (videos.isEmpty()) {
            finishWithMessage("No videos selected.")
            return
        }

        val selectedFps = when (
            intent.getIntExtra(EXTRA_OUTPUT_FPS, 0)
        ) {
            30 -> 30
            60 -> 60
            else -> 0
        }

        val selectedResolution = when (
            intent.getStringExtra(EXTRA_OUTPUT_RESOLUTION)
        ) {
            "1080p" -> "1080p"
            "720p" -> "720p"
            else -> "Original"
        }

        val config = VideoOverlayConfig(

            logoUri = getUri(intent, EXTRA_LOGO_URI),

            logoEnabled = intent.getBooleanExtra(
                EXTRA_LOGO_ENABLED,
                false
            ),

            logoPosition = intent.getStringExtra(
                EXTRA_LOGO_POSITION
            ) ?: "Top right",

            logoScalePercent = intent.getFloatExtra(
                EXTRA_LOGO_SCALE,
                12f
            ),

            introOutroPhotoUri = getUri(
                intent,
                EXTRA_INTRO_OUTRO_PHOTO_URI
            ),

            introOutroPosition = intent.getStringExtra(
                EXTRA_INTRO_OUTRO_POSITION
            ) ?: "Off",

            introOutroDurationSeconds = intent.getIntExtra(
                EXTRA_INTRO_OUTRO_DURATION,
                5
            ),

            tickerEnabled = intent.getBooleanExtra(
                EXTRA_TICKER_ENABLED,
                false
            ),

            tickerText = intent.getStringExtra(
                EXTRA_TICKER_TEXT
            ) ?: "",

            tickerDirection = intent.getStringExtra(
                EXTRA_TICKER_DIRECTION
            ) ?: "Right to left",

            tickerPosition = intent.getStringExtra(
                EXTRA_TICKER_POSITION
            ) ?: "Bottom",

            tickerRepeatSeconds = intent.getFloatExtra(
                EXTRA_TICKER_REPEAT,
                20f
            ),

            tickerRepeatCount = intent.getIntExtra(
                EXTRA_TICKER_REPEAT_COUNT,
                0
            ),

            tickerIntervalSeconds = intent.getIntExtra(
                EXTRA_TICKER_INTERVAL,
                5
            ).toFloat(),

            tickerColor = intent.getIntExtra(
                EXTRA_TICKER_COLOR,
                android.graphics.Color.WHITE
            ),

            tickerStyle = intent.getStringExtra(
                EXTRA_TICKER_STYLE
            ) ?: "Background",

            watermarkEnabled = intent.getBooleanExtra(
                EXTRA_WATERMARK_ENABLED,
                false
            ),

            watermarkText = intent.getStringExtra(
                EXTRA_WATERMARK_TEXT
            ) ?: "",

            watermarkSizePercent = intent.getFloatExtra(
                EXTRA_WATERMARK_SIZE,
                4f
            ),

            watermarkMotion = intent.getStringExtra(
                EXTRA_WATERMARK_MOTION
            ) ?: "Bounce",

            watermarkFixedPosition = intent.getStringExtra(
                EXTRA_WATERMARK_FIXED_POSITION
            ) ?: "Bottom right",

            watermarkRepeatSeconds = intent.getFloatExtra(
                EXTRA_WATERMARK_REPEAT,
                5f
            ),

            watermarkOpacityPercent = intent.getFloatExtra(
                EXTRA_WATERMARK_OPACITY,
                75f
            ).coerceIn(0f, 100f),

            outputResolution = selectedResolution
        )

        lastNotificationProgress = -1
        failureMessages.clear()

        val fpsLabel = when (selectedFps) {
            30 -> "30 FPS"
            60 -> "60 FPS"
            else -> "Original FPS"
        }

        sendUpdate(
            "Starting export: ${videos.size} video(s) • $fpsLabel • $selectedResolution",
            0,
            true
        )

        exportManager = BatchExportManager(
            context = applicationContext,
            overlayConfig = config,
            outputFrameRate = selectedFps,

            callback = object : BatchExportManager.Callback {

                override fun onBatchStarted(total: Int) {

                    updateNotification(
                        "Export started • 0%",
                        0,
                        true
                    )

                    sendUpdate(
                        "Export started: $total video(s) • 0%",
                        0,
                        true
                    )
                }

                override fun onVideoStarted(
                    index: Int,
                    total: Int,
                    source: Uri
                ) {

                    val batchProgress = (
                        ((index - 1).coerceAtLeast(0) * 100) / total
                    ).coerceIn(0, 99)

                    lastNotificationProgress = batchProgress

                    val message =
                        "Exporting video $index of $total • Batch $batchProgress%"

                    updateNotification(
                        message,
                        batchProgress,
                        true
                    )

                    sendUpdate(
                        message,
                        batchProgress,
                        true
                    )
                }

                override fun onProgress(
                    index: Int,
                    total: Int,
                    percent: Int
                ) {

                    val value = percent.coerceIn(0, 99)

                    if (value != lastNotificationProgress) {

                        lastNotificationProgress = value

                        val message =
                            "Exporting video $index of $total • Batch $value%"

                        updateNotification(
                            message,
                            value,
                            true
                        )

                        sendUpdate(
                            message,
                            value,
                            true
                        )
                    }
                }

                override fun onVideoSaved(
                    index: Int,
                    total: Int,
                    savedUri: Uri
                ) {

                    val value = ((index * 100) / total)
                        .coerceIn(0, 100)

                    lastNotificationProgress = value

                    val message =
                        "Saved video $index of $total • Batch $value%"

                    updateNotification(
                        message,
                        value,
                        true
                    )

                    sendUpdate(
                        message,
                        value,
                        true
                    )
                }

                override fun onVideoFailed(
                    index: Int,
                    total: Int,
                    message: String
                ) {

                    val fullMessage =
                        "Video $index of $total:\n$message"

                    failureMessages.add(fullMessage)

                    val value = ((index * 100) / total)
                        .coerceIn(0, 99)

                    lastNotificationProgress = value

                    val notificationText =
                        "Video $index failed • Batch $value%"

                    updateNotification(
                        notificationText,
                        value,
                        true
                    )

                    sendUpdate(
                        "EXPORT ERROR\n$fullMessage",
                        value,
                        true
                    )
                }

                override fun onBatchFinished(
                    successCount: Int,
                    failedCount: Int,
                    cancelled: Boolean
                ) {

                    val summary = when {

                        stoppedBySystemTimeLimit ->
                            "Export stopped by Android media-processing time limit • " +
                                "Saved: $successCount • Failed: $failedCount"

                        cancelled ->
                            "Export cancelled • Saved: $successCount • Failed: $failedCount"

                        else ->
                            "Export completed • Saved: $successCount • Failed: $failedCount"
                    }

                    val allFailureDetails =
                        if (failureMessages.isNotEmpty()) {

                            failureMessages.joinToString(
                                separator = "\n\n--------------------\n\n"
                            )

                        } else {
                            ""
                        }

                    val boundedFailureDetails =
                        allFailureDetails.take(
                            MAX_FAILURE_REPORT_CHARS
                        )

                    val appMessage =
                        if (failureMessages.isNotEmpty()) {

                            buildString {

                                append(summary)
                                append("\n\nFAILURE DETAILS")
                                append("\n")
                                append(boundedFailureDetails)

                                if (
                                    allFailureDetails.length >
                                    MAX_FAILURE_REPORT_CHARS
                                ) {

                                    append(
                                        "\n\n[Additional error details were omitted from this report.]"
                                    )
                                }
                            }

                        } else {
                            summary
                        }

                    sendUpdate(
                        appMessage,
                        100,
                        false
                    )

                    val notificationMessage =
                        if (failedCount > 0) {

                            "$summary • Open app for error details"

                        } else {
                            summary
                        }

                    val manager = getSystemService(
                        Context.NOTIFICATION_SERVICE
                    ) as NotificationManager

                    if (NotificationManagerCompat.from(this@ExportForegroundService).areNotificationsEnabled()) {
                        manager.notify(
                            NOTIFICATION_ID,
                            buildNotification(notificationMessage, 100, false)
                        )
                    }

                    exportManager?.release()
                    exportManager = null

                    releaseExportWakeLock()

                    if (Build.VERSION.SDK_INT >= 24) {

                        stopForeground(
                            STOP_FOREGROUND_DETACH
                        )

                    } else {

                        @Suppress("DEPRECATION")
                        stopForeground(false)
                    }

                    stopSelf()
                }
            }
        )

        exportManager?.start(videos)
    }

    private fun getUriList(intent: Intent): List<Uri> {

        val result =
            if (Build.VERSION.SDK_INT >= 33) {

                intent.getParcelableArrayListExtra(
                    EXTRA_VIDEOS,
                    Uri::class.java
                )

            } else {

                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra<Uri>(
                    EXTRA_VIDEOS
                )
            }

        return result ?: emptyList()
    }

    private fun getUri(
        intent: Intent,
        key: String
    ): Uri? {

        return if (Build.VERSION.SDK_INT >= 33) {

            intent.getParcelableExtra(
                key,
                Uri::class.java
            )

        } else {

            @Suppress("DEPRECATION")
            intent.getParcelableExtra(key)
        }
    }

    private fun createNotificationChannel() {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

            val channel = NotificationChannel(
                CHANNEL_ID,
                "Video Export",
                NotificationManager.IMPORTANCE_LOW
            ).apply {

                description = "Shows video export progress"
                setShowBadge(false)
            }

            val manager = getSystemService(
                Context.NOTIFICATION_SERVICE
            ) as NotificationManager

            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(
        message: String,
        progress: Int,
        ongoing: Boolean
    ): Notification {

        val cancelIntent = Intent(
            this,
            ExportForegroundService::class.java
        ).apply {

            action = ACTION_CANCEL
        }

        val cancelPendingIntent = PendingIntent.getService(
            this,
            701,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )

        val openApp = PendingIntent.getActivity(
            this, 702,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(
            this,
            CHANNEL_ID
        )
            .setSmallIcon(
                android.R.drawable.stat_sys_upload
            )
            .setContentTitle("BZ Video Logo Editor")
            .setContentIntent(openApp)
            .setContentText(message)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (ongoing) {

            builder.setProgress(
                100,
                progress.coerceIn(0, 100),
                false
            )

            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Cancel",
                cancelPendingIntent
            )

        } else {

            builder.setProgress(
                0,
                0,
                false
            )

            builder.setAutoCancel(true)
        }

        return builder.build()
    }

    private fun updateNotification(
        message: String,
        progress: Int,
        ongoing: Boolean
    ) {

        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) return
        val manager = getSystemService(
            Context.NOTIFICATION_SERVICE
        ) as NotificationManager

        manager.notify(
            NOTIFICATION_ID,
            buildNotification(
                message,
                progress,
                ongoing
            )
        )
    }

    private fun sendUpdate(
        message: String,
        progress: Int,
        exporting: Boolean
    ) {

        val update = ExportUpdate(message, progress.coerceIn(0, 100), exporting)
        if (latestUpdate.exporting != exporting || !exporting) EditorSessionStore.saveUpdate(this, update)
        latestUpdate = update
        hasUpdate = true
        val intent = Intent(
            BROADCAST_UPDATE
        ).apply {

            setPackage(packageName)

            putExtra(
                EXTRA_STATUS,
                message
            )

            putExtra(
                EXTRA_PROGRESS,
                progress
            )

            putExtra(
                EXTRA_EXPORTING,
                exporting
            )
        }

        sendBroadcast(intent)
    }

    private fun finishWithMessage(message: String) {

        sendUpdate(
            message,
            0,
            false
        )

        releaseExportWakeLock()

        stopForeground(true)

        stopSelf()
    }

    @androidx.annotation.RequiresApi(35)
    override fun onTimeout(
        startId: Int,
        fgsType: Int
    ) {

        stoppedBySystemTimeLimit = true

        exportManager?.cancel()

        if (exportManager == null) {

            finishWithMessage(
                "Export stopped by Android media-processing time limit."
            )
        }

        stopSelf(startId)
    }

    override fun onDestroy() {
        // A service can be destroyed outside the normal batch-finished callback
        // (for example after a system stop). Release codec, overlay and coroutine
        // resources instead of leaving the manager referenced by the service.
        exportManager?.release()
        exportManager = null
        releaseExportWakeLock()
        if (latestUpdate.exporting) {
            sendUpdate("Export stopped before the batch completed.", latestUpdate.progress, false)
        }
        super.onDestroy()
    }
}
