@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.example.batchvideoeditor

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BatchExportManager(
    context: Context,
    private val callback: Callback,
    private val overlayConfig: VideoOverlayConfig = VideoOverlayConfig()
) {

    interface Callback {
        fun onBatchStarted(total: Int)

        fun onVideoStarted(
            index: Int,
            total: Int,
            source: Uri
        )

        fun onProgress(
            index: Int,
            total: Int,
            percent: Int
        )

        fun onVideoSaved(
            index: Int,
            total: Int,
            savedUri: Uri
        )

        fun onVideoFailed(
            index: Int,
            total: Int,
            message: String
        )

        fun onBatchFinished(
            successCount: Int,
            failedCount: Int,
            cancelled: Boolean
        )
    }

    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate
    )

    private var transformer: Transformer? = null
    private var activeOverlayFactory: VideoOverlayFactory? = null
    private var progressJob: Job? = null

    private var sources: List<Uri> = emptyList()
    private var currentIndex = 0
    private var successCount = 0
    private var failedCount = 0
    private var cancelled = false
    private var finished = false
    private var currentOutput: File? = null

    fun start(videoUris: List<Uri>) {
        if (finished || transformer != null || videoUris.isEmpty()) {
            return
        }

        sources = videoUris.take(100)

        currentIndex = 0
        successCount = 0
        failedCount = 0
        cancelled = false
        finished = false

        callback.onBatchStarted(sources.size)

        exportNext()
    }

    fun cancel() {
        if (finished) return

        cancelled = true

        progressJob?.cancel()

        transformer?.cancel()
        transformer = null

        activeOverlayFactory?.close()
        activeOverlayFactory = null

        currentOutput?.delete()
        currentOutput = null

        finishBatch()
    }

    private fun describeError(error: Throwable): String {
        val details = mutableListOf<String>()

        var current: Throwable? = error
        var depth = 0

        while (current != null && depth < 5) {
            val name = current.javaClass.simpleName.ifBlank {
                current.javaClass.name
            }

            val message = current.message?.trim()

            details += if (message.isNullOrBlank()) {
                name
            } else {
                "$name: $message"
            }

            current = current.cause
            depth++
        }

        return details.joinToString(" <- ").take(1800)
    }

    private fun createIntroOutroPhotoItem(
        photoUri: Uri,
        durationMs: Long
    ): EditedMediaItem {

        val imageMediaItem = MediaItem.Builder()
            .setUri(photoUri)
            .setImageDurationMs(durationMs)
            .build()

        return EditedMediaItem.Builder(imageMediaItem)
            .setFrameRate(30)
            .build()
    }

    private fun exportNext() {
        if (finished) return

        if (cancelled || currentIndex >= sources.size) {
            finishBatch()
            return
        }

        val index = currentIndex + 1
        val source = sources[currentIndex]

        callback.onVideoStarted(
            index,
            sources.size,
            source
        )

        val output = File(
            appContext.cacheDir,
            "bz_export_${System.currentTimeMillis()}_$index.mp4"
        )

        currentOutput = output

        val listener = object : Transformer.Listener {

            override fun onCompleted(
                composition: Composition,
                exportResult: ExportResult
            ) {
                if (finished || cancelled) return

                progressJob?.cancel()
                transformer = null

                activeOverlayFactory?.close()
                activeOverlayFactory = null

                scope.launch {
                    try {
                        val saved = withContext(Dispatchers.IO) {
                            saveToGallery(output, index)
                        }

                        if (finished || cancelled) {
                            return@launch
                        }

                        successCount++

                        callback.onVideoSaved(
                            index,
                            sources.size,
                            saved
                        )

                    } catch (error: Exception) {

                        if (finished || cancelled) {
                            return@launch
                        }

                        Log.e(
                            "BZVideoExport",
                            "Failed to save exported video $index",
                            error
                        )

                        failedCount++

                        callback.onVideoFailed(
                            index,
                            sources.size,
                            describeError(error)
                        )

                    } finally {

                        output.delete()

                        if (currentOutput == output) {
                            currentOutput = null
                        }

                        if (!finished && !cancelled) {
                            currentIndex++
                            exportNext()
                        }
                    }
                }
            }

            override fun onError(
                composition: Composition,
                exportResult: ExportResult,
                exportException: ExportException
            ) {
                if (finished || cancelled) return

                progressJob?.cancel()
                transformer = null

                activeOverlayFactory?.close()
                activeOverlayFactory = null

                output.delete()

                if (currentOutput == output) {
                    currentOutput = null
                }

                Log.e(
                    "BZVideoExport",
                    "Media3 export for video $index failed",
                    exportException
                )

                failedCount++

                callback.onVideoFailed(
                    index,
                    sources.size,
                    describeError(exportException)
                )

                currentIndex++

                exportNext()
            }
        }

        try {

            activeOverlayFactory = VideoOverlayFactory.create(
                appContext,
                overlayConfig
            )

            // Existing video with logo, scrolling text and watermark.
            val editedItem = EditedMediaItem.Builder(
                MediaItem.fromUri(source)
            )
                .setEffects(
                    activeOverlayFactory!!.asMedia3Effects()
                )
                .build()

            val newTransformer = Transformer.Builder(appContext)
                .addListener(listener)
                .build()

            transformer = newTransformer

            val photoUri = overlayConfig.introOutroPhotoUri
            val photoPosition = overlayConfig.introOutroPosition

            val useIntroOutro =
                photoUri != null && photoPosition != "Off"

            if (!useIntroOutro) {

                // Original export method when intro/outro is disabled.
                newTransformer.start(
                    editedItem,
                    output.absolutePath
                )

            } else {

                val durationMs =
                    overlayConfig.introOutroDurationSeconds
                        .coerceIn(1, 15) * 1000L

                val sequenceItems = mutableListOf<EditedMediaItem>()

                // Add photo at the beginning.
                if (
                    photoPosition == "Start" ||
                    photoPosition == "Both"
                ) {
                    sequenceItems.add(
                        createIntroOutroPhotoItem(
                            photoUri!!,
                            durationMs
                        )
                    )
                }

                // Add the original video with its overlays.
                sequenceItems.add(editedItem)

                // Add photo at the end.
                if (
                    photoPosition == "End" ||
                    photoPosition == "Both"
                ) {
                    sequenceItems.add(
                        createIntroOutroPhotoItem(
                            photoUri!!,
                            durationMs
                        )
                    )
                }

                val sequence =
                    EditedMediaItemSequence.withAudioAndVideoFrom(
                        sequenceItems
                    )

                val composition = Composition.Builder(
                    sequence
                ).build()

                newTransformer.start(
                    composition,
                    output.absolutePath
                )
            }

            watchProgress(
                newTransformer,
                index
            )

        } catch (error: Exception) {

            Log.e(
                "BZVideoExport",
                "Could not start export for video $index",
                error
            )

            transformer = null

            activeOverlayFactory?.close()
            activeOverlayFactory = null

            output.delete()
            currentOutput = null

            failedCount++

            callback.onVideoFailed(
                index,
                sources.size,
                describeError(error)
            )

            currentIndex++

            exportNext()
        }
    }

    private fun watchProgress(
        activeTransformer: Transformer,
        index: Int
    ) {
        progressJob?.cancel()

        progressJob = scope.launch {

            val holder = ProgressHolder()

            while (
                isActive &&
                transformer === activeTransformer &&
                !cancelled &&
                !finished
            ) {

                val state = activeTransformer.getProgress(holder)

                if (
                    state == Transformer.PROGRESS_STATE_AVAILABLE
                ) {
                    callback.onProgress(
                        index,
                        sources.size,
                        holder.progress.coerceIn(0, 100)
                    )
                }

                delay(400)
            }
        }
    }

    private fun saveToGallery(
        file: File,
        index: Int
    ): Uri {

        if (!file.exists() || file.length() <= 0L) {
            throw IllegalStateException(
                "Exported file is empty."
            )
        }

        val stamp = SimpleDateFormat(
            "yyyyMMdd_HHmmss",
            Locale.US
        ).format(Date())

        val values = ContentValues().apply {

            put(
                MediaStore.Video.Media.DISPLAY_NAME,
                "BZVideo_${stamp}_$index.mp4"
            )

            put(
                MediaStore.Video.Media.MIME_TYPE,
                "video/mp4"
            )

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {

                put(
                    MediaStore.Video.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_MOVIES + "/BZVideoEditor"
                )

                put(
                    MediaStore.Video.Media.IS_PENDING,
                    1
                )
            }
        }

        val collection =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {

                MediaStore.Video.Media.getContentUri(
                    MediaStore.VOLUME_EXTERNAL_PRIMARY
                )

            } else {

                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }

        val destination = resolver.insert(
            collection,
            values
        ) ?: throw IllegalStateException(
            "Gallery could not create the output file."
        )

        try {

            resolver.openOutputStream(
                destination,
                "w"
            ).use { output ->

                if (output == null) {
                    throw IllegalStateException(
                        "Could not open Gallery output stream."
                    )
                }

                FileInputStream(file).use { input ->

                    val buffer = ByteArray(256 * 1024)

                    while (true) {

                        val bytesRead = input.read(buffer)

                        if (bytesRead < 0) break

                        output.write(
                            buffer,
                            0,
                            bytesRead
                        )
                    }

                    output.flush()
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {

                val completedValues = ContentValues().apply {
                    put(
                        MediaStore.Video.Media.IS_PENDING,
                        0
                    )
                }

                resolver.update(
                    destination,
                    completedValues,
                    null,
                    null
                )
            }

            return destination

        } catch (error: Exception) {

            resolver.delete(
                destination,
                null,
                null
            )

            throw error
        }
    }

    private fun finishBatch() {
        if (finished) return

        finished = true

        progressJob?.cancel()
        transformer = null

        activeOverlayFactory?.close()
        activeOverlayFactory = null

        currentOutput?.delete()
        currentOutput = null

        callback.onBatchFinished(
            successCount,
            failedCount,
            cancelled
        )
    }

    fun release() {

        if (!finished) {
            cancelled = true
            transformer?.cancel()
        }

        progressJob?.cancel()

        activeOverlayFactory?.close()
        activeOverlayFactory = null

        scope.cancel()

        currentOutput?.delete()
        currentOutput = null

        transformer = null
    }
}
