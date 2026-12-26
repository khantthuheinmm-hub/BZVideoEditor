package com.example.batchvideoeditor

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal data class EditorDraft(
    val videos: List<String> = emptyList(),
    val logo: String? = null,
    val logoEnabled: Boolean = false,
    val logoPosition: String = "Top right",
    val logoScale: Float = 12f,
    val photo: String? = null,
    val photoPosition: String = "Off",
    val photoDuration: Int = 5,
    val tickerEnabled: Boolean = false,
    val tickerText: String = "",
    val tickerDirection: String = "Right to left",
    val tickerPosition: String = "Bottom",
    val tickerSpeed: Float = 20f,
    val tickerColor: String = "White",
    val tickerStyle: String = "Background",
    val tickerRepeat: Int = 0,
    val tickerInterval: Int = 5,
    val watermarkEnabled: Boolean = false,
    val watermarkText: String = "",
    val watermarkSize: Float = 4f,
    val watermarkOpacity: Float = 75f,
    val watermarkMotion: String = "Bounce",
    val watermarkPosition: String = "Bottom right",
    val watermarkSpeed: Float = 5f,
    val frameRate: String = "Original",
    val resolution: String = "Original"
)

internal object EditorSessionStore {
    private fun prefs(context: Context) = context.getSharedPreferences("editor_session", Context.MODE_PRIVATE)

    fun loadDraft(context: Context): EditorDraft = decodeDraft(prefs(context).getString("draft", "{}") ?: "{}")

    internal fun decodeDraft(serialized: String): EditorDraft = runCatching {
        val json = JSONObject(serialized)
        fun uri(key: String) = json.optString(key).takeIf { it.isNotBlank() }
        fun float(key: String, default: Float) = json.optDouble(key, default.toDouble()).toFloat().takeIf { it.isFinite() } ?: default
        val videos = json.optJSONArray("videos") ?: JSONArray()
        EditorDraft(
            videos = (0 until minOf(videos.length(), 100)).mapNotNull { index ->
                videos.optString(index).takeIf { it.isNotBlank() }
            },
            logo = uri("logo"), logoEnabled = json.optBoolean("logoEnabled"),
            logoPosition = json.optString("logoPosition", "Top right"), logoScale = float("logoScale", 12f),
            photo = uri("photo"), photoPosition = json.optString("photoPosition", "Off"),
            photoDuration = json.optInt("photoDuration", 5),
            tickerEnabled = json.optBoolean("tickerEnabled"), tickerText = json.optString("tickerText"),
            tickerDirection = json.optString("tickerDirection", "Right to left"),
            tickerPosition = json.optString("tickerPosition", "Bottom"), tickerSpeed = float("tickerSpeed", 20f),
            tickerColor = json.optString("tickerColor", "White"), tickerStyle = json.optString("tickerStyle", "Background"),
            tickerRepeat = json.optInt("tickerRepeat", 0), tickerInterval = json.optInt("tickerInterval", 5),
            watermarkEnabled = json.optBoolean("watermarkEnabled"), watermarkText = json.optString("watermarkText"),
            watermarkSize = float("watermarkSize", 4f), watermarkOpacity = float("watermarkOpacity", 75f),
            watermarkMotion = json.optString("watermarkMotion", "Bounce"),
            watermarkPosition = json.optString("watermarkPosition", "Bottom right"), watermarkSpeed = float("watermarkSpeed", 5f),
            frameRate = json.optString("frameRate", "Original"), resolution = json.optString("resolution", "Original")
        )
    }.getOrDefault(EditorDraft())

    internal fun encodeDraft(draft: EditorDraft): String = JSONObject().apply {
            put("videos", JSONArray().apply { draft.videos.forEach { put(it.toString()) } })
            put("logo", draft.logo?.toString().orEmpty()); put("logoEnabled", draft.logoEnabled)
            put("logoPosition", draft.logoPosition); put("logoScale", draft.logoScale)
            put("photo", draft.photo?.toString().orEmpty()); put("photoPosition", draft.photoPosition); put("photoDuration", draft.photoDuration)
            put("tickerEnabled", draft.tickerEnabled); put("tickerText", draft.tickerText)
            put("tickerDirection", draft.tickerDirection); put("tickerPosition", draft.tickerPosition); put("tickerSpeed", draft.tickerSpeed)
            put("tickerColor", draft.tickerColor); put("tickerStyle", draft.tickerStyle)
            put("tickerRepeat", draft.tickerRepeat); put("tickerInterval", draft.tickerInterval)
            put("watermarkEnabled", draft.watermarkEnabled); put("watermarkText", draft.watermarkText)
            put("watermarkSize", draft.watermarkSize); put("watermarkOpacity", draft.watermarkOpacity)
            put("watermarkMotion", draft.watermarkMotion); put("watermarkPosition", draft.watermarkPosition); put("watermarkSpeed", draft.watermarkSpeed)
            put("frameRate", draft.frameRate); put("resolution", draft.resolution)
        }.toString()

    fun saveDraft(context: Context, draft: EditorDraft) {
        val json = encodeDraft(draft)
        val preferences = prefs(context)
        if (preferences.getString("draft", null) != json) preferences.edit().putString("draft", json).apply()
    }

    fun saveUpdate(context: Context, update: ExportForegroundService.ExportUpdate) {
        prefs(context).edit().putBoolean("exporting", update.exporting)
            .putString("status", update.status).putInt("progress", update.progress).apply()
    }

    fun loadUpdate(context: Context): ExportForegroundService.ExportUpdate {
        val preferences = prefs(context)
        val progress = preferences.getInt("progress", 0).coerceIn(0, 100)
        val status = if (preferences.getBoolean("exporting", false)) {
            "Previous export was interrupted. Check the gallery and start the remaining videos again."
        } else preferences.getString("status", "Select videos and configure any optional overlays.").orEmpty()
        return ExportForegroundService.ExportUpdate(status, progress, false)
    }
}
