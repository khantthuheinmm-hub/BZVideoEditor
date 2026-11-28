@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.example.batchvideoeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.text.Spannable
import android.text.SpannableString
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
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

/**
 * Configuration copied from the controls in MainActivity.
 * Positions use the same labels as the UI.
 */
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

    val watermarkEnabled: Boolean = false,
    val watermarkText: String = "",
    val watermarkSizePercent: Float = 4f,
    val watermarkMotion: String = "Moving",
    val watermarkRepeatSeconds: Float = 15f
)

/**
 * Creates Media3 video effects for one source video.
 *
 * Create one factory for each export. Close it after that export completes
 * or fails, before creating the effects for the next video.
 */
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
            /* audioProcessors = */ emptyList(),
            /* videoEffects = */ videoEffects
        )
    }

    override fun close() {
        // BitmapOverlay owns its GL texture. Recycle only the decoded source bitmap.
        ownedBitmaps.forEach { bitmap ->
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    companion object {
        fun create(context: Context, config: VideoOverlayConfig): VideoOverlayFactory {
            val overlays = mutableListOf<TextureOverlay>()
            val bitmaps = mutableListOf<Bitmap>()

            if (config.logoEnabled && config.logoUri != null) {
                val bitmap = decodeLogo(context, config.logoUri)

                if (bitmap != null) {
                    bitmaps += bitmap

                    val anchors = anchorFor(config.logoPosition)
                    val scale = (
                        config.logoScalePercent.coerceIn(3f, 30f) / 100f
                    ) * 2f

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
                    sizePx = 64,
                    color = Color.WHITE,
                    backgroundColor = 0x99000000.toInt(),
                    position = config.tickerPosition,
                    motion = TextMotion.SCROLL,
                    direction = config.tickerDirection,
                    repeatSeconds = config.tickerRepeatSeconds.coerceIn(5f, 300f),
                    alpha = 1f
                )
            }

            if (config.watermarkEnabled && config.watermarkText.isNotBlank()) {
                overlays += MovingTextOverlay(
                    text = config.watermarkText,
                    sizePx = (config.watermarkSizePercent.coerceIn(1f, 12f) * 24f)
                        .toInt()
                        .coerceIn(24, 180),
                    color = Color.WHITE,
                    backgroundColor = Color.TRANSPARENT,
                    position = "Center",
                    motion = if (config.watermarkMotion == "Moving") {
                        TextMotion.BOUNCE
                    } else {
                        TextMotion.FIXED
                    },
                    direction = "Right to left",
                    repeatSeconds = config.watermarkRepeatSeconds.coerceIn(3f, 120f),
                    alpha = 0.78f
                )
            }

            return VideoOverlayFactory(overlays, bitmaps)
        }

        private fun decodeLogo(context: Context, uri: Uri): Bitmap? {
            return try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    BitmapFactory.decodeStream(input)
                }
            } catch (_: Exception) {
                null
            }
        }

        private fun anchorFor(position: String): FloatArray {
            return when (position) {
                "Top left" -> floatArrayOf(-0.90f, 0.90f, -1f, 1f)
                "Top right" -> floatArrayOf(0.90f, 0.90f, 1f, 1f)
                "Bottom left" -> floatArrayOf(-0.90f, -0.90f, -1f, -1f)
                "Bottom right" -> floatArrayOf(0.90f, -0.90f, 1f, -1f)
                "Center" -> floatArrayOf(0f, 0f, 0f, 0f)
                else -> floatArrayOf(0.90f, 0.90f, 1f, 1f)
            }
        }
    }
}

private enum class TextMotion {
    SCROLL,
    BOUNCE,
    FIXED
}

/**
 * Timestamp-driven text overlay. Media3 requests the text and settings for
 * each presentation timestamp, so the animation is rendered into video frames.
 */
private class MovingTextOverlay(
    private val text: String,
    private val sizePx: Int,
    private val color: Int,
    private val backgroundColor: Int,
    private val position: String,
    private val motion: TextMotion,
    private val direction: String,
    private val repeatSeconds: Float,
    private val alpha: Float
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

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
        val safeRepeatSeconds = repeatSeconds.coerceAtLeast(0.1f)
        val seconds = presentationTimeUs.coerceAtLeast(0L) / 1_000_000.0
        val rawCycle = seconds / safeRepeatSeconds
        val cycle = rawCycle - floor(rawCycle)

        val x = when (motion) {
            TextMotion.SCROLL -> {
                if (direction == "Left to right") {
                    -0.92f + (cycle * 1.84).toFloat()
                } else {
                    0.92f - (cycle * 1.84).toFloat()
                }
            }

            TextMotion.BOUNCE -> {
                sin(cycle * 2.0 * PI).toFloat() * 0.72f
            }

            TextMotion.FIXED -> 0f
        }

        val y = when (position) {
            "Top" -> 0.82f
            "Bottom" -> -0.82f
            else -> {
                if (motion == TextMotion.BOUNCE) {
                    cos(cycle * 2.0 * PI).toFloat() * 0.58f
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
