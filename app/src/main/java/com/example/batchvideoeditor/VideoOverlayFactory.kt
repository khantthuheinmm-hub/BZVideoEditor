@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.example.batchvideoeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.effect.CanvasOverlay
import androidx.media3.effect.GlEffect
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Effects
import java.io.Closeable
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class VideoOverlayConfig(
    val logoUri: Uri? = null,
    val logoEnabled: Boolean = false,
    val logoPosition: String = "Top right",
    val logoScalePercent: Float = 12f,

    val introOutroPhotoUri: Uri? = null,
    val introOutroPosition: String = "Off",
    val introOutroDurationSeconds: Int = 5,

    val tickerEnabled: Boolean = false,
    val tickerText: String = "",
    val tickerDirection: String = "Right to left",
    val tickerPosition: String = "Bottom",
    val tickerRepeatSeconds: Float = 20f,
    val tickerRepeatCount: Int = 0,
    val tickerIntervalSeconds: Float = 5f,
    val tickerColor: Int = Color.WHITE,
    val tickerStyle: String = "Background",

    val watermarkEnabled: Boolean = false,
    val watermarkText: String = "",
    val watermarkSizePercent: Float = 4f,
    val watermarkMotion: String = "Bounce",
    val watermarkFixedPosition: String = "Center",
    val watermarkRepeatSeconds: Float = 5f,

    val outputResolution: String = "Original"
)

class VideoOverlayFactory private constructor(
    private val overlays: List<TextureOverlay>,
    private val ownedBitmaps: List<Bitmap>,
    private val presentation: Presentation?
) : Closeable {

    fun asMedia3Effects(): Effects {
        val videoEffects = mutableListOf<GlEffect>()

        presentation?.let {
            videoEffects.add(it)
        }

        if (overlays.isNotEmpty()) {
            videoEffects.add(OverlayEffect(overlays))
        }

        return Effects(
            emptyList(),
            videoEffects
        )
    }

    override fun close() {
        ownedBitmaps.forEach { bitmap ->
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    companion object {

        fun create(
            context: Context,
            config: VideoOverlayConfig,
            videoWidth: Int = 1920,
            videoHeight: Int = 1080
        ): VideoOverlayFactory {

            val frameWidth = videoWidth.coerceAtLeast(1)
            val frameHeight = videoHeight.coerceAtLeast(1)

            val bitmaps = mutableListOf<Bitmap>()

            val logo = if (
                config.logoEnabled &&
                config.logoUri != null
            ) {
                decodeLogo(context, config.logoUri)
            } else {
                null
            }

            if (logo != null) {
                bitmaps.add(logo)
            }

            val hasTicker =
                config.tickerEnabled &&
                config.tickerText.isNotBlank()

            val hasWatermark =
                config.watermarkEnabled &&
                config.watermarkText.isNotBlank()

            val overlays: List<TextureOverlay> =
                if (
                    logo != null ||
                    hasTicker ||
                    hasWatermark
                ) {
                    listOf(
                        FrameOverlay(
                            config = config,
                            logoBitmap = logo,
                            frameWidth = frameWidth,
                            frameHeight = frameHeight
                        )
                    )
                } else {
                    emptyList()
                }

            val sourceShortSide = min(frameWidth, frameHeight)

            val requestedShortSide = when (
                config.outputResolution
            ) {
                "1080p" -> 1080
                "720p" -> 720
                else -> sourceShortSide
            }

            // Never upscale a low-resolution source video.
            val targetShortSide = min(
                sourceShortSide,
                requestedShortSide
            )

            val presentation =
                if (targetShortSide < sourceShortSide) {
                    Presentation.createForShortSide(
                        targetShortSide.coerceAtLeast(1)
                    )
                } else {
                    null
                }

            return VideoOverlayFactory(
                overlays = overlays,
                ownedBitmaps = bitmaps,
                presentation = presentation
            )
        }

        private fun decodeLogo(
            context: Context,
            uri: Uri
        ): Bitmap? {
            return try {
                val bounds = BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }

                context.contentResolver
                    .openInputStream(uri)
                    ?.use { input ->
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
                    return null
                }

                // Keep more source detail than the previous 2048px limit.
                // This does not invent detail missing from a low-resolution logo.
                var sampleSize = 1

                while (
                    bounds.outWidth / sampleSize > 4096 ||
                    bounds.outHeight / sampleSize > 4096
                ) {
                    sampleSize *= 2
                }

                val options = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inScaled = false
                    inDither = true
                }

                context.contentResolver
                    .openInputStream(uri)
                    ?.use { input ->
                        BitmapFactory.decodeStream(
                            input,
                            null,
                            options
                        )
                    }
            } catch (_: Exception) {
                null
            }
        }
    }
}

