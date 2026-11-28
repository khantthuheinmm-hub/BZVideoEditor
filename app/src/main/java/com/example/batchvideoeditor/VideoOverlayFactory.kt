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
import androidx.media3.common.OverlaySettings
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextOverlay
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Effects
import java.io.Closeable
import kotlin.math.PI
import kotlin.math.abs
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

        /**
         * videoWidth / videoHeight must be the actual
         * displayed dimensions of the source video.
         *
         * Defaults are only for backward compatibility.
         * BatchExportManager should pass real dimensions.
         */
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

            val frameAspect =
                frameWidth.toFloat() / frameHeight.toFloat()

            // -------------------------------------------------
            // LOGO
            // -------------------------------------------------

            if (
                config.logoEnabled &&
                config.logoUri != null
            ) {

                val bitmap = decodeLogo(
                    context,
                    config.logoUri
                )

                if (bitmap != null) {

                    bitmaps += bitmap

                    val anchors = anchorFor(
                        config.logoPosition
                    )

                    /*
                     * Logo size is based on video frame width.
                     * Keep the original image aspect ratio.
                     *
                     * The scale is normalized against the
                     * video frame instead of device screen DPI.
                     */

                    val logoWidthPercent =
                        config.logoScalePercent
                            .coerceIn(3f, 30f) / 100f

                    val logoAspect =
                        bitmap.width.toFloat() /
                            bitmap.height.toFloat()

                    val logoFrameAspect =
                        logoAspect / frameAspect

                    val baseScale =
                        logoWidthPercent * 1.5f

                    val scaleX = baseScale

                    val scaleY = if (logoFrameAspect > 0f) {
                        baseScale / logoFrameAspect
                    } else {
                        baseScale
                    }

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
                                scaleX,
                                scaleY
                            )
                            .build()

                    overlays +=
                        BitmapOverlay.createStaticBitmapOverlay(
                            bitmap,
                            settings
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

                /*
                 * Scrolling text size is proportional to
                 * video height.
                 *
                 * 4% of 1080p = approximately 43 pixels.
                 */

                val tickerSize = (
                    frameHeight * 0.04f
                ).toInt().coerceIn(18, 180)

                overlays += MovingTextOverlay(
                    text = config.tickerText,
                    sizePx = tickerSize,
                    color = config.tickerColor,
                    backgroundColor = when (config.tickerStyle) {
                        "Background" -> 0x99000000.toInt()
                        else -> Color.TRANSPARENT
                    },
                    position = config.tickerPosition,
                    mode = "Ticker",
                    direction = config.tickerDirection,
                    travelSeconds =
                        config.tickerRepeatSeconds.coerceIn(
                            2f,
                            300f
                        ),
                    repeatCount =
                        config.tickerRepeatCount.coerceIn(
                            0,
                            100
                        ),
                    intervalSeconds =
                        config.tickerIntervalSeconds.coerceIn(
                            0f,
                            60f
                        ),
                    alpha = 1f,
                    outline = config.tickerStyle == "Outline",
                    fixedPosition = "Center",
                    videoWidth = frameWidth,
                    videoHeight = frameHeight
                )
            }

            // -------------------------------------------------
            // TRANSPARENT WATERMARK
            // -------------------------------------------------

            if (
                config.watermarkEnabled &&
                config.watermarkText.isNotBlank()
            ) {

                /*
                 * Watermark text size is based on video height.
                 *
                 * Example:
                 * 1080p video, 5% = 54px.
                 * 720p video, 5% = 36px.
                 * 4K video, 5% = 108px.
                 */

                val watermarkSize = (
                    frameHeight *
                        (
                            config.watermarkSizePercent
                                .coerceIn(1f, 8f) / 100f
                        )
                ).toInt().coerceIn(12, 240)

                overlays += MovingTextOverlay(
                    text = config.watermarkText,
                    sizePx = watermarkSize,
                    color = Color.WHITE,
                    backgroundColor = Color.TRANSPARENT,
                    position = "Center",
                    mode = config.watermarkMotion,
                    direction = "Right to left",
                    travelSeconds =
                        config.watermarkRepeatSeconds.coerceIn(
                            1f,
                            120f
                        ),
                    repeatCount = 0,
                    intervalSeconds = 0f,
                    alpha = 0.78f,
                    outline = true,
                    fixedPosition =
                        config.watermarkFixedPosition,
                    videoWidth = frameWidth,
                    videoHeight = frameHeight
                )
            }

            return VideoOverlayFactory(
                overlays,
                bitmaps
            )
        }

        // -----------------------------------------------------
        // LOGO DECODER
        // -----------------------------------------------------

        private fun decodeLogo(
            context: Context,
            uri: Uri
        ): Bitmap? {

            return try {

                val options = BitmapFactory.Options().apply {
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

                "Top left" -> floatArrayOf(
                    -0.88f, 0.88f,
                    -1f, 1f
                )

                "Top right" -> floatArrayOf(
                    0.88f, 0.88f,
                    1f, 1f
                )

                "Bottom left" -> floatArrayOf(
                    -0.88f, -0.88f,
                    -1f, -1f
                )

                "Bottom right" -> floatArrayOf(
                    0.88f, -0.88f,
                    1f, -1f
                )

                "Center" -> floatArrayOf(
                    0f, 0f,
                    0f, 0f
                )

                else -> floatArrayOf(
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

    /*
     * Android Layout.getDesiredWidth is used instead of
     * a simple Paint.measureText call.
     *
     * This gives better width estimation for complex scripts
     * including Myanmar combining characters.
     */

    private val measuredTextWidth: Float by lazy {

        try {

            Layout.getDesiredWidth(
                text,
                textPaint
            ).coerceAtLeast(sizePx.toFloat())

        } catch (_: Exception) {

            textPaint.measureText(text)
                .coerceAtLeast(sizePx.toFloat())
        }
    }

    private val textHalfWidth: Float
        get() = (
            measuredTextWidth /
                safeWidth.toFloat()
        ).coerceIn(0.01f, 1.5f) / 2f

    override fun getText(
        presentationTimeUs: Long
    ): SpannableString {

        val result = SpannableString(text)

        if (result.isNotEmpty()) {

            /*
             * false means the size is in actual pixels,
             * not density-independent pixels.
             */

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

                result.setSpan(
                    ForegroundColorSpan(color),
                    0,
                    result.length,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )

            } else {

                result.setSpan(
                    ForegroundColorSpan(color),
                    0,
                    result.length,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }

            result.setSpan(
                StyleSpan(Typeface.BOLD),
                0,
                result.length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )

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
            presentationTimeUs.coerceAtLeast(0L) /
                1_000_000.0

        val halfWidth = textHalfWidth

        val horizontalLimit = (
            1f - halfWidth
        ).coerceIn(0f, 0.98f)

        val verticalLimit = 0.82f

        var x = 0f
        var y = 0f

        var overlayAnchorX = 0f
        var visibleAlpha = alpha

        when (mode) {

            // -------------------------------------------------
            // SCROLLING TEXT
            // -------------------------------------------------

            "Ticker" -> {

                val travel = travelSeconds
                    .coerceAtLeast(0.5f)
                    .toDouble()

                val interval = intervalSeconds
                    .coerceAtLeast(0f)
                    .toDouble()

                val cycleDuration =
                    travel + interval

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

                    /*
                     * Move the complete text from outside
                     * one edge to outside the opposite edge.
                     *
                     * The overlay anchor is changed together
                     * with the frame position so long text
                     * is not cut off at the edges.
                     */

                    if (
                        direction == "Left to right"
                    ) {

                        x = -1f - halfWidth +
                            progress * (2f + halfWidth * 2f)

                        overlayAnchorX = 1f

                    } else {

                        x = 1f + halfWidth -
                            progress * (2f + halfWidth * 2f)

                        overlayAnchorX = -1f
                    }

                    y = when (position) {

                        "Top" -> 0.78f

                        "Bottom" -> -0.78f

                        else -> 0f
                    }
                }
            }

            // -------------------------------------------------
            // FIXED POSITION
            // -------------------------------------------------

            "Fixed" -> {

                val point = fixedAnchor(
                    fixedPosition
                )

                x = point[0].coerceIn(
                    -horizontalLimit,
                    horizontalLimit
                )

                y = point[1]
            }

            // -------------------------------------------------
            // CORNER TO CORNER
            // -------------------------------------------------

            "Corner to Corner" -> {

                val step = travelSeconds
                    .coerceAtLeast(0.5f)
                    .toDouble()

                val cornerIndex =
                    floor(seconds / step).toInt() % 4

                val point = cornerAnchor(
                    cornerIndex
                )

                x = (
                    point[0] * horizontalLimit
                )

                y = (
                    point[1] * verticalLimit
                )
            }

            // -------------------------------------------------
            // HORIZONTAL
            // -------------------------------------------------

            "Horizontal" -> {

                val cycle = (
                    seconds /
                        travelSeconds.coerceAtLeast(0.5f)
                ) % 1.0

                val wave = sin(
                    cycle * 2.0 * PI
                ).toFloat()

                x = wave * horizontalLimit
                y = 0f
            }

            // -------------------------------------------------
            // VERTICAL
            // -------------------------------------------------

            "Vertical" -> {

                val cycle = (
                    seconds /
                        travelSeconds.coerceAtLeast(0.5f)
                ) % 1.0

                val wave = sin(
                    cycle * 2.0 * PI
                ).toFloat()

                x = 0f
                y = wave * verticalLimit
            }

            // -------------------------------------------------
            // DIAGONAL
            // -------------------------------------------------

            "Diagonal" -> {

                val cycle = (
                    seconds /
                        travelSeconds.coerceAtLeast(0.5f)
                ) % 1.0

                val wave = sin(
                    cycle * 2.0 * PI
                ).toFloat()

                x = wave * horizontalLimit
                y = -wave * verticalLimit
            }

            // -------------------------------------------------
            // DEFAULT BOUNCE
            // -------------------------------------------------

            else -> {

                val cycle = (
                    seconds /
                        travelSeconds.coerceAtLeast(0.5f)
                ) % 1.0

                x = (
                    sin(cycle * 2.0 * PI).toFloat() *
                        horizontalLimit
                )

                y = (
                    cos(cycle * 2.0 * PI).toFloat() *
                        verticalLimit
                )
            }
        }

        return StaticOverlaySettings.Builder()
            .setBackgroundFrameAnchor(
                x.coerceIn(-1.5f, 1.5f),
                y.coerceIn(-1f, 1f)
            )
            .setOverlayFrameAnchor(
                overlayAnchorX.coerceIn(-1f, 1f),
                0f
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

            "Top left" -> floatArrayOf(
                -0.82f, 0.78f
            )

            "Top center" -> floatArrayOf(
                0f, 0.78f
            )

            "Top right" -> floatArrayOf(
                0.82f, 0.78f
            )

            "Middle left" -> floatArrayOf(
                -0.82f, 0f
            )

            "Middle right" -> floatArrayOf(
                0.82f, 0f
            )

            "Bottom left" -> floatArrayOf(
                -0.82f, -0.78f
            )

            "Bottom center" -> floatArrayOf(
                0f, -0.78f
            )

            "Bottom right" -> floatArrayOf(
                0.82f, -0.78f
            )

            else -> floatArrayOf(
                0f, 0f
            )
        }
    }

    // ---------------------------------------------------------
    // CORNER POSITIONS
    // ---------------------------------------------------------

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
