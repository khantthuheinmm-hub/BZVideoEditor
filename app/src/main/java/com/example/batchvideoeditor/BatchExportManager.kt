@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.example.batchvideoeditor

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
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
import kotlin.math.min

class BatchExportManager(
    context: Context,
    private val callback: Callback,
    private val overlayConfig: VideoOverlayConfig = VideoOverlayConfig(),
    private val outputFrameRate: Int = 0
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
    private var normalizedPhotoFile: File? = null

    // 0 = Original, 30 = 30 FPS, 60 = 60 FPS
    private val selectedFrameRate = when (outputFrameRate) {
        30 -> 30
        60 -> 60
        else -> 0
    }

    // ---------------------------------------------------------
    // START BATCH
    // ---------------------------------------------------------

    fun start(videoUris: List<Uri>) {
        if (
            finished ||
            transformer != null ||
            videoUris.isEmpty()
        ) {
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

    // ---------------------------------------------------------
    // CANCEL
    // ---------------------------------------------------------

    fun cancel() {
        if (finished) return

        cancelled = true

        progressJob?.cancel()
        progressJob = null

        transformer?.cancel()
        transformer = null

        activeOverlayFactory?.close()
        activeOverlayFactory = null

        currentOutput?.delete()
        currentOutput = null

        cleanupNormalizedPhoto()
        finishBatch()
    }

    // ---------------------------------------------------------
    // ERROR DESCRIPTION
    // ---------------------------------------------------------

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

    // ---------------------------------------------------------
    // VIDEO DIMENSIONS
    // ---------------------------------------------------------

    private fun getVideoDimensions(
        videoUri: Uri
    ): Pair<Int, Int> {
        val retriever = MediaMetadataRetriever()

        try {
            retriever.setDataSource(appContext, videoUri)

            val width = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH
            )?.toIntOrNull() ?: 0

            val height = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT
            )?.toIntOrNull() ?: 0

            val rotation = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION
            )?.toIntOrNull() ?: 0

            if (width <= 0 || height <= 0) {
                throw IllegalStateException(
                    "Could not read the original video resolution."
                )
            }

            return if (
                rotation == 90 ||
                rotation == 270 ||
                rotation == -90 ||
                rotation == -270
            ) {
                Pair(height, width)
            } else {
                Pair(width, height)
            }

        } finally {
            retriever.release()
        }
    }

    // ---------------------------------------------------------
    // VIDEO TRACK DURATION
    // ---------------------------------------------------------

    /**
     * Read the actual video track duration.
     *
     * Some source files have an audio track that is longer
     * than the video track. We clip the source to the video
     * track duration to avoid an audio-only tail.
     */

    private fun getVideoTrackDurationMs(
        videoUri: Uri
    ): Long {
        val extractor = MediaExtractor()

        try {
            extractor.setDataSource(
                appContext,
                videoUri,
                emptyMap()
            )

            for (trackIndex in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(trackIndex)

                val mime = format.getString(
                    MediaFormat.KEY_MIME
                ) ?: continue

                if (
                    mime.startsWith("video/") &&
                    format.containsKey(MediaFormat.KEY_DURATION)
                ) {
                    val durationUs = format.getLong(
                        MediaFormat.KEY_DURATION
                    )

                    if (durationUs > 0L) {
                        return (durationUs / 1000L)
                            .coerceAtLeast(1L)
                    }
                }
            }

        } catch (error: Exception) {
            Log.w(
                "BZVideoExport",
                "Could not read video track duration.",
                error
            )
        } finally {
            try {
                extractor.release()
            } catch (_: Exception) {
            }
        }

        return 0L
    }

    // ---------------------------------------------------------
    // SYNCHRONIZED MEDIA ITEM
    // ---------------------------------------------------------

    private fun createSynchronizedMediaItem(
        videoUri: Uri
    ): MediaItem {
        val durationMs = getVideoTrackDurationMs(videoUri)

        val builder = MediaItem.Builder()
            .setUri(videoUri)

        if (durationMs > 0L) {
            builder.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setEndPositionMs(durationMs)
                    .build()
            )
        }

        return builder.build()
    }

    // ---------------------------------------------------------
    // RESOLUTION MATCHED INTRO / OUTRO PHOTO
    // ---------------------------------------------------------

    private fun createResolutionMatchedPhoto(
        targetWidth: Int,
        targetHeight: Int,
        photoUri: Uri,
        index: Int
    ): File {

        val bounds = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }

        resolver.openInputStream(photoUri).use { input ->
            if (input == null) {
                throw IllegalStateException(
                    "Could not open the selected photo."
                )
            }

            BitmapFactory.decodeStream(
                input,
                null,
                bounds
            )
        }

        if (
            bounds.outWidth <= 0 ||
            bounds.outHeight <= 0
        ) {
            throw IllegalStateException(
                "The selected photo could not be decoded."
            )
        }

        val sampleOptions = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(
                bounds.outWidth,
                bounds.outHeight,
                targetWidth,
                targetHeight
            )

            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        val decodedBitmap = resolver.openInputStream(photoUri).use {
            if (it == null) {
                throw IllegalStateException(
                    "Could not read the selected photo."
                )
            }

            BitmapFactory.decodeStream(
                it,
                null,
                sampleOptions
            )
        } ?: throw IllegalStateException(
            "Could not decode the selected photo."
        )

        var outputBitmap: Bitmap? = null
        var outputFile: File? = null

        try {
            outputBitmap = Bitmap.createBitmap(
                targetWidth,
                targetHeight,
                Bitmap.Config.ARGB_8888
            )

            val canvas = Canvas(outputBitmap)
            canvas.drawColor(Color.BLACK)

            val scale = min(
                targetWidth.toFloat() / decodedBitmap.width,
                targetHeight.toFloat() / decodedBitmap.height
            )

            val drawWidth = decodedBitmap.width * scale
            val drawHeight = decodedBitmap.height * scale

            val left = (targetWidth - drawWidth) / 2f
            val top = (targetHeight - drawHeight) / 2f

            val destination = RectF(
                left,
                top,
                left + drawWidth,
                top + drawHeight
            )

            val paint = Paint(
                Paint.ANTI_ALIAS_FLAG or
                    Paint.FILTER_BITMAP_FLAG
            )

            canvas.drawBitmap(
                decodedBitmap,
                null,
                destination,
                paint
            )

            outputFile = File.createTempFile(
                "bz_intro_outro_${index}_",
                ".jpg",
                appContext.cacheDir
            )

            val saved = outputFile.outputStream().use { stream ->
                outputBitmap.compress(
                    Bitmap.CompressFormat.JPEG,
                    95,
                    stream
                )
            }

            if (!saved || outputFile.length() <= 0L) {
                throw IllegalStateException(
                    "Could not create the resolution-matched photo."
                )
            }

            return outputFile

        } catch (error: Exception) {
            outputFile?.delete()
            throw error

        } finally {
            if (!decodedBitmap.isRecycled) {
                decodedBitmap.recycle()
            }

            outputBitmap?.let {
                if (!it.isRecycled) {
                    it.recycle()
                }
            }
        }
    }

    // ---------------------------------------------------------
    // BITMAP SAMPLE SIZE
    // ---------------------------------------------------------

    private fun calculateInSampleSize(
        sourceWidth: Int,
        sourceHeight: Int,
        targetWidth: Int,
        targetHeight: Int
    ): Int {

        var sampleSize = 1

        val halfWidth = sourceWidth / 2
        val halfHeight = sourceHeight / 2

        while (
            halfWidth / sampleSize >= targetWidth &&
            halfHeight / sampleSize >= targetHeight
        ) {
            sampleSize *= 2
        }

        return sampleSize.coerceAtLeast(1)
    }

    // ---------------------------------------------------------
    // INTRO / OUTRO MEDIA ITEM
    // ---------------------------------------------------------

    private fun createIntroOutroPhotoItem(
        photoFile: File,
        durationMs: Long
    ): EditedMediaItem {

        val imageMediaItem = MediaItem.Builder()
            .setUri(Uri.fromFile(photoFile))
            .setImageDurationMs(durationMs)
            .build()

        val imageFrameRate = if (selectedFrameRate == 0) {
            30
        } else {
            selectedFrameRate
        }

        return EditedMediaItem.Builder(imageMediaItem)
            .setFrameRate(imageFrameRate)
            .build()
    }

    // ---------------------------------------------------------
    // CLEANUP PHOTO
    // ---------------------------------------------------------

    private fun cleanupNormalizedPhoto() {
        normalizedPhotoFile?.let {
            if (it.exists()) {
                it.delete()
            }
        }

        normalizedPhotoFile = null
    }

    // ---------------------------------------------------------
    // EXPORT NEXT VIDEO
    // ---------------------------------------------------------

    private fun exportNext() {
        if (finished) return

        if (
            cancelled ||
            currentIndex >= sources.size
        ) {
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

            // -------------------------------------------------
            // EXPORT COMPLETED
            // -------------------------------------------------

            override fun onCompleted(
                composition: Composition,
                exportResult: ExportResult
            ) {
                if (finished || cancelled) return

                progressJob?.cancel()
                progressJob = null

                transformer = null

                activeOverlayFactory?.close()
                activeOverlayFactory = null

                cleanupNormalizedPhoto()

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

            // -------------------------------------------------
            // EXPORT ERROR
            // -------------------------------------------------

            override fun onError(
                composition: Composition,
                exportResult: ExportResult,
                exportException: ExportException
            ) {
                if (finished || cancelled) return

                progressJob?.cancel()
                progressJob = null

                transformer = null

                activeOverlayFactory?.close()
                activeOverlayFactory = null

                cleanupNormalizedPhoto()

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

        // -----------------------------------------------------
        // START EXPORT
        // -----------------------------------------------------

        try {
            val (videoWidth, videoHeight) =
                getVideoDimensions(source)

            // Create overlay using actual video dimensions.
            activeOverlayFactory = VideoOverlayFactory.create(
                context = appContext,
                config = overlayConfig,
                videoWidth = videoWidth,
                videoHeight = videoHeight
            )

            // Create source item with synchronized duration.
            val editedBuilder = EditedMediaItem.Builder(
                createSynchronizedMediaItem(source)
            )
                .setEffects(
                    activeOverlayFactory!!.asMedia3Effects()
                )

            // Original = do not force an FPS limit.
            // 30 / 60 = set the requested maximum frame rate.
            if (selectedFrameRate > 0) {
                editedBuilder.setFrameRate(selectedFrameRate)
            }

            val editedItem = editedBuilder.build()

            // H.264 video + AAC audio output.
            val newTransformer = Transformer.Builder(appContext)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(listener)
                .build()

            transformer = newTransformer

            // -------------------------------------------------
            // INTRO / OUTRO SETTINGS
            // -------------------------------------------------

            val photoUri = overlayConfig.introOutroPhotoUri
            val photoPosition = overlayConfig.introOutroPosition

            val useIntroOutro =
                photoUri != null && photoPosition != "Off"

            // -------------------------------------------------
            // NORMAL EXPORT
            // -------------------------------------------------

            if (!useIntroOutro) {
                newTransformer.start(
                    editedItem,
                    output.absolutePath
                )

            } else {

                val durationMs =
                    overlayConfig.introOutroDurationSeconds
                        .coerceIn(1, 15) * 1000L

                val matchedPhoto = createResolutionMatchedPhoto(
                    targetWidth = videoWidth,
                    targetHeight = videoHeight,
                    photoUri = photoUri!!,
                    index = index
                )

                normalizedPhotoFile = matchedPhoto

                val sequenceItems =
                    mutableListOf<EditedMediaItem>()

                // INTRO
                if (
                    photoPosition == "Start" ||
                    photoPosition == "Both"
                ) {
                    sequenceItems.add(
                        createIntroOutroPhotoItem(
                            matchedPhoto,
                            durationMs
                        )
                    )
                }

                // ORIGINAL VIDEO
                sequenceItems.add(editedItem)

                // OUTRO
                if (
                    photoPosition == "End" ||
                    photoPosition == "Both"
                ) {
                    sequenceItems.add(
                        createIntroOutroPhotoItem(
                            matchedPhoto,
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

            progressJob?.cancel()
            progressJob = null

            transformer = null

            activeOverlayFactory?.close()
            activeOverlayFactory = null

            cleanupNormalizedPhoto()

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

    // ---------------------------------------------------------
    // EXPORT PROGRESS
    // ---------------------------------------------------------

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

    // ---------------------------------------------------------
    // SAVE VIDEO TO GALLERY
    // ---------------------------------------------------------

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

    // ---------------------------------------------------------
    // FINISH BATCH
    // ---------------------------------------------------------

    private fun finishBatch() {
        if (finished) return

        finished = true

        progressJob?.cancel()
        progressJob = null

        transformer = null

        activeOverlayFactory?.close()
        activeOverlayFactory = null

        cleanupNormalizedPhoto()

        currentOutput?.delete()
        currentOutput = null

        callback.onBatchFinished(
            successCount,
            failedCount,
            cancelled
        )
    }

    // ---------------------------------------------------------
    // RELEASE
    // ---------------------------------------------------------

    fun release() {
        if (!finished) {
            cancelled = true
            transformer?.cancel()
        }

        progressJob?.cancel()
        progressJob = null

        activeOverlayFactory?.close()
        activeOverlayFactory = null

        cleanupNormalizedPhoto()

        scope.cancel()

        currentOutput?.delete()
        currentOutput = null

        transformer = null
    }
}