// ============================================================
// FULL FRAME OVERLAY
// ============================================================

private class FrameOverlay(
    private val config: VideoOverlayConfig,
    private val logoBitmap: Bitmap?,
    frameWidth: Int,
    frameHeight: Int
) : CanvasOverlay(true) {

    private var width = frameWidth.coerceAtLeast(1)
    private var height = frameHeight.coerceAtLeast(1)

    private val logoPaint = Paint(
        Paint.ANTI_ALIAS_FLAG or
            Paint.FILTER_BITMAP_FLAG or
            Paint.DITHER_FLAG
    ).apply {
        isFilterBitmap = true
        isDither = true
    }

    private val backgroundPaint = Paint(
        Paint.ANTI_ALIAS_FLAG
    )

    private val fillPaint = TextPaint(
        Paint.ANTI_ALIAS_FLAG or
            Paint.SUBPIXEL_TEXT_FLAG
    ).apply {
        color = Color.WHITE
        textSize = 32f
        typeface = Typeface.create(
            Typeface.DEFAULT,
            Typeface.BOLD
        )
        isSubpixelText = true
    }

    private val outlinePaint = TextPaint(
        Paint.ANTI_ALIAS_FLAG or
            Paint.SUBPIXEL_TEXT_FLAG
    ).apply {
        color = Color.BLACK
        textSize = 32f
        typeface = Typeface.create(
            Typeface.DEFAULT,
            Typeface.BOLD
        )
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        isSubpixelText = true
    }

    private data class TextLayouts(
        val fill: StaticLayout,
        val outline: StaticLayout,
        val width: Float,
        val height: Float
    )

    private var tickerLayouts: TextLayouts? = null
    private var watermarkLayouts: TextLayouts? = null

    override fun onDraw(
        canvas: Canvas,
        presentationTimeUs: Long
    ) {
        val frameWidth = canvas.width.coerceAtLeast(1)
        val frameHeight = canvas.height.coerceAtLeast(1)

        width = frameWidth
        height = frameHeight

        canvas.drawColor(
            Color.TRANSPARENT,
            android.graphics.PorterDuff.Mode.CLEAR
        )

        drawLogo(canvas)

        if (
            config.tickerEnabled &&
            config.tickerText.isNotBlank()
        ) {
            drawTicker(
                canvas,
                presentationTimeUs
            )
        }

        if (
            config.watermarkEnabled &&
            config.watermarkText.isNotBlank()
        ) {
            drawWatermark(
                canvas,
                presentationTimeUs
            )
        }
    }

    // ========================================================
    // LOGO
    // ========================================================

    private fun drawLogo(canvas: Canvas) {
        val bitmap = logoBitmap ?: return

        if (bitmap.isRecycled) return

        val percent = (
            config.logoScalePercent
                .coerceIn(3f, 30f) / 100f
        )

        var targetWidth = width * percent

        val aspectRatio =
            bitmap.width.toFloat() /
                bitmap.height.toFloat()

        if (aspectRatio <= 0f) return

        var targetHeight = targetWidth / aspectRatio

        val maximumHeight = height * 0.30f

        if (targetHeight > maximumHeight) {
            targetHeight = maximumHeight
            targetWidth = targetHeight * aspectRatio
        }

        targetWidth = targetWidth.coerceAtLeast(1f)
        targetHeight = targetHeight.coerceAtLeast(1f)

        val marginX = width * 0.025f
        val marginY = height * 0.025f

        val left: Float
        val top: Float

        when (config.logoPosition) {
            "Top left" -> {
                left = marginX
                top = marginY
            }

            "Top right" -> {
                left = width - marginX - targetWidth
                top = marginY
            }

            "Bottom left" -> {
                left = marginX
                top = height - marginY - targetHeight
            }

            "Bottom right" -> {
                left = width - marginX - targetWidth
                top = height - marginY - targetHeight
            }

            "Center" -> {
                left = (width - targetWidth) / 2f
                top = (height - targetHeight) / 2f
            }

            else -> {
                left = width - marginX - targetWidth
                top = marginY
            }
        }

        val safeLeft = left.coerceIn(
            0f,
            max(0f, width - targetWidth)
        )

        val safeTop = top.coerceIn(
            0f,
            max(0f, height - targetHeight)
        )

        val destination = RectF(
            safeLeft,
            safeTop,
            safeLeft + targetWidth,
            safeTop + targetHeight
        )

        canvas.drawBitmap(
            bitmap,
            null,
            destination,
            logoPaint
        )
    }

    // ========================================================
    // TEXT LAYOUT
    // ========================================================

    private fun createTextLayouts(
        text: String,
        sizePx: Float,
        color: Int
    ): TextLayouts? {

        if (text.isBlank()) return null

        val safeSize = sizePx.coerceAtLeast(1f)

        fillPaint.textSize = safeSize
        fillPaint.color = color
        fillPaint.style = Paint.Style.FILL
        fillPaint.typeface = Typeface.create(
            Typeface.DEFAULT,
            Typeface.BOLD
        )

        outlinePaint.textSize = safeSize
        outlinePaint.color = Color.BLACK
        outlinePaint.style = Paint.Style.STROKE
        outlinePaint.strokeWidth = max(
            2f,
            safeSize * 0.075f
        )
        outlinePaint.typeface = Typeface.create(
            Typeface.DEFAULT,
            Typeface.BOLD
        )

        val desiredWidth = Layout.getDesiredWidth(
            text,
            fillPaint
        )

        val layoutWidth = ceil(
            desiredWidth +
                safeSize * 2f +
                outlinePaint.strokeWidth * 2f
        ).toInt().coerceAtLeast(1)

        val fillLayout = StaticLayout.Builder.obtain(
            text,
            0,
            text.length,
            fillPaint,
            layoutWidth
        )
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(true)
            .setMaxLines(1)
            .build()

        val outlineLayout = StaticLayout.Builder.obtain(
            text,
            0,
            text.length,
            outlinePaint,
            layoutWidth
        )
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(true)
            .setMaxLines(1)
            .build()

        return TextLayouts(
            fill = fillLayout,
            outline = outlineLayout,
            width = max(
                fillLayout.width.toFloat(),
                desiredWidth
            ),
            height = max(
                fillLayout.height.toFloat(),
                safeSize
            )
        )
    }

    private fun drawTextLayout(
        canvas: Canvas,
        layouts: TextLayouts,
        x: Float,
        y: Float,
        scale: Float = 1f,
        drawBackground: Boolean = false,
        backgroundColor: Int = Color.TRANSPARENT,
        padding: Float = 0f,
        alpha: Int = 255
    ) {
        val safeScale = scale.coerceAtLeast(0.01f)

        val saveCount = canvas.save()

        canvas.translate(x, y)
        canvas.scale(safeScale, safeScale)

        if (
            drawBackground &&
            backgroundColor != Color.TRANSPARENT
        ) {
            backgroundPaint.color = backgroundColor
            backgroundPaint.style = Paint.Style.FILL
            backgroundPaint.alpha = alpha

            canvas.drawRoundRect(
                -padding,
                -padding,
                layouts.width + padding,
                layouts.height + padding,
                padding,
                padding,
                backgroundPaint
            )
        }

        outlinePaint.alpha = alpha
        fillPaint.alpha = alpha

        canvas.save()
        layouts.outline.draw(canvas)
        canvas.restore()

        canvas.save()
        layouts.fill.draw(canvas)
        canvas.restore()

        canvas.restoreToCount(saveCount)
    }

    // ========================================================
    // SCROLLING TICKER
    // ========================================================

    private fun drawTicker(
        canvas: Canvas,
        presentationTimeUs: Long
    ) {
        val tickerSize = (
            height * 0.04f
        ).coerceIn(18f, 180f)

        val layouts = createTextLayouts(
            config.tickerText,
            tickerSize,
            config.tickerColor
        ) ?: return

        tickerLayouts = layouts

        val seconds = (
            presentationTimeUs.coerceAtLeast(0L) /
                1_000_000.0
        )

        val travel = config.tickerRepeatSeconds
            .coerceIn(2f, 300f)
            .toDouble()

        val interval = config.tickerIntervalSeconds
            .coerceIn(0f, 60f)
            .toDouble()

        val cycleDuration = (
            travel + interval
        ).coerceAtLeast(0.5)

        val cycleIndex = floor(
            seconds / cycleDuration
        ).toInt()

        val localTime =
            seconds - cycleIndex * cycleDuration

        val repeatCount = config.tickerRepeatCount
            .coerceIn(0, 100)

        if (
            repeatCount > 0 &&
            cycleIndex >= repeatCount
        ) {
            return
        }

        if (localTime >= travel) {
            return
        }

        val progress = (
            localTime / travel
        ).toFloat().coerceIn(0f, 1f)

        val textWidth = layouts.width
        val textHeight = layouts.height

        val x = if (
            config.tickerDirection == "Left to right"
        ) {
            -textWidth +
                (width + textWidth) * progress
        } else {
            width -
                (width + textWidth) * progress
        }

        val y = when (config.tickerPosition) {
            "Top" -> 0f

            "Bottom" -> (
                height - textHeight
            ).coerceAtLeast(0f)

            else -> (
                height - textHeight
            ) / 2f
        }

        val padding = tickerSize * 0.35f

        val backgroundColor = when (
            config.tickerStyle
        ) {
            "Background" -> 0x99000000.toInt()
            else -> Color.TRANSPARENT
        }

        drawTextLayout(
            canvas = canvas,
            layouts = layouts,
            x = x,
            y = y,
            scale = 1f,
            drawBackground =
                backgroundColor != Color.TRANSPARENT,
            backgroundColor = backgroundColor,
            padding = padding
        )
    }

    // ========================================================
    // TRANSPARENT WATERMARK
    // ========================================================

    private fun drawWatermark(
        canvas: Canvas,
        presentationTimeUs: Long
    ) {
        val sizePx = (
            height *
                (
                    config.watermarkSizePercent
                        .coerceIn(1f, 8f) / 100f
                )
        ).coerceIn(12f, 240f)

        val layouts = createTextLayouts(
            config.watermarkText,
            sizePx,
            Color.WHITE
        ) ?: return

        watermarkLayouts = layouts

        val textWidth = layouts.width.coerceAtLeast(1f)
        val textHeight = layouts.height.coerceAtLeast(1f)

        val scaleX = width * 0.90f / textWidth
        val scaleY = height * 0.90f / textHeight

        val safeScale = min(
            1f,
            min(scaleX, scaleY)
        ).coerceAtLeast(0.01f)

        val renderedWidth = textWidth * safeScale
        val renderedHeight = textHeight * safeScale

        val horizontalLimit = max(
            0f,
            (width - renderedWidth) / 2f
        )

        val verticalLimit = max(
            0f,
            (height - renderedHeight) / 2f
        )

        val seconds = (
            presentationTimeUs.coerceAtLeast(0L) /
                1_000_000.0
        )

        val travel = config.watermarkRepeatSeconds
            .coerceIn(1f, 120f)
            .toDouble()

        val cycle = (
            seconds / travel
        ) % 1.0

        val angle = cycle * 2.0 * PI

        var centerX = width / 2f
        var centerY = height / 2f

        when (config.watermarkMotion) {

            "Fixed" -> {
                val point = fixedAnchor(
                    config.watermarkFixedPosition
                )

                centerX += point[0] * horizontalLimit
                centerY -= point[1] * verticalLimit
            }

            "Corner to Corner" -> {
                val cornerIndex = floor(
                    seconds / travel
                ).toInt() % 4

                val point = cornerAnchor(cornerIndex)

                centerX += point[0] * horizontalLimit
                centerY -= point[1] * verticalLimit
            }

            "Horizontal" -> {
                centerX += (
                    sin(angle).toFloat() *
                        horizontalLimit
                )
            }

            "Vertical" -> {
                centerY += (
                    cos(angle).toFloat() *
                        verticalLimit
                )
            }

            "Diagonal" -> {
                val movement = sin(angle).toFloat()

                centerX += movement * horizontalLimit
                centerY -= movement * verticalLimit
            }

            else -> {
                centerX += (
                    sin(angle).toFloat() *
                        horizontalLimit
                )

                centerY -= (
                    cos(angle).toFloat() *
                        verticalLimit
                )
            }
        }

        val left = (
            centerX - renderedWidth / 2f
        ).coerceIn(
            0f,
            max(0f, width - renderedWidth)
        )

        val top = (
            centerY - renderedHeight / 2f
        ).coerceIn(
            0f,
            max(0f, height - renderedHeight)
        )

        drawTextLayout(
            canvas = canvas,
            layouts = layouts,
            x = left,
            y = top,
            scale = safeScale,
            drawBackground = false,
            backgroundColor = Color.TRANSPARENT,
            alpha = 200
        )
    }

    // ========================================================
    // FIXED POSITIONS
    // ========================================================

    private fun fixedAnchor(
        position: String
    ): FloatArray {
        return when (position) {
            "Top left" ->
                floatArrayOf(-1f, 1f)

            "Top center" ->
                floatArrayOf(0f, 1f)

            "Top right" ->
                floatArrayOf(1f, 1f)

            "Middle left" ->
                floatArrayOf(-1f, 0f)

            "Middle right" ->
                floatArrayOf(1f, 0f)

            "Bottom left" ->
                floatArrayOf(-1f, -1f)

            "Bottom center" ->
                floatArrayOf(0f, -1f)

            "Bottom right" ->
                floatArrayOf(1f, -1f)

            else ->
                floatArrayOf(0f, 0f)
        }
    }

    private fun cornerAnchor(
        index: Int
    ): FloatArray {
        return when (index) {
            0 -> floatArrayOf(-1f, 1f)
            1 -> floatArrayOf(1f, 1f)
            2 -> floatArrayOf(1f, -1f)
            else -> floatArrayOf(-1f, -1f)
        }
    }
}
