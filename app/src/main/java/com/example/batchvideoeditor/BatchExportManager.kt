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
import android.os.StatFs
import android.provider.MediaStore
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Clock
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.min

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class BatchExportManager(
    context: Context,
    private val callback: Callback,
    private val overlayConfig: VideoOverlayConfig = VideoOverlayConfig(),
    private val outputFrameRate: Int = 0
) {
    interface Callback {
        fun onBatchStarted(total: Int)
        fun onVideoStarted(index: Int, total: Int, source: Uri)
        // percent is the whole batch percentage, not only the current video.
        fun onProgress(index: Int, total: Int, percent: Int)
        fun onVideoSaved(index: Int, total: Int, savedUri: Uri)
        fun onVideoFailed(index: Int, total: Int, message: String)
        fun onBatchFinished(successCount: Int, failedCount: Int, cancelled: Boolean)
    }

    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var transformer: Transformer? = null
    private var activeOverlayFactory: VideoOverlayFactory? = null
    private var progressJob: Job? = null
    private var nextVideoJob: Job? = null
    private var preparationJob: Job? = null
    private var saveJob: Job? = null

    private var sources: List<Uri> = emptyList()
    private var currentIndex = 0
    private var successCount = 0
    private var failedCount = 0
    private var cancelled = false
    private var finished = false
    private var currentOutput: File? = null
    private var normalizedPhotoFile: File? = null

    private val selectedFrameRate = when (outputFrameRate) {
        30 -> 30
        60 -> 60
        else -> 0
    }

    fun start(videoUris: List<Uri>) {
        if (finished || transformer != null || videoUris.isEmpty()) return
        sources = videoUris.take(100)
        currentIndex = 0
        successCount = 0
        failedCount = 0
        cancelled = false
        finished = false
        nextVideoJob?.cancel()
        nextVideoJob = null
        callback.onBatchStarted(sources.size)
        exportNext()
    }

    fun cancel() {
        if (finished) return
        cancelled = true
        preparationJob?.cancel()
        preparationJob = null
        saveJob?.cancel()
        saveJob = null
        nextVideoJob?.cancel()
        nextVideoJob = null
        progressJob?.cancel()
        progressJob = null
        try {
            transformer?.cancel()
        } catch (error: Exception) {
            Log.w("BZVideoExport", "Error while cancelling Transformer.", error)
        }
        transformer = null
        activeOverlayFactory?.close()
        activeOverlayFactory = null
        currentOutput?.delete()
        currentOutput = null
        cleanupNormalizedPhoto()
        finishBatch()
    }

    private fun describeError(error: Throwable): String {
        val details = mutableListOf<String>()
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 7) {
            val name = current.javaClass.simpleName.ifBlank { current.javaClass.name }
            val message = current.message?.trim()
            details += if (message.isNullOrBlank()) name else "$name: $message"
            current = current.cause
            depth++
        }
        return details.joinToString(" <- ").take(2400)
    }

    private fun scheduleNextVideo() {
        if (finished || cancelled) return
        nextVideoJob?.cancel()
        nextVideoJob = scope.launch {
            // Give Media3/MediaCodec time to finish releasing the previous decoder
            // before creating the next Transformer on affected devices.
            delay(750)
            if (!finished && !cancelled) {
                currentIndex++
                exportNext()
            }
        }
    }

    private fun getVideoDimensions(videoUri: Uri): Pair<Int, Int> {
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
                throw IllegalStateException("Could not read the original video resolution.")
            }
            return if (rotation == 90 || rotation == 270 || rotation == -90 || rotation == -270) {
                Pair(height, width)
            } else {
                Pair(width, height)
            }
        } finally {
            retriever.release()
        }
    }

    private fun getVideoTrackDurationMs(videoUri: Uri): Long {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(appContext, videoUri, emptyMap())
            for (trackIndex in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(trackIndex)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") && format.containsKey(MediaFormat.KEY_DURATION)) {
                    val durationUs = format.getLong(MediaFormat.KEY_DURATION)
                    if (durationUs > 0L) return (durationUs / 1000L).coerceAtLeast(1L)
                }
            }
        } catch (error: Exception) {
            Log.w("BZVideoExport", "Could not read video track duration.", error)
        } finally {
            try { extractor.release() } catch (_: Exception) {}
        }
        return 0L
    }

    private fun getSourceFrameRate(videoUri: Uri): Int {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(appContext, videoUri, emptyMap())
            for (trackIndex in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(trackIndex)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("video/")) continue

                if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                    return format.getInteger(MediaFormat.KEY_FRAME_RATE)
                        .coerceIn(1, 120)
                }
            }
        } catch (error: Exception) {
            Log.w("BZVideoExport", "Could not read source frame rate.", error)
        } finally {
            try { extractor.release() } catch (_: Exception) {}
        }
        return 30
    }

    private fun createHighQualityEncoderFactory(
        sourceWidth: Int,
        sourceHeight: Int,
        sourceFrameRate: Int
    ): DefaultEncoderFactory {
        val safeWidth = sourceWidth.coerceAtLeast(1)
        val safeHeight = sourceHeight.coerceAtLeast(1)

        val sourceShortSide = min(safeWidth, safeHeight)

        val outputShortSide = ExportSettingsMath.targetShortSide(safeWidth, safeHeight, overlayConfig.outputResolution)
        val scale = outputShortSide.toDouble() / sourceShortSide.toDouble()
        val outputWidth = (safeWidth * scale).toLong().coerceAtLeast(1L)
        val outputHeight = (safeHeight * scale).toLong().coerceAtLeast(1L)

        val fps = if (selectedFrameRate > 0) {
            selectedFrameRate
        } else {
            sourceFrameRate.coerceIn(1, 120)
        }

        // Keep the existing high-quality output encoder configuration.
        val requestedBitrate = (
            outputWidth * outputHeight * fps * 0.18
        ).toLong().coerceIn(4_000_000L, 50_000_000L).toInt()

        Log.i(
            "BZVideoExport",
            "Encoder request: ${outputWidth}x${outputHeight}, " +
                "${fps}fps, ${requestedBitrate / 1_000_000f}Mbps"
        )

        val videoSettings = VideoEncoderSettings.Builder()
            .setBitrate(requestedBitrate)
            .build()

        return DefaultEncoderFactory.Builder(appContext)
            .setRequestedVideoEncoderSettings(videoSettings)
            .build()
    }

    private fun createDecoderAssetLoaderFactory(useSoftwareDecoder: Boolean): DefaultAssetLoaderFactory {
        // First attempt uses Android/Media3's default codec selection (normally
        // hardware-accelerated where supported). If a codec-related export fails,
        // the same source is retried once with software decoding.
        val selector = if (useSoftwareDecoder) {
            MediaCodecSelector.PREFER_SOFTWARE
        } else {
            MediaCodecSelector.DEFAULT
        }
        val decoderFactory = DefaultDecoderFactory.Builder(appContext)
            .setMediaCodecSelector(selector)
            .setEnableDecoderFallback(true)
            .build()

        return DefaultAssetLoaderFactory(
            appContext,
            decoderFactory,
            Clock.DEFAULT,
            null
        )
    }

    private fun createSynchronizedMediaItem(videoUri: Uri): MediaItem {
        val durationMs = getVideoTrackDurationMs(videoUri)
        val builder = MediaItem.Builder().setUri(videoUri)
        if (durationMs > 0L) {
            builder.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setEndPositionMs(durationMs)
                    .build()
            )
        }
        return builder.build()
    }

    private fun createResolutionMatchedPhoto(
        targetWidth: Int,
        targetHeight: Int,
        photoUri: Uri,
        index: Int
    ): File {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(photoUri).use { input ->
            if (input == null) throw IllegalStateException("Could not open the selected photo.")
            BitmapFactory.decodeStream(input, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IllegalStateException("The selected photo could not be decoded.")
        }

        val sampleOptions = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(
                bounds.outWidth, bounds.outHeight, targetWidth, targetHeight
            )
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decodedBitmap = resolver.openInputStream(photoUri).use {
            if (it == null) throw IllegalStateException("Could not read the selected photo.")
            BitmapFactory.decodeStream(it, null, sampleOptions)
        } ?: throw IllegalStateException("Could not decode the selected photo.")

        var outputBitmap: Bitmap? = null
        var outputFile: File? = null
        try {
            outputBitmap = Bitmap.createBitmap(
                targetWidth, targetHeight, Bitmap.Config.ARGB_8888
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
            val destination = RectF(left, top, left + drawWidth, top + drawHeight)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(decodedBitmap, null, destination, paint)

            outputFile = File.createTempFile(
                "bz_intro_outro_${index}_", ".jpg", appContext.cacheDir
            )
            val saved = outputFile.outputStream().use { stream ->
                outputBitmap.compress(Bitmap.CompressFormat.JPEG, 95, stream)
            }
            if (!saved || outputFile.length() <= 0L) {
                throw IllegalStateException("Could not create the resolution-matched photo.")
            }
            return outputFile
        } catch (error: Exception) {
            outputFile?.delete()
            throw error
        } finally {
            if (!decodedBitmap.isRecycled) decodedBitmap.recycle()
            outputBitmap?.let { if (!it.isRecycled) it.recycle() }
        }
    }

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

    private fun createIntroOutroPhotoItem(photoFile: File, durationMs: Long): EditedMediaItem {
        val imageMediaItem = MediaItem.Builder()
            .setUri(Uri.fromFile(photoFile))
            .setImageDurationMs(durationMs)
            .build()
        val imageFrameRate = if (selectedFrameRate == 0) 30 else selectedFrameRate
        return EditedMediaItem.Builder(imageMediaItem)
            .setFrameRate(imageFrameRate)
            .build()
    }

    private fun cleanupNormalizedPhoto() {
        normalizedPhotoFile?.let { if (it.exists()) it.delete() }
        normalizedPhotoFile = null
    }

    private fun batchProgress(index: Int, videoPercent: Int): Int {
        return ExportSettingsMath.batchProgress(index, sources.size, videoPercent)
    }

    /**
     * Basic preflight before allocating MediaCodec resources.
     * The export output is first written to cacheDir and then copied to MediaStore,
     * so keep a safety margin for both the temporary file and the final copy.
     */
    private fun validateSourceAndStorage(
        videoUri: Uri,
        sourceWidth: Int,
        sourceHeight: Int,
        sourceFrameRate: Int
    ) {
        var sourceBytes = -1L
        resolver.openAssetFileDescriptor(videoUri, "r").use { descriptor ->
            if (descriptor == null) {
                throw IllegalStateException("Source video cannot be opened. Re-select this video.")
            }
            sourceBytes = descriptor.length
        }
        if (sourceBytes > 0L) {
            Log.i("BZVideoExport", "Source size: $sourceBytes bytes")
        }

        val durationMs = getVideoTrackDurationMs(videoUri)
        val sourceShortSide = min(sourceWidth, sourceHeight).coerceAtLeast(1)
        val outputShortSide = ExportSettingsMath.targetShortSide(sourceWidth, sourceHeight, overlayConfig.outputResolution)
        val scale = outputShortSide.toDouble() / sourceShortSide.toDouble()
        val outputWidth = (sourceWidth * scale).toLong().coerceAtLeast(1L)
        val outputHeight = (sourceHeight * scale).toLong().coerceAtLeast(1L)
        val fps = if (selectedFrameRate > 0) selectedFrameRate else sourceFrameRate.coerceIn(1, 120)
        val bitrate = (outputWidth * outputHeight * fps * 0.18)
            .toLong().coerceIn(4_000_000L, 50_000_000L)

        // The current pipeline writes a temporary MP4 and then copies it to
        // MediaStore. Both copies coexist during the copy, so reserve an
        // estimated two-output-size budget plus a fixed safety margin.
        val safetyMargin = 256L * 1024L * 1024L
        val estimatedOutputBytes = if (durationMs > 0L) {
            val seconds = durationMs / 1000.0
            (seconds * bitrate.toDouble() / 8.0 * 1.20)
                .toLong()
                .coerceAtLeast(0L)
        } else {
            0L
        }
        val requiredBytes = if (estimatedOutputBytes > 0L) {
            (estimatedOutputBytes.coerceAtMost(Long.MAX_VALUE / 2) * 2L)
                .let { if (it > Long.MAX_VALUE - safetyMargin) Long.MAX_VALUE else it + safetyMargin }
        } else {
            safetyMargin
        }
        val availableBytes = StatFs(appContext.cacheDir.absolutePath).availableBytes
        if (availableBytes < requiredBytes) {
            val availableMb = availableBytes / (1024L * 1024L)
            val requiredMb = requiredBytes / (1024L * 1024L)
            throw IllegalStateException(
                "Insufficient free storage for a safe export. " +
                    "Estimated required space: ${requiredMb} MB; available: ${availableMb} MB. " +
                    "Free storage and retry."
            )
        }
    }

    private fun isRetryableDecoderFailure(error: Throwable): Boolean {
        val messages = buildString {
            var cause: Throwable? = error
            var depth = 0
            while (cause != null && depth < 8) {
                append(' ')
                append(cause.javaClass.name)
                append(' ')
                append(cause.message.orEmpty())
                cause = cause.cause
                depth++
            }
        }.lowercase(Locale.US)
        return listOf(
            "mediacodecvideorenderer", "decoder", "decoding", "c2.qti.avc.decoder",
            "no output sample", "output sample", "timed out", "timeout",
            "decoderinitializationexception", "decoding_failed"
        ).any(messages::contains)
    }

    private fun scheduleSoftwareRetry() {
        if (finished || cancelled) return
        nextVideoJob?.cancel()
        nextVideoJob = scope.launch {
            // Allow the failed codec instance to finish teardown before retrying.
            delay(1500)
            if (!finished && !cancelled) exportNext(useSoftwareDecoder = true)
        }
    }

    private fun exportNext(useSoftwareDecoder: Boolean = false) {
        if (finished) return
        if (cancelled || currentIndex >= sources.size) {
            finishBatch()
            return
        }

        val index = currentIndex + 1
        val source = sources[currentIndex]
        callback.onVideoStarted(index, sources.size, source)

        val output = File(
            appContext.cacheDir,
            "bz_export_${System.currentTimeMillis()}_${UUID.randomUUID()}.mp4"
        )
        currentOutput = output

        var terminalCallbackReceived = false
        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                if (finished || cancelled || terminalCallbackReceived) return
                terminalCallbackReceived = true
                progressJob?.cancel()
                progressJob = null
                transformer = null
                activeOverlayFactory?.close()
                activeOverlayFactory = null
                cleanupNormalizedPhoto()

                saveJob = scope.launch {
                    try {
                        val saved = withContext(Dispatchers.IO) {
                            saveToGallery(output, index)
                        }
                        if (finished || cancelled) return@launch
                        successCount++
                        callback.onVideoSaved(index, sources.size, saved)
                    } catch (error: Exception) {
                        if (finished || cancelled) return@launch
                        Log.e("BZVideoExport", "Failed to save exported video $index", error)
                        failedCount++
                        callback.onVideoFailed(index, sources.size, describeError(error))
                    } finally {
                        output.delete()
                        if (currentOutput == output) currentOutput = null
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
                if (finished || cancelled || terminalCallbackReceived) return
                terminalCallbackReceived = true
                progressJob?.cancel()
                progressJob = null

                // Explicitly cancel the failed Transformer before another one is
                // created. The callback guard above prevents a cancellation callback
                // from counting the same video twice.
                val failedTransformer = transformer
                transformer = null
                try {
                    failedTransformer?.cancel()
                } catch (cancelError: Exception) {
                    Log.w(
                        "BZVideoExport",
                        "Could not cancel failed Transformer for video $index.",
                        cancelError
                    )
                }

                activeOverlayFactory?.close()
                activeOverlayFactory = null
                cleanupNormalizedPhoto()
                output.delete()
                if (currentOutput == output) currentOutput = null

                Log.e(
                    "BZVideoExport",
                    "Media3 export for video $index failed",
                    exportException
                )
                if (!useSoftwareDecoder && isRetryableDecoderFailure(exportException)) {
                    Log.w(
                        "BZVideoExport",
                        "Default decoder/stall failure for video $index; retrying once with software decoding.",
                        exportException
                    )
                    scheduleSoftwareRetry()
                    return
                }

                failedCount++
                callback.onVideoFailed(
                    index,
                    sources.size,
                    describeError(exportException)
                )

                // Do not start another Transformer directly inside onError().
                // A short release window reduces overlapping codec teardown/startup.
                scheduleNextVideo()
            }
        }

        preparationJob = scope.launch {
            var preparedPhoto: File? = null
            try {
                // Read source metadata and estimate temporary + final output storage
                // before allocating MediaCodec resources.
                val (videoWidth, videoHeight, sourceFrameRate) = withContext(Dispatchers.IO) {
                    val (width, height) = getVideoDimensions(source)
                    val fps = getSourceFrameRate(source)
                    validateSourceAndStorage(source, width, height, fps)
                    Triple(width, height, fps)
                }

                activeOverlayFactory = VideoOverlayFactory.create(
                    context = appContext,
                    config = overlayConfig,
                    videoWidth = videoWidth,
                    videoHeight = videoHeight
                )

                val editedBuilder = EditedMediaItem.Builder(createSynchronizedMediaItem(source))
                val overlayFactory = activeOverlayFactory
                    ?: throw IllegalStateException("Could not initialize video effects.")

                if (overlayFactory.hasVideoEffects()) {
                    editedBuilder.setEffects(overlayFactory.asMedia3Effects())
                }

                if (selectedFrameRate > 0) editedBuilder.setFrameRate(selectedFrameRate)
                val editedItem = editedBuilder.build()

                val encoderFactory = createHighQualityEncoderFactory(
                    sourceWidth = videoWidth,
                    sourceHeight = videoHeight,
                    sourceFrameRate = sourceFrameRate
                )

                val newTransformer = Transformer.Builder(appContext)
                    .setAssetLoaderFactory(createDecoderAssetLoaderFactory(useSoftwareDecoder))
                    .setEncoderFactory(encoderFactory)
                    .addListener(listener)
                    .build()

                transformer = newTransformer

                val photoUri = overlayConfig.introOutroPhotoUri
                val photoPosition = overlayConfig.introOutroPosition
                val useIntroOutro = photoUri != null && photoPosition != "Off"

                if (!useIntroOutro) {
                    newTransformer.start(editedItem, output.absolutePath)
                } else {
                    val durationMs =
                        overlayConfig.introOutroDurationSeconds.coerceIn(1, 15) * 1000L
                    val matchedPhoto = withContext(Dispatchers.IO) {
                        createResolutionMatchedPhoto(
                            targetWidth = videoWidth,
                            targetHeight = videoHeight,
                            photoUri = photoUri!!,
                            index = index
                        ).also { preparedPhoto = it }
                    }
                    normalizedPhotoFile = matchedPhoto
                    preparedPhoto = null
                    val sequenceItems = mutableListOf<EditedMediaItem>()

                    if (photoPosition == "Start" || photoPosition == "Both") {
                        sequenceItems.add(createIntroOutroPhotoItem(matchedPhoto, durationMs))
                    }
                    sequenceItems.add(editedItem)
                    if (photoPosition == "End" || photoPosition == "Both") {
                        sequenceItems.add(createIntroOutroPhotoItem(matchedPhoto, durationMs))
                    }

                    val sequence = EditedMediaItemSequence.withAudioAndVideoFrom(sequenceItems)
                    val composition = Composition.Builder(sequence).build()
                    newTransformer.start(composition, output.absolutePath)
                }

                watchProgress(newTransformer, index)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // Prevent a late listener callback from counting this same failure twice.
                terminalCallbackReceived = true
                Log.e("BZVideoExport", "Could not start export for video $index", error)
                progressJob?.cancel()
                progressJob = null

                val failedTransformer = transformer
                transformer = null
                try {
                    failedTransformer?.cancel()
                } catch (cancelError: Exception) {
                    Log.w("BZVideoExport", "Could not cancel failed Transformer.", cancelError)
                }

                activeOverlayFactory?.close()
                activeOverlayFactory = null
                cleanupNormalizedPhoto()
                output.delete()
                if (currentOutput == output) currentOutput = null

                if (!useSoftwareDecoder && isRetryableDecoderFailure(error)) {
                    Log.w(
                        "BZVideoExport",
                        "Default decoder setup failed for video $index; retrying once with software decoding.",
                        error
                    )
                    scheduleSoftwareRetry()
                    return@launch
                }

                failedCount++
                callback.onVideoFailed(index, sources.size, describeError(error))
                scheduleNextVideo()
            } finally {
                preparedPhoto?.delete()
            }
        }
    }

    private fun watchProgress(activeTransformer: Transformer, index: Int) {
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
                if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                    callback.onProgress(
                        index,
                        sources.size,
                        batchProgress(index, holder.progress)
                    )
                }
                delay(500)
            }
        }
    }

    private suspend fun saveToGallery(file: File, index: Int): Uri {
        currentCoroutineContext().ensureActive()
        if (!file.exists() || file.length() <= 0L) {
            throw IllegalStateException("Exported file is empty.")
        }
        val expectedBytes = file.length()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val uniqueName =
            "BZVideo_${stamp}_${index}_${UUID.randomUUID().toString().take(8)}.mp4"

        val legacyDestination = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            @Suppress("DEPRECATION")
            val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "BZVideoEditor")
            check(folder.mkdirs() || folder.isDirectory) { "Could not create the Gallery folder." }
            File(folder, uniqueName)
        } else null

        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, uniqueName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.Video.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_MOVIES + "/BZVideoEditor"
                )
                put(MediaStore.Video.Media.IS_PENDING, 1)
            } else if (legacyDestination != null) {
                @Suppress("DEPRECATION")
                put(MediaStore.Video.Media.DATA, legacyDestination.absolutePath)
            }
        }

        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }

        val destination = resolver.insert(collection, values)
            ?: throw IllegalStateException("Gallery could not create the output file.")

        try {
            var copiedBytes = 0L
            resolver.openOutputStream(destination, "w").use { outputStream ->
                if (outputStream == null) {
                    throw IllegalStateException("Could not open Gallery output stream.")
                }
                FileInputStream(file).use { input ->
                    val buffer = ByteArray(1024 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        outputStream.write(buffer, 0, count)
                        copiedBytes += count
                    }
                    outputStream.flush()
                }
            }

            if (copiedBytes != expectedBytes) {
                throw IllegalStateException(
                    "Gallery copy incomplete: $copiedBytes of $expectedBytes bytes."
                )
            }

            currentCoroutineContext().ensureActive()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val completedValues = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                val updatedRows = resolver.update(destination, completedValues, null, null)
                if (updatedRows != 1) {
                    throw IllegalStateException(
                        "Gallery could not publish the exported video (updated rows: $updatedRows)."
                    )
                }
            }

            val projection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                arrayOf(
                    MediaStore.MediaColumns.SIZE,
                    MediaStore.MediaColumns.IS_PENDING
                )
            } else {
                arrayOf(MediaStore.MediaColumns.SIZE)
            }

            resolver.query(destination, projection, null, null, null).use { cursor ->
                if (cursor == null || !cursor.moveToFirst()) {
                    throw IllegalStateException("Saved video could not be verified in Gallery.")
                }
                val sizeColumn = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                if (sizeColumn >= 0) {
                    val storedBytes = cursor.getLong(sizeColumn)
                    if (storedBytes > 0L && storedBytes != expectedBytes) {
                        throw IllegalStateException(
                            "Gallery file size mismatch: $storedBytes of $expectedBytes bytes."
                        )
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val pendingColumn =
                        cursor.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
                    if (pendingColumn >= 0 && cursor.getInt(pendingColumn) != 0) {
                        throw IllegalStateException(
                            "Exported video is still pending and not visible."
                        )
                    }
                }
            }

            return destination
        } catch (error: Exception) {
            try {
                resolver.delete(destination, null, null)
            } catch (deleteError: Exception) {
                Log.w("BZVideoExport", "Could not remove incomplete Gallery row.", deleteError)
            }
            throw error
        }
    }

    private fun finishBatch() {
        if (finished) return
        finished = true
        nextVideoJob?.cancel()
        nextVideoJob = null
        preparationJob?.cancel()
        preparationJob = null
        progressJob?.cancel()
        progressJob = null
        transformer = null
        activeOverlayFactory?.close()
        activeOverlayFactory = null
        cleanupNormalizedPhoto()
        currentOutput?.delete()
        currentOutput = null
        callback.onBatchFinished(successCount, failedCount, cancelled)
    }

    fun release() {
        if (!finished) {
            cancelled = true
            try {
                transformer?.cancel()
            } catch (error: Exception) {
                Log.w("BZVideoExport", "Error while releasing Transformer.", error)
            }
        }
        nextVideoJob?.cancel()
        nextVideoJob = null
        preparationJob?.cancel()
        preparationJob = null
        saveJob?.cancel()
        saveJob = null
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
