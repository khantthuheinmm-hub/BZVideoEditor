package com.example.batchvideoeditor

internal object ExportSettingsMath {
    fun targetShortSide(width: Int, height: Int, resolution: String): Int {
        val source = minOf(width, height).coerceAtLeast(1)
        val limit = when (resolution) {
            "1080p" -> 1080
            "720p" -> 720
            else -> source
        }
        return minOf(source, limit)
    }

    fun batchProgress(index: Int, total: Int, videoPercent: Int): Int {
        if (total <= 0) return 0
        val completed = (index - 1).coerceIn(0, total)
        return ((completed + videoPercent.coerceIn(0, 100) / 100.0) * 100 / total)
            .toInt().coerceIn(0, 99)
    }
}
