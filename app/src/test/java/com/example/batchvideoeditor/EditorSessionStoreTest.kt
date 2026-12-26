package com.example.batchvideoeditor

import org.junit.Assert.assertEquals
import org.junit.Test

class EditorSessionStoreTest {
    @Test fun restoresSelectedMediaAndExportSettings() {
        val draft = EditorDraft(
            videos = listOf("content://media/video/1", "content://media/video/2"),
            logo = "content://media/image/3", logoEnabled = true, logoPosition = "Bottom left", logoScale = 19f,
            photo = "content://media/image/4", photoPosition = "Both", photoDuration = 7,
            tickerEnabled = true, tickerText = "Hello", tickerDirection = "Left to right",
            tickerPosition = "Top", tickerSpeed = 12f, tickerColor = "Yellow", tickerStyle = "Outline",
            tickerRepeat = 3, tickerInterval = 2, watermarkEnabled = true, watermarkText = "Studio",
            watermarkSize = 5f, watermarkOpacity = 60f, watermarkMotion = "Fixed",
            watermarkPosition = "Center", watermarkSpeed = 8f, frameRate = "60 FPS", resolution = "720p"
        )
        assertEquals(draft, EditorSessionStore.decodeDraft(EditorSessionStore.encodeDraft(draft)))
    }

    @Test fun handlesIncompleteOrInvalidSavedDraft() {
        assertEquals(EditorDraft(), EditorSessionStore.decodeDraft("not json"))
        assertEquals(EditorDraft(), EditorSessionStore.decodeDraft("{}"))
    }
}
