@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.example.batchvideoeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.text.Layout
import android.text.Spannable
import android.text.SpannableString
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.CharacterStyle
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextOverlay
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Effects
import java.io.Closeable
import kotlin.math.PI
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
    val watermarkRepeatSeconds: Float = 5f
)

class VideoOverlayFactory private constructor(
    private val overlays: List<TextureOverlay>,
    private val ownedBitmaps: List<Bitmap>
) : Closeable {

    fun asMedia3Effects(): Effects {
        val videoEffects = if (overlays.isEmpty()) {
            emptyList()
        } else {
            listOf(OverlayEffect(overlays))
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

            val overlays = mutableListOf<TextureOverlay>()
            val bitmaps = mutableListOf<Bitmap>()

            val frameWidth = videoWidth.coerceAtLeast(1)
            val frameHeight = videoHeight.coerceAtLeast(1)

            // -------------------------------------------------
            // LOGO OVERLAY
            // -------------------------------------------------

            if (config.logoEnabled && config.logoUri != null) {

                val bitmap = decodeLogo(
                    context,
                    config.logoUri
                )

                if (bitmap != null) {

                    bitmaps.add(bitmap)

                    val anchors = anchorFor(
                        config.logoPosition
                    )

                    val logoWidthPercent =
                        config.logoScalePercent
                            .coerceIn(3f, 30f) / 100f

                    val logoScale =
                        (logoWidthPercent * 1.5f)
                            .coerceIn(0.045f, 0.45f)

                    val settings =
                        StaticOverlaySettings.Builder()
                            .setBackgroundFrameAnchor(
                                anchors[0],
                                anchors[1]
                            )
                            .setOverlayFrameAnchor(
                                anchors[2],
                                anchors[3]
                            )
                            .setScale(
                                logoScale,
                                logoScale
                            )
                            .build()

                    overlays.add(
                        androidx.media3.effect.BitmapOverlay
                            .createStaticBitmapOverlay(
                                bitmap,
                                settings
                            )
                    )
                }
            }

            // -------------------------------------------------
            // SCROLLING TEXT
            // -------------------------------------------------

            if (
                config.tickerEnabled &&
                config.tickerText.isNotBlank()
            ) {

                val tickerSize = (
                    frameHeight * 0.04f
                ).toInt().coerceIn(18, 180)

                overlays.add(
                    MovingTextOverlay(
                        text = config.tickerText,
                        sizePx = tickerSize,
                        color = config.tickerColor,

                        backgroundColor = when (
                            config.tickerStyle
                        ) {
                            "Background" ->
                                0x99000000.toInt()

                            else ->
                                Color.TRANSPARENT
                        },

                        position = config.tickerPosition,
                        mode = "Ticker",
                        direction = config.tickerDirection,

                        travelSeconds =
                            config.tickerRepeatSeconds
                                .coerceIn(2f, 300f),

                        repeatCount =
                            config.tickerRepeatCount
                                .coerceIn(0, 100),

                        intervalSeconds =
                            config.tickerIntervalSeconds
                                .coerceIn(0f, 60f),

                        alpha = 1f,

                        outline =
                            config.tickerStyle == "Outline",

                        fixedPosition = "Center",
                        videoWidth = frameWidth,
                        videoHeight = frameHeight
                    )
                )
            }

            // -------------------------------------------------
            // TRANSPARENT WATERMARK
            // -------------------------------------------------

            if (
                config.watermarkEnabled &&
                config.watermarkText.isNotBlank()
            ) {

                val watermarkSize = (
                    frameHeight *
                        (
                            config.watermarkSizePercent
                                .coerceIn(1f, 8f) / 100f
                        )
                ).toInt().coerceIn(12, 240)

                overlays.add(
                    MovingTextOverlay(
                        text = config.watermarkText,
                        sizePx = watermarkSize,
                        color = Color.WHITE,

                        // Transparent background
                        backgroundColor = Color.TRANSPARENT,

                        position = "Center",
                        mode = config.watermarkMotion,
                        direction = "Right to left",

                        travelSeconds =
                            config.watermarkRepeatSeconds
                                .coerceIn(1f, 120f),

                        repeatCount = 0,
                        intervalSeconds = 0f,

                        alpha = 0.78f,
                        outline = true,

                        fixedPosition =
                            config.watermarkFixedPosition,

                        videoWidth = frameWidth,
                        videoHeight = frameHeight
                    )
                )
            }

            return VideoOverlayFactory(
                overlays,
                bitmaps
            )
        }

        // -----------------------------------------------------
        // DECODE LOGO
        // -----------------------------------------------------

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

                // Limit large images to reduce memory usage.
                var sampleSize = 1

                while (
                    bounds.outWidth / sampleSize > 2048 ||
                    bounds.outHeight / sampleSize > 2048
                ) {
                    sampleSize *= 2
                }

                val options = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inScaled = false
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

        // -----------------------------------------------------
        // LOGO POSITION
        // -----------------------------------------------------

        private fun anchorFor(
            position: String
        ): FloatArray {

            return when (position) {

                "Top left" ->
                    floatArrayOf(
                        -0.88f, 0.88f,
                        -1f, 1f
                    )

                "Top right" ->
                    floatArrayOf(
                        0.88f, 0.88f,
                        1f, 1f
                    )

                "Bottom left" ->
                    floatArrayOf(
                        -0.88f, -0.88f,
                        -1f, -1f
                    )

                "Bottom right" ->
                    floatArrayOf(
                        0.88f, -0.88f,
                        1f, -1f
                    )

                "Center" ->
                    floatArrayOf(
                        0f, 0f,
                        0f, 0f
                    )

                else ->
                    floatArrayOf(
                        0.88f, 0.88f,
                        1f, 1f
                    )
            }
        }
    }
}

