
package com.example.batchvideoeditor

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Bg = Color(0xFF0B0F14)
private val Panel = Color(0xFF151C25)
private val Accent = Color(0xFF7C5CFF)
private val Muted = Color(0xFF9AA6B2)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            EditorApp()
        }
    }
}

@Composable
fun EditorApp() {
    val context = LocalContext.current

    var selectedVideos by remember {
        mutableStateOf<List<Uri>>(emptyList())
    }

    var logoUri by remember {
        mutableStateOf<Uri?>(null)
    }

    var logoEnabled by remember {
        mutableStateOf(true)
    }

    var logoPosition by remember {
        mutableStateOf("Top right")
    }

    var logoScale by remember {
        mutableFloatStateOf(12f)
    }

    var tickerText by remember {
        mutableStateOf("")
    }

    var tickerEnabled by remember {
        mutableStateOf(false)
    }

    var tickerDirection by remember {
        mutableStateOf("Right to left")
    }

    var tickerPosition by remember {
        mutableStateOf("Bottom")
    }

    var tickerRepeat by remember {
        mutableFloatStateOf(30f)
    }

    var watermark by remember {
        mutableStateOf("")
    }

    var watermarkEnabled by remember {
        mutableStateOf(false)
    }

    var watermarkSize by remember {
        mutableFloatStateOf(4f)
    }

    var watermarkMotion by remember {
        mutableStateOf("Moving")
    }

    var watermarkRepeat by remember {
        mutableFloatStateOf(15f)
    }

    var status by remember {
        mutableStateOf(
            "Choose a design, then select up to 100 videos."
        )
    }

    var isExporting by remember {
        mutableStateOf(false)
    }

    var exportProgress by remember {
        mutableFloatStateOf(0f)
    }

    var exportManager by remember {
        mutableStateOf<BatchExportManager?>(null)
    }

    DisposableEffect(Unit) {
        onDispose {
            exportManager?.release()
            exportManager = null
        }
    }

    // VIDEO PICKER
    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->

        if (!isExporting) {
            val limitedUris = uris.take(100)

            var persistentCount = 0

            limitedUris.forEach { uri ->
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                    persistentCount++
                } catch (_: SecurityException) {
                    // The selected URI may still be readable
                    // during the current granted access period.
                } catch (_: Exception) {
                    // Continue processing the other selected videos.
                }
            }

            selectedVideos = limitedUris

            status = when {
                limitedUris.isEmpty() -> {
                    "No videos selected."
                }

                persistentCount == limitedUris.size -> {
                    "${limitedUris.size} video(s) selected."
                }

                else -> {
                    "${limitedUris.size} video(s) selected. " +
                        "$persistentCount persistent access grant(s)."
                }
            }
        }
    }

    // LOGO PICKER
    val logoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->

        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )

                logoUri = uri
                status = "Logo image selected."

            } catch (error: SecurityException) {
                // Keep the returned URI for immediate use even if
                // persistent permission could not be obtained.
                logoUri = uri
                status = "Logo selected. Persistent access unavailable."

            } catch (error: Exception) {
                logoUri = uri
                status = "Logo selected, but access could not be saved."
            }
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            background = Bg,
            surface = Panel,
            onBackground = Color.White,
            onSurface = Color.White
        )
    ) {
        Scaffold(
            containerColor = Bg
        ) { padding ->

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {

                // HEADER
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = Accent,
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(
                                Icons.Default.Movie,
                                contentDescription = null,
                                modifier = Modifier.padding(12.dp),
                                tint = Color.White
                            )
                        }

                        Spacer(Modifier.width(12.dp))

                        Column(
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                "BATCH VIDEO",
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Black
                            )

                            Text(
                                "LOGO • TEXT • WATERMARK",
                                color = Muted,
                                fontSize = 11.sp
                            )
                        }

                        Surface(
                            color = Color(0xFF202A36),
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(
                                "BETA",
                                modifier = Modifier.padding(
                                    horizontal = 12.dp,
                                    vertical = 6.dp
                                ),
                                color = Color(0xFFB9A9FF),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // DESIGN SECTION
                item {
                    SectionTitle("01  DESIGN")
                }

                // LOGO SETTINGS
                item {
                    PanelCard {

                        Row(
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    "Logo overlay",
                                    fontWeight = FontWeight.SemiBold
                                )

                                Text(
                                    if (logoUri == null) {
                                        "No logo selected"
                                    } else {
                                        "Logo image selected"
                                    },
                                    color = Muted,
                                    fontSize = 12.sp
                                )
                            }

                            Switch(
                                checked = logoEnabled,
                                onCheckedChange = {
                                    logoEnabled = it
                                },
                                enabled = !isExporting
                            )
                        }

                        Button(
                            onClick = {
                                logoPicker.launch(arrayOf("image/*"))
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !isExporting
                        ) {
                            Icon(
                                Icons.Default.Image,
                                contentDescription = null
                            )

                            Spacer(Modifier.width(8.dp))

                            Text("Choose logo image")
                        }

                        if (logoEnabled) {

                            Text("Logo position")

                            ChoiceChips(
                                options = listOf(
                                    "Top left",
                                    "Top right",
                                    "Bottom left",
                                    "Bottom right",
                                    "Center"
                                ),
                                selected = logoPosition,
                                enabled = !isExporting
                            ) {
                                logoPosition = it
                            }

                            Text(
                                "Logo width: ${logoScale.toInt()}% of video",
                                color = Muted,
                                fontSize = 12.sp
                            )

                            Slider(
                                value = logoScale,
                                onValueChange = {
                                    logoScale = it
                                },
                                valueRange = 3f..30f,
                                enabled = !isExporting
                            )
                        }
                    }
                }

                // SCROLLING TEXT
                item {
                    PanelCard {

                        Row(
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    "Scrolling text",
                                    fontWeight = FontWeight.SemiBold
                                )

                                Text(
                                    "Ticker text overlay",
                                    color = Muted,
                                    fontSize = 12.sp
                                )
                            }

                            Switch(
                                checked = tickerEnabled,
                                onCheckedChange = {
                                    tickerEnabled = it
                                },
                                enabled = !isExporting
                            )
                        }

                        if (tickerEnabled) {

                            OutlinedTextField(
                                value = tickerText,
                                onValueChange = {
                                    tickerText = it
                                },
                                label = {
                                    Text("Enter scrolling text")
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !isExporting
                            )

                            Text("Direction")

                            ChoiceChips(
                                options = listOf(
                                    "Right to left",
                                    "Left to right"
                                ),
                                selected = tickerDirection,
                                enabled = !isExporting
                            ) {
                                tickerDirection = it
                            }

                            Text("Position")

                            ChoiceChips(
                                options = listOf(
                                    "Top",
                                    "Center",
                                    "Bottom"
                                ),
                                selected = tickerPosition,
                                enabled = !isExporting
                            ) {
                                tickerPosition = it
                            }

                            Text(
                                "Repeat every ${tickerRepeat.toInt()} seconds",
                                color = Muted,
                                fontSize = 12.sp
                            )

                            Slider(
                                value = tickerRepeat,
                                onValueChange = {
                                    tickerRepeat = it
                                },
                                valueRange = 5f..300f,
                                enabled = !isExporting
                            )
                        }
                    }
                }

                // WATERMARK
                item {
                    PanelCard {

                        Row(
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    "Moving watermark",
                                    fontWeight = FontWeight.SemiBold
                                )

                                Text(
                                    "Text watermark overlay",
                                    color = Muted,
                                    fontSize = 12.sp
                                )
                            }

                            Switch(
                                checked = watermarkEnabled,
                                onCheckedChange = {
                                    watermarkEnabled = it
                                },
                                enabled = !isExporting
                            )
                        }

                        if (watermarkEnabled) {

                            OutlinedTextField(
                                value = watermark,
                                onValueChange = {
                                    watermark = it
                                },
                                label = {
                                    Text("Watermark text")
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !isExporting
                            )

                            Text(
                                "Text size: ${watermarkSize.toInt()}% of video width",
                                color = Muted,
                                fontSize = 12.sp
                            )

                            Slider(
                                value = watermarkSize,
                                onValueChange = {
                                    watermarkSize = it
                                },
                                valueRange = 1f..12f,
                                enabled = !isExporting
                            )

                            Text("Watermark movement")

                            ChoiceChips(
                                options = listOf(
                                    "Moving",
                                    "Fixed"
                                ),
                                selected = watermarkMotion,
                                enabled = !isExporting
                            ) {
                                watermarkMotion = it
                            }

                            Text(
                                "Move/repeat interval: ${watermarkRepeat.toInt()} seconds",
                                color = Muted,
                                fontSize = 12.sp
                            )

                            Slider(
                                value = watermarkRepeat,
                                onValueChange = {
                                    watermarkRepeat = it
                                },
                                valueRange = 3f..120f,
                                enabled = !isExporting
                            )
                        }
                    }
                }

                // VIDEO SECTION
                item {
                    SectionTitle("02  BATCH VIDEOS")
                }

                // VIDEO PICKER
                item {
                    PanelCard {

                        Row(
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    "Selected videos",
                                    fontWeight = FontWeight.SemiBold
                                )

                                Text(
                                    "${selectedVideos.size} / 100 selected",
                                    color = Muted,
                                    fontSize = 12.sp
                                )
                            }

                            Icon(
                                Icons.Default.VideoLibrary,
                                contentDescription = null,
                                tint = Accent,
                                modifier = Modifier.size(28.dp)
                            )
                        }

                        Button(
                            onClick = {
                                videoPicker.launch(arrayOf("video/*"))
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !isExporting
                        ) {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = null
                            )

                            Spacer(Modifier.width(8.dp))

                            Text("Select videos")
                        }

                        if (selectedVideos.isNotEmpty()) {

                            OutlinedButton(
                                onClick = {
                                    selectedVideos = emptyList()
                                    status = "Video selection cleared."
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !isExporting
                            ) {
                                Text("Clear selection")
                            }
                        }

                        Text(
                            "Select up to 100 videos. Original files are not overwritten.",
                            color = Muted,
                            fontSize = 11.sp
                        )
                    }
                }

                // EXPORT SECTION
                item {
                    PanelCard {

                        Text(
                            "03  EXPORT",
                            fontWeight = FontWeight.Bold
                        )

                        Text(
                            status,
                            color = Muted,
                            fontSize = 12.sp
                        )

                        if (isExporting) {

                            LinearProgressIndicator(
                                progress = exportProgress.coerceIn(0f, 1f),
                                modifier = Modifier.fillMaxWidth()
                            )

                            Text(
                                "${(exportProgress * 100).toInt()}%",
                                color = Muted,
                                fontSize = 11.sp
                            )

                            OutlinedButton(
                                onClick = {
                                    exportManager?.cancel()
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = null
                                )

                                Spacer(Modifier.width(8.dp))

                                Text("Cancel export")
                            }

                        } else {

                            Button(
                                onClick = {

                                    if (selectedVideos.isEmpty()) {

                                        status = "Select at least one video first."

                                    } else {

                                        val overlayConfig = VideoOverlayConfig(

                                            logoUri = if (logoEnabled) {
                                                logoUri
                                            } else {
                                                null
                                            },

                                            logoEnabled = logoEnabled,
                                            logoPosition = logoPosition,
                                            logoScalePercent = logoScale,

                                            tickerEnabled = tickerEnabled,
                                            tickerText = tickerText,
                                            tickerDirection = tickerDirection,
                                            tickerPosition = tickerPosition,
                                            tickerRepeatSeconds = tickerRepeat,

                                            watermarkEnabled = watermarkEnabled,
                                            watermarkText = watermark,
                                            watermarkSizePercent = watermarkSize,
                                            watermarkMotion = watermarkMotion,
                                            watermarkRepeatSeconds = watermarkRepeat
                                        )

                                        val manager = BatchExportManager(
                                            context = context,

                                            callback = object : BatchExportManager.Callback {

                                                override fun onBatchStarted(total: Int) {
                                                    isExporting = true
                                                    exportProgress = 0f

                                                    status =
                                                        "Starting batch export: $total video(s)."
                                                }

                                                override fun onVideoStarted(
                                                    index: Int,
                                                    total: Int,
                                                    source: Uri
                                                ) {
                                                    exportProgress = 0f

                                                    status =
                                                        "Exporting video $index of $total..."
                                                }

                                                override fun onProgress(
                                                    index: Int,
                                                    total: Int,
                                                    percent: Int
                                                ) {
                                                    exportProgress =
                                                        percent.coerceIn(0, 100) / 100f

                                                    status =
                                                        "Exporting video $index of $total... $percent%"
                                                }

                                                override fun onVideoSaved(
                                                    index: Int,
                                                    total: Int,
                                                    savedUri: Uri
                                                ) {
                                                    status =
                                                        "Video $index of $total saved to Movies/BZVideoEditor."
                                                }

                                                override fun onVideoFailed(
                                                    index: Int,
                                                    total: Int,
                                                    message: String
                                                ) {
                                                    status =
                                                        "Video $index of $total failed: $message"
                                                }

                                                override fun onBatchFinished(
                                                    successCount: Int,
                                                    failedCount: Int,
                                                    cancelled: Boolean
                                                ) {
                                                    isExporting = false

                                                    exportProgress =
                                                        if (successCount + failedCount > 0) {
                                                            1f
                                                        } else {
                                                            0f
                                                        }

                                                    status = if (cancelled) {
                                                        "Export cancelled. Saved: $successCount, failed: $failedCount."
                                                    } else {
                                                        "Batch finished. Success: $successCount, failed: $failedCount."
                                                    }

                                                    exportManager?.release()
                                                    exportManager = null
                                                }
                                            },

                                            overlayConfig = overlayConfig
                                        )

                                        exportManager = manager
                                        manager.start(selectedVideos)
                                    }
                                },

                                modifier = Modifier.fillMaxWidth(),

                                enabled = selectedVideos.isNotEmpty() && !isExporting

                            ) {
                                Icon(
                                    Icons.Default.AutoAwesome,
                                    contentDescription = null
                                )

                                Spacer(Modifier.width(8.dp))

                                Text("Start batch export")
                            }
                        }

                        Text(
                            "Exported videos are saved in the Movies/BZVideoEditor folder.",
                            color = Muted,
                            fontSize = 11.sp
                        )
                    }
                }

                // FOOTER
                item {
                    Text(
                        "BATCH VIDEO EDITOR  •  VERSION 0.1.0",
                        color = Muted,
                        fontSize = 10.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp)
                    )
                }
            }
        }
    }
}

// SECTION TITLE
@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        color = Color(0xFFB9A9FF),
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp
    )
}

// PANEL CARD
@Composable
private fun PanelCard(
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        color = Panel,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

// CHOICE CHIPS
@Composable
private fun ChoiceChips(
    options: List<String>,
    selected: String,
    enabled: Boolean = true,
    onSelect: (String) -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        options.chunked(3).forEach { rowOptions ->

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                rowOptions.forEach { option ->

                    FilterChip(
                        selected = selected == option,

                        onClick = {
                            onSelect(option)
                        },

                        enabled = enabled,

                        label = {
                            Text(
                                option,
                                fontSize = 11.sp
                            )
                        }
                    )
                }
            }
        }
    }
}
