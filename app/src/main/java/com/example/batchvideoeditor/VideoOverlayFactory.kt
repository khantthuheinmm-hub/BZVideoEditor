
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
    val tickerRepeatSeconds: Float = 30f,
    val tickerColor: Int = Color.WHITE,
    val tickerStyle: String = "Background",

    val watermarkEnabled: Boolean = false,
    val watermarkText: String = "",
    val watermarkSizePercent: Float = 4f,
    val watermarkMotion: String = "Moving",
    val watermarkRepeatSeconds: Float = 15f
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
            if (!it.isRecycled) it.recycle()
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

                    // Normalized scale. Keep the logo within the video frame.
                    val scale = (
                        config.logoScalePercent.coerceIn(3f, 30f) / 100f
                    ) * 1.5f

                    val settings = StaticOverlaySettings.Builder()
                        .setBackgroundFrameAnchor(anchors[0], anchors[1])
                        .setOverlayFrameAnchor(anchors[2], anchors[3])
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
                    backgroundColor = if (config.tickerStyle == "Background") {
                        0x99000000.toInt()
                    } else {
                        Color.TRANSPARENT
                    },
                    position = config.tickerPosition,
                    motion = TextMotion.SCROLL,
                    direction = config.tickerDirection,
                    repeatSeconds = config.tickerRepeatSeconds.coerceIn(2f, 300f),
                    alpha = 1f,
                    outline = config.tickerStyle == "Outline"
                )
            }

            if (config.watermarkEnabled && config.watermarkText.isNotBlank()) {
                overlays += MovingTextOverlay(
                    text = config.watermarkText,
                    sizePx = (config.watermarkSizePercent.coerceIn(1f, 8f) * 18f)
                        .toInt()
                        .coerceIn(18, 120),
                    color = Color.WHITE,
                    backgroundColor = Color.TRANSPARENT,
                    position = "Center",
                    motion = if (config.watermarkMotion == "Moving") {
                        TextMotion.BOUNCE
                    } else {
                        TextMotion.FIXED
                    },
                    direction = "Right to left",
                    repeatSeconds = config.watermarkRepeatSeconds.coerceIn(2f, 120f),
                    alpha = 0.78f,
                    outline = true
                )
            }

            return VideoOverlayFactory(overlays, bitmaps)
        }

        private fun decodeLogo(context: Context, uri: Uri): Bitmap? {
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

private enum class TextMotion {
    SCROLL,
    BOUNCE,
    FIXED
}

private class OutlineCharacterStyle(
    private val strokeColor: Int
) : CharacterStyle() {

    override fun updateDrawState(textPaint: android.text.TextPaint) {
        textPaint.style = Paint.Style.STROKE
        textPaint.strokeWidth = 2.5f
        textPaint.color = strokeColor
        textPaint.alpha = 210
    }
}

private class MovingTextOverlay(
    private val text: String,
    private val sizePx: Int,
    private val color: Int,
    private val backgroundColor: Int,
    private val position: String,
    private val motion: TextMotion,
    private val direction: String,
    private val repeatSeconds: Float,
    private val alpha: Float,
    private val outline: Boolean
) : TextOverlay() {

    override fun getText(presentationTimeUs: Long): SpannableString {
        val result = SpannableString(text)

        if (result.isNotEmpty()) {
            result.setSpan(
                android.text.style.AbsoluteSizeSpan(sizePx, true),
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

        val safeSeconds = repeatSeconds.coerceAtLeast(0.1f)
        val seconds = presentationTimeUs.coerceAtLeast(0L) / 1_000_000.0
        val rawCycle = seconds / safeSeconds
        val cycle = rawCycle - floor(rawCycle)

        val x = when (motion) {
            TextMotion.SCROLL -> {
                if (direction == "Left to right") {
                    -0.75f + (cycle * 1.5).toFloat()
                } else {
                    0.75f - (cycle * 1.5).toFloat()
                }
            }

            TextMotion.BOUNCE -> {
                sin(cycle * 2.0 * PI).toFloat() * 0.55f
            }

            TextMotion.FIXED -> 0f
        }

        val y = when (position) {
            "Top" -> 0.78f
            "Bottom" -> -0.78f
            else -> {
                if (motion == TextMotion.BOUNCE) {
                    cos(cycle * 2.0 * PI).toFloat() * 0.45f
                } else {
                    0f
                }
            }
        }

        return StaticOverlaySettings.Builder()
            .setBackgroundFrameAnchor(x, y)
            .setOverlayFrameAnchor(0f, 0f)
            .setAlphaScale(alpha)
            .build()
    }
}
