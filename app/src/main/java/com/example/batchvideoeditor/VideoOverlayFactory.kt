@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.example.batchvideoeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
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
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

data class VideoOverlayConfig(
    val logoUri: Uri? = null,
    val logoEnabled: Boolean = false,
    val logoPosition: String = "Top right",
    val logoScalePercent: Float = 12f,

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

    // Intro / Outro Photo
    val introOutroPhotoUri: Uri? = null,
    val introOutroPosition: String = "Off",
    val introOutroDurationSeconds: Int = 5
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

        return Effects(emptyList(), videoEffects)
    }

    override fun close() {
        ownedBitmaps.forEach {
            if (!it.isRecycled) {
                it.recycle()
            }
        }
    }

    companion object {

        fun create(
            context: Context,
            config: VideoOverlayConfig
        ): VideoOverlayFactory {

            val overlays = mutableListOf<TextureOverlay>()
            val bitmaps = mutableListOf<Bitmap>()

            if (config.logoEnabled && config.logoUri != null) {
                val bitmap = decodeLogo(context, config.logoUri)

                if (bitmap != null) {
                    bitmaps += bitmap

                    val anchors = anchorFor(config.logoPosition)

                    val scale = (
                        config.logoScalePercent.coerceIn(3f, 30f) / 100f
                    ) * 1.5f

                    val settings = StaticOverlaySettings.Builder()
                        .setBackgroundFrameAnchor(
                            anchors[0],
                            anchors[1]
                        )
                        .setOverlayFrameAnchor(
                            anchors[2],
                            anchors[3]
                        )
                        .setScale(scale, scale)
                        .build()

                    overlays += BitmapOverlay.createStaticBitmapOverlay(
                        bitmap,
                        settings
                    )
                }
            }

            if (config.tickerEnabled && config.tickerText.isNotBlank()) {
                overlays += MovingTextOverlay(
                    text = config.tickerText,
                    sizePx = 48,
                    color = config.tickerColor,
                    backgroundColor = when (config.tickerStyle) {
                        "Background" -> 0x99000000.toInt()
                        else -> Color.TRANSPARENT
                    },
                    position = config.tickerPosition,
                    mode = "Ticker",
                    direction = config.tickerDirection,
                    travelSeconds = config.tickerRepeatSeconds.coerceIn(
                        2f,
                        300f
                    ),
                    repeatCount = config.tickerRepeatCount.coerceIn(
                        0,
                        100
                    ),
                    intervalSeconds = config.tickerIntervalSeconds.coerceIn(
                        0f,
                        60f
                    ),
                    alpha = 1f,
                    outline = config.tickerStyle == "Outline",
                    fixedPosition = "Center"
                )
            }

            if (
                config.watermarkEnabled &&
                config.watermarkText.isNotBlank()
            ) {
                overlays += MovingTextOverlay(
                    text = config.watermarkText,
                    sizePx = (
                        config.watermarkSizePercent.coerceIn(1f, 8f) * 18f
                    ).toInt().coerceIn(18, 120),
                    color = Color.WHITE,
                    backgroundColor = Color.TRANSPARENT,
                    position = "Center",
                    mode = config.watermarkMotion,
                    direction = "Right to left",
                    travelSeconds = config.watermarkRepeatSeconds.coerceIn(
                        1f,
                        120f
                    ),
                    repeatCount = 0,
                    intervalSeconds = 0f,
                    alpha = 0.78f,
                    outline = true,
                    fixedPosition = config.watermarkFixedPosition
                )
            }

            return VideoOverlayFactory(overlays, bitmaps)
        }

        private fun decodeLogo(
            context: Context,
            uri: Uri
        ): Bitmap? {
            return try {
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it)
                }
            } catch (_: Exception) {
                null
            }
        }

        private fun anchorFor(position: String): FloatArray {
            return when (position) {
                "Top left" -> floatArrayOf(-0.88f, 0.88f, -1f, 1f)
                "Top right" -> floatArrayOf(0.88f, 0.88f, 1f, 1f)
                "Bottom left" -> floatArrayOf(-0.88f, -0.88f, -1f, -1f)
                "Bottom right" -> floatArrayOf(0.88f, -0.88f, 1f, -1f)
                "Center" -> floatArrayOf(0f, 0f, 0f, 0f)
                else -> floatArrayOf(0.88f, 0.88f, 1f, 1f)
            }
        }
    }
}

