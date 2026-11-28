package com.example.batchvideoeditor

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
        setContent { EditorApp() }
    }
}

@Composable
fun EditorApp() {
    var selectedVideos by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var logoUri by remember { mutableStateOf<Uri?>(null) }
    var logoEnabled by remember { mutableStateOf(true) }
    var logoPosition by remember { mutableStateOf("Top right") }
    var logoScale by remember { mutableFloatStateOf(12f) }
    var tickerText by remember { mutableStateOf("") }
    var tickerEnabled by remember { mutableStateOf(false) }
    var tickerDirection by remember { mutableStateOf("Right to left") }
    var tickerPosition by remember { mutableStateOf("Bottom") }
    var tickerRepeat by remember { mutableStateOf(30f) }
    var watermark by remember { mutableStateOf("") }
    var watermarkEnabled by remember { mutableStateOf(false) }
    var watermarkSize by remember { mutableFloatStateOf(4f) }
    var watermarkMotion by remember { mutableStateOf("Moving") }
    var watermarkRepeat by remember { mutableFloatStateOf(15f) }
    var status by remember { mutableStateOf("Choose a design, then select up to 100 videos.") }

    val videoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        selectedVideos = uris.take(100)
        status = "${selectedVideos.size} video(s) selected."
    }
    val logoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> logoUri = uri }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent, background = Bg, surface = Panel,
            onBackground = Color.White, onSurface = Color.White
        )
    ) {
        Scaffold(containerColor = Bg) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(color = Accent, shape = RoundedCornerShape(14.dp)) {
                            Icon(Icons.Default.Movie, null, modifier = Modifier.padding(12.dp), tint = Color.White)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("BATCH VIDEO", fontSize = 21.sp, fontWeight = FontWeight.Black)
                            Text("LOGO • TEXT • WATERMARK", color = Muted, fontSize = 11.sp)
                        }
                        Surface(color = Color(0xFF202A36), shape = RoundedCornerShape(50)) {
                            Text("BETA", modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                color = Color(0xFFB9A9FF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                item { SectionTitle("01  DESIGN") }
                item {
                    PanelCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Logo overlay", fontWeight = FontWeight.SemiBold)
                                Text(if (logoUri == null) "No logo selected" else "Logo image selected", color = Muted, fontSize = 12.sp)
                            }
                            Switch(checked = logoEnabled, onCheckedChange = { logoEnabled = it })
                        }
                        Button(onClick = { logoPicker.launch("image/*") }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.Image, null); Spacer(Modifier.width(8.dp)); Text("Choose logo image")
                        }
                        if (logoEnabled) {
                            Text("Position")
                            ChoiceChips(listOf("Top left", "Top right", "Bottom left", "Bottom right", "Center", "Custom"), logoPosition) { logoPosition = it }
                            Text("Logo width: ${logoScale.toInt()}% of video", color = Muted, fontSize = 12.sp)
                            Slider(value = logoScale, onValueChange = { logoScale = it }, valueRange = 3f..30f)
                        }
                    }
                }
                item {
                    PanelCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Scrolling text", fontWeight = FontWeight.SemiBold)
                                Text("Ticker text overlay", color = Muted, fontSize = 12.sp)
                            }
                            Switch(checked = tickerEnabled, onCheckedChange = { tickerEnabled = it })
                        }
                        if (tickerEnabled) {
                            OutlinedTextField(tickerText, { tickerText = it }, label = { Text("Enter scrolling text") }, modifier = Modifier.fillMaxWidth())
                            Text("Direction")
                            ChoiceChips(listOf("Right to left", "Left to right"), tickerDirection) { tickerDirection = it }
                            Text("Position")
                            ChoiceChips(listOf("Top", "Center", "Bottom"), tickerPosition) { tickerPosition = it }
                            Text("Repeat every ${tickerRepeat.toInt()} seconds", color = Muted, fontSize = 12.sp)
                            Slider(tickerRepeat, { tickerRepeat = it }, valueRange = 5f..300f)
                        }
                    }
                }
                item {
                    PanelCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Moving watermark", fontWeight = FontWeight.SemiBold)
                                Text("Text watermark overlay", color = Muted, fontSize = 12.sp)
                            }
                            Switch(checked = watermarkEnabled, onCheckedChange = { watermarkEnabled = it })
                        }
                        if (watermarkEnabled) {
                            OutlinedTextField(watermark, { watermark = it }, label = { Text("Watermark text") }, modifier = Modifier.fillMaxWidth())
                            Text("Text size: ${watermarkSize.toInt()}% of video width", color = Muted, fontSize = 12.sp)
                            Slider(watermarkSize, { watermarkSize = it }, valueRange = 1f..12f)
                            ChoiceChips(listOf("Moving", "Fixed"), watermarkMotion) { watermarkMotion = it }
                            Text("Move/repeat interval: ${watermarkRepeat.toInt()} seconds", color = Muted, fontSize = 12.sp)
                            Slider(watermarkRepeat, { watermarkRepeat = it }, valueRange = 3f..120f)
                        }
                    }
                }
                item { SectionTitle("02  BATCH VIDEOS") }
                item {
                    PanelCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Selected videos", fontWeight = FontWeight.SemiBold)
                                Text("${selectedVideos.size} / 100 selected", color = Muted, fontSize = 12.sp)
                            }
                            Icon(Icons.Default.VideoLibrary, null, tint = Accent, modifier = Modifier.size(28.dp))
                        }
                        Button(onClick = { videoPicker.launch(arrayOf("video/*")) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Select videos")
                        }
                        if (selectedVideos.isNotEmpty()) {
                            OutlinedButton(onClick = { selectedVideos = emptyList() }, modifier = Modifier.fillMaxWidth()) {
                                Text("Clear selection")
                            }
                        }
                        Text("Videos are selected through Android's system file picker. The original files are not overwritten.", color = Muted, fontSize = 11.sp)
                    }
                }
                item {
                    PanelCard {
                        Text("03  EXPORT", fontWeight = FontWeight.Bold)
                        Text(status, color = Muted, fontSize = 12.sp)
                        Button(
                            onClick = {
                                status = if (selectedVideos.isEmpty()) "Select at least one video first."
                                else "Project settings saved in this screen. Export engine is the next implementation stage."
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = selectedVideos.isNotEmpty()
                        ) {
                            Icon(Icons.Default.AutoAwesome, null); Spacer(Modifier.width(8.dp)); Text("Prepare batch export")
                        }
                        Text("Export processing is not connected in this starter build.", color = Color(0xFFFFC46B), fontSize = 11.sp)
                    }
                }
                item {
                    Text("BATCH VIDEO EDITOR  •  VERSION 0.1.0", color = Muted, fontSize = 10.sp,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = Color(0xFFB9A9FF), fontWeight = FontWeight.Bold, fontSize = 12.sp)
}

@Composable
private fun PanelCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(color = Panel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun ChoiceChips(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        options.chunked(3).forEach { rowOptions ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowOptions.forEach { option ->
                    FilterChip(
                        selected = selected == option,
                        onClick = { onSelect(option) },
                        label = { Text(option, fontSize = 11.sp) }
                    )
                }
            }
        }
    }
}
