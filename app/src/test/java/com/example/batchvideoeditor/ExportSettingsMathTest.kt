package com.example.batchvideoeditor

import org.junit.Assert.assertEquals
import org.junit.Test

class ExportSettingsMathTest {
    @Test fun limitsResolutionWithoutUpscalingPortraitOrLandscape() {
        assertEquals(1080, ExportSettingsMath.targetShortSide(2160, 3840, "1080p"))
        assertEquals(720, ExportSettingsMath.targetShortSide(3840, 2160, "720p"))
        assertEquals(480, ExportSettingsMath.targetShortSide(640, 480, "1080p"))
        assertEquals(2160, ExportSettingsMath.targetShortSide(3840, 2160, "Original"))
    }

    @Test fun reportsBatchProgressUntilCompletion() {
        assertEquals(0, ExportSettingsMath.batchProgress(1, 0, 50))
        assertEquals(25, ExportSettingsMath.batchProgress(1, 2, 50))
        assertEquals(75, ExportSettingsMath.batchProgress(2, 2, 50))
        assertEquals(99, ExportSettingsMath.batchProgress(2, 2, 100))
    }
}