private class OutlineCharacterStyle(
    private val strokeColor: Int
) : CharacterStyle() {

    override fun updateDrawState(textPaint: TextPaint) {
        textPaint.style = Paint.Style.STROKE
        textPaint.strokeWidth = 2.5f
        textPaint.color = strokeColor
        textPaint.alpha = 220
    }
}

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
    private val fixedPosition: String
) : TextOverlay() {

    override fun getText(presentationTimeUs: Long): SpannableString {
        val result = SpannableString(text)

        if (result.isNotEmpty()) {
            result.setSpan(
                AbsoluteSizeSpan(sizePx, true),
                0,
                result.length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )

            if (outline) {
                result.setSpan(
                    OutlineCharacterStyle(color),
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

            if (backgroundColor != Color.TRANSPARENT) {
                result.setSpan(
                    BackgroundColorSpan(backgroundColor),
                    0,
                    result.length,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }

        return result
    }

    override fun getOverlaySettings(
        presentationTimeUs: Long
    ): OverlaySettings {

        val seconds =
            presentationTimeUs.coerceAtLeast(0L) / 1_000_000.0

        val textWidth = estimateTextHalfWidth()
        val horizontalLimit =
            (1f - textWidth).coerceIn(0.05f, 0.95f)
        val verticalLimit = 0.82f

        var x = 0f
        var y = 0f
        var overlayAnchorX = 0f
        var visibleAlpha = alpha

        when (mode) {

            "Ticker" -> {
                val travel =
                    travelSeconds.coerceAtLeast(0.5f).toDouble()
                val interval =
                    intervalSeconds.coerceAtLeast(0f).toDouble()
                val cycleDuration = travel + interval

                val cycleIndex =
                    floor(seconds / cycleDuration).toInt()
                val localTime =
                    seconds - cycleIndex * cycleDuration

                val finished =
                    repeatCount > 0 && cycleIndex >= repeatCount

                if (finished || localTime >= travel) {
                    visibleAlpha = 0f
                } else {
                    val progress = (
                        localTime / travel
                    ).toFloat().coerceIn(0f, 1f)

                    if (direction == "Left to right") {
                        x = -1f + progress * 2f
                        overlayAnchorX = 1f - progress * 2f
                    } else {
                        x = 1f - progress * 2f
                        overlayAnchorX = -1f + progress * 2f
                    }

                    y = when (position) {
                        "Top" -> 0.78f
                        "Bottom" -> -0.78f
                        else -> 0f
                    }
                }
            }

            "Fixed" -> {
                val point = fixedAnchor(fixedPosition)
                x = point[0]
                y = point[1]
            }

            "Corner to Corner" -> {
                val step =
                    travelSeconds.coerceAtLeast(0.5f).toDouble()
                val cornerIndex =
                    floor(seconds / step).toInt() % 4
                val point = cornerAnchor(cornerIndex)

                x = point[0] * horizontalLimit
                y = point[1] * verticalLimit
            }

            "Horizontal" -> {
                val cycle = (
                    seconds / travelSeconds.coerceAtLeast(0.5f)
                ) % 1.0
                val wave = sin(cycle * 2.0 * PI).toFloat()

                x = wave * horizontalLimit
                y = 0f
            }

            "Vertical" -> {
                val cycle = (
                    seconds / travelSeconds.coerceAtLeast(0.5f)
                ) % 1.0
                val wave = sin(cycle * 2.0 * PI).toFloat()

                x = 0f
                y = wave * verticalLimit
            }

            "Diagonal" -> {
                val cycle = (
                    seconds / travelSeconds.coerceAtLeast(0.5f)
                ) % 1.0
                val wave = sin(cycle * 2.0 * PI).toFloat()

                x = wave * horizontalLimit
                y = -wave * verticalLimit
            }

            else -> {
                val cycle = (
                    seconds / travelSeconds.coerceAtLeast(0.5f)
                ) % 1.0

                x =
                    sin(cycle * 2.0 * PI).toFloat() * horizontalLimit
                y =
                    cos(cycle * 2.0 * PI).toFloat() * verticalLimit
            }
        }

        return StaticOverlaySettings.Builder()
            .setBackgroundFrameAnchor(
                x.coerceIn(-1f, 1f),
                y.coerceIn(-1f, 1f)
            )
            .setOverlayFrameAnchor(
                overlayAnchorX.coerceIn(-1f, 1f),
                0f
            )
            .setAlphaScale(visibleAlpha)
            .build()
    }

    private fun estimateTextHalfWidth(): Float {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = sizePx.toFloat()
            typeface = Typeface.DEFAULT_BOLD
        }

        val widthPx = paint.measureText(text)

        return (widthPx / 2000f).coerceIn(0.03f, 0.85f)
    }

    private fun fixedAnchor(position: String): FloatArray {
        return when (position) {
            "Top left" -> floatArrayOf(-0.82f, 0.78f)
            "Top center" -> floatArrayOf(0f, 0.78f)
            "Top right" -> floatArrayOf(0.82f, 0.78f)

            "Middle left" -> floatArrayOf(-0.82f, 0f)
            "Middle right" -> floatArrayOf(0.82f, 0f)

            "Bottom left" -> floatArrayOf(-0.82f, -0.78f)
            "Bottom center" -> floatArrayOf(0f, -0.78f)
            "Bottom right" -> floatArrayOf(0.82f, -0.78f)

            else -> floatArrayOf(0f, 0f)
        }
    }

    private fun cornerAnchor(index: Int): FloatArray {
        return when (index) {
            0 -> floatArrayOf(-1f, 1f)
            1 -> floatArrayOf(1f, 1f)
            2 -> floatArrayOf(1f, -1f)
            else -> floatArrayOf(-1f, -1f)
        }
    }
}