// =============================================================
// OUTLINE CHARACTER STYLE
// =============================================================

private class OutlineCharacterStyle(
    private val strokeColor: Int,
    private val strokeWidth: Float
) : CharacterStyle() {

    override fun updateDrawState(
        textPaint: TextPaint
    ) {
        textPaint.style = Paint.Style.STROKE
        textPaint.strokeWidth = strokeWidth
        textPaint.color = strokeColor
        textPaint.alpha = 230
        textPaint.isAntiAlias = true
    }
}

// =============================================================
// MOVING TEXT OVERLAY
// =============================================================

private class MovingTextOverlay(
    private val text: String,
    private val sizePx: Int,
    private val color: Int,
    private val backgroundColor: Int,
    private val position: String,
    private val mode: String,
    private val direction: String,
    private val travelSeconds: Float,
    private val repeatCount: Int,
    private val intervalSeconds: Float,
    private val alpha: Float,
    private val outline: Boolean,
    private val fixedPosition: String,
    private val videoWidth: Int,
    private val videoHeight: Int
) : TextOverlay() {

    private val safeWidth =
        videoWidth.coerceAtLeast(1)

    private val safeHeight =
        videoHeight.coerceAtLeast(1)

    private val textPaint = TextPaint(
        Paint.ANTI_ALIAS_FLAG or
            Paint.SUBPIXEL_TEXT_FLAG
    ).apply {

        textSize = sizePx.toFloat()

        typeface = Typeface.create(
            Typeface.DEFAULT,
            Typeface.BOLD
        )

        isSubpixelText = true
        isAntiAlias = true
    }

    // ---------------------------------------------------------
    // MEASURE COMPLETE TEXT WIDTH
    // ---------------------------------------------------------

    private val measuredTextWidth: Float by lazy {

        try {

            Layout.getDesiredWidth(
                text,
                textPaint
            ).coerceAtLeast(1f)

        } catch (_: Exception) {

            textPaint.measureText(text)
                .coerceAtLeast(1f)
        }
    }

    // ---------------------------------------------------------
    // ACTUAL TEXT SCALING
    // ---------------------------------------------------------

    /*
     * Important:
     *
     * Previously the measured width was limited only for
     * position calculation. The actual text was not scaled.
     *
     * That caused long text to be cut off.
     *
     * Now the real overlay is scaled using setScale().
     */

    private val textScale: Float
        get() {

            val maximumTextWidth =
                safeWidth * 0.90f

            return min(
                1f,
                maximumTextWidth /
                    measuredTextWidth
            ).coerceAtLeast(0.01f)
        }

    private val effectiveTextWidth: Float
        get() =
            measuredTextWidth * textScale

    // ---------------------------------------------------------
    // TEXT BOUNDS
    // ---------------------------------------------------------

    private val horizontalHalfWidth: Float
        get() = (
            effectiveTextWidth /
                safeWidth.toFloat()
        ).coerceIn(0f, 0.90f) / 2f

    private val verticalHalfHeight: Float
        get() = (
            (sizePx * 1.45f * textScale) /
                safeHeight.toFloat()
        ).coerceIn(0f, 0.90f) / 2f

    private val horizontalLimit: Float
        get() = (
            1f - horizontalHalfWidth
        ).coerceIn(0f, 1f)

    private val verticalLimit: Float
        get() = (
            1f - verticalHalfHeight
        ).coerceIn(0f, 1f)

    // ---------------------------------------------------------
    // TEXT CONTENT
    // ---------------------------------------------------------

    override fun getText(
        presentationTimeUs: Long
    ): SpannableString {

        val result = SpannableString(text)

        if (result.isNotEmpty()) {

            result.setSpan(
                AbsoluteSizeSpan(
                    sizePx,
                    false
                ),
                0,
                result.length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )

            if (outline) {

                result.setSpan(
                    OutlineCharacterStyle(
                        color,
                        max(2f, sizePx * 0.055f)
                    ),
                    0,
                    result.length,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }

            result.setSpan(
                ForegroundColorSpan(color),
                0,
                result.length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )

            result.setSpan(
                StyleSpan(Typeface.BOLD),
                0,
                result.length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )

            // Add a background only when explicitly requested.
            if (
                backgroundColor != Color.TRANSPARENT
            ) {

                result.setSpan(
                    BackgroundColorSpan(
                        backgroundColor
                    ),
                    0,
                    result.length,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }

        return result
    }

    // ---------------------------------------------------------
    // TEXT POSITION AND MOVEMENT
    // ---------------------------------------------------------

    override fun getOverlaySettings(
        presentationTimeUs: Long
    ): OverlaySettings {

        val seconds =
            presentationTimeUs
                .coerceAtLeast(0L) / 1_000_000.0

        val hLimit = horizontalLimit
        val vLimit = verticalLimit

        var x = 0f
        var y = 0f
        var visibleAlpha = alpha

        when (mode) {

            // ---------------------------------------------
            // SCROLLING TEXT
            // ---------------------------------------------

            "Ticker" -> {

                val travel = travelSeconds
                    .coerceAtLeast(0.5f)
                    .toDouble()

                val interval = intervalSeconds
                    .coerceAtLeast(0f)
                    .toDouble()

                val cycleDuration =
                    (travel + interval)
                        .coerceAtLeast(0.5)

                val cycleIndex = floor(
                    seconds / cycleDuration
                ).toInt()

                val localTime =
                    seconds - cycleIndex * cycleDuration

                val finished =
                    repeatCount > 0 &&
                        cycleIndex >= repeatCount

                if (
                    finished ||
                    localTime >= travel
                ) {

                    visibleAlpha = 0f

                } else {

                    val progress = (
                        localTime / travel
                    ).toFloat().coerceIn(0f, 1f)

                    if (
                        direction == "Left to right"
                    ) {

                        x =
                            -hLimit +
                                progress * (hLimit * 2f)

                    } else {

                        x =
                            hLimit -
                                progress * (hLimit * 2f)
                    }

                    y = when (position) {

                        "Top" ->
                            vLimit

                        "Bottom" ->
                            -vLimit

                        else ->
                            0f
                    }
                }
            }

            // ---------------------------------------------
            // FIXED WATERMARK
            // ---------------------------------------------

            "Fixed" -> {

                val point = fixedAnchor(
                    fixedPosition
                )

                x = point[0] * hLimit
                y = point[1] * vLimit
            }

            // ---------------------------------------------
            // CORNER TO CORNER
            // ---------------------------------------------

            "Corner to Corner" -> {

                val step = travelSeconds
                    .coerceAtLeast(0.5f)
                    .toDouble()

                val cornerIndex = floor(
                    seconds / step
                ).toInt() % 4

                val point = cornerAnchor(
                    cornerIndex
                )

                x = point[0] * hLimit
                y = point[1] * vLimit
            }

            // ---------------------------------------------
            // HORIZONTAL
            // ---------------------------------------------

            "Horizontal" -> {

                val cycle = (
                    seconds /
                        travelSeconds.coerceAtLeast(0.5f)
                ) % 1.0

                val wave = sin(
                    cycle * 2.0 * PI
                ).toFloat()

                x = wave * hLimit
                y = 0f
            }

            // ---------------------------------------------
            // VERTICAL
            // ---------------------------------------------

            "Vertical" -> {

                val cycle = (
                    seconds /
                        travelSeconds.coerceAtLeast(0.5f)
                ) % 1.0

                val wave = sin(
                    cycle * 2.0 * PI
                ).toFloat()

                x = 0f
                y = wave * vLimit
            }

            // ---------------------------------------------
            // DIAGONAL
            // ---------------------------------------------

            "Diagonal" -> {

                val cycle = (
                    seconds /
                        travelSeconds.coerceAtLeast(0.5f)
                ) % 1.0

                val wave = sin(
                    cycle * 2.0 * PI
                ).toFloat()

                x = wave * hLimit
                y = -wave * vLimit
            }

            // ---------------------------------------------
            // BOUNCE
            // ---------------------------------------------

            else -> {

                val cycle = (
                    seconds /
                        travelSeconds.coerceAtLeast(0.5f)
                ) % 1.0

                val angle =
                    cycle * 2.0 * PI

                x = (
                    sin(angle).toFloat() *
                        hLimit
                )

                y = (
                    cos(angle).toFloat() *
                        vLimit
                )
            }
        }

        // Keep anchors inside valid normalized coordinates.
        x = x.coerceIn(-1f, 1f)
        y = y.coerceIn(-1f, 1f)

        return StaticOverlaySettings.Builder()
            .setBackgroundFrameAnchor(
                x,
                y
            )
            .setOverlayFrameAnchor(
                0f,
                0f
            )
            .setScale(
                textScale,
                textScale
            )
            .setAlphaScale(
                visibleAlpha.coerceIn(0f, 1f)
            )
            .build()
    }

    // ---------------------------------------------------------
    // FIXED POSITIONS
    // ---------------------------------------------------------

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

    // ---------------------------------------------------------
    // CORNER POSITIONS
    // ---------------------------------------------------------

    private fun cornerAnchor(
        index: Int
    ): FloatArray {

        return when (index) {

            0 ->
                floatArrayOf(-1f, 1f)

            1 ->
                floatArrayOf(1f, 1f)

            2 ->
                floatArrayOf(1f, -1f)

            else ->
                floatArrayOf(-1f, -1f)
        }
    }
}
