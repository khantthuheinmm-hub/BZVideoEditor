
package com.example.batchvideoeditor

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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

    var tickerEnabled by remember {
        mutableStateOf(false)
    }

    var tickerText by remember {
        mutableStateOf("")
    }

    var tickerDirection by remember {
        mutableStateOf("Right to left")
    }

    var tickerPosition by remember {
        mutableStateOf("Bottom")
    }

    var tickerSpeed by remember {
        mutableFloatStateOf(20f)
    }

    var tickerColorName by remember {
        mutableStateOf("White")
    }

    var tickerStyle by remember {
        mutableStateOf("Background")
    }

    var watermarkEnabled by remember {
        mutableStateOf(false)
    }

    var watermarkText by remember {
        mutableStateOf("")
    }

    var watermarkSize by remember {
        mutableFloatStateOf(4f)
    }

    var watermarkMotion by remember {
        mutableStateOf("Moving")
    }

    var watermarkSpeed by remember {
        mutableFloatStateOf(15f)
    }

    var status by remember {
        mutableStateOf("Choose a logo and select videos to begin.")
    }

    var isExporting by remember {
        mutableStateOf(false)
    }

    var exportProgress by remember {
        mutableFloatStateOf(0f)
    }

    var logoBitmap by remember {
        mutableStateOf<Bitmap?>(null)
    }

    // Notification permission
    val notificationPermissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (!granted) {
                status = "Notification permission denied. Export can still run, but notification visibility may be limited."
            }
        }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) {
            notificationPermissionLauncher.launch(
                Manifest.permission.POST_NOTIFICATIONS
            )
        }
    }

    // Load logo preview on background thread
    LaunchedEffect(logoUri) {

        val uri = logoUri

        logoBitmap = if (uri == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                loadLogoPreview(context, uri)
            }
        }
    }

    // Receive export updates from foreground service
    DisposableEffect(context) {

        val receiver = object : BroadcastReceiver() {

            override fun onReceive(
                receiverContext: Context?,
                intent: Intent?
            ) {

                if (
                    intent?.action !=
                    ExportForegroundService.BROADCAST_UPDATE
                ) {
                    return
                }

                status = intent.getStringExtra(
                    ExportForegroundService.EXTRA_STATUS
                ) ?: status

                exportProgress = (
                    intent.getIntExtra(
                        ExportForegroundService.EXTRA_PROGRESS,
                        0
                    ).coerceIn(0, 100) / 100f
                )

                isExporting = intent.getBooleanExtra(
                    ExportForegroundService.EXTRA_EXPORTING,
                    false
                )
            }
        }

        val filter = IntentFilter(
            ExportForegroundService.BROADCAST_UPDATE
        )

        if (Build.VERSION.SDK_INT >= 33) {

            context.registerReceiver(
                receiver,
                filter,
                Context.RECEIVER_NOT_EXPORTED
            )

        } else {

            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }

        onDispose {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: Exception) {
            }
        }
    }

    // Video picker: Android Photo Picker
    val videoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(100)
    ) { uris ->

        if (!isExporting) {

            val limited = uris.take(100)

            limited.forEach { uri ->
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {
                    // Some picker providers do not support persistable access.
                }
            }

            selectedVideos = limited

            status = if (limited.isEmpty()) {
                "No videos selected."
            } else {
                "${limited.size} video(s) selected."
            }
        }
    }

    // Logo image picker
    val logoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->

        if (uri != null) {

            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }

            logoUri = uri
            status = "Logo selected."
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
                                "BZ VIDEO",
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
                                "EDITOR",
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

                // LOGO DESIGN
                item {
                    SectionTitle("01  LOGO DESIGN")
                }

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

                        if (logoBitmap != null) {

                            Text(
                                "Selected logo preview",
                                color = Muted,
                                fontSize = 12.sp
                            )

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(150.dp)
                                    .background(
                                        Color(0xFF0B0F14),
                                        RoundedCornerShape(12.dp)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {

                                Image(
                                    bitmap = logoBitmap!!.asImageBitmap(),
                                    contentDescription = "Selected logo preview",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(130.dp),
                                    contentScale = ContentScale.Fit
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    logoUri = null
                                    logoBitmap = null
                                    status = "Logo removed."
                                },
                                enabled = !isExporting,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Remove logo")
                            }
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
                                "Logo width: ${logoScale.toInt()}%",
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
                    SectionTitle("02  SCROLLING TEXT")
                }

                item {

                    PanelCard {

                        ToggleRow(
                            title = "Scrolling text",
                            subtitle = "Moving text overlay",
                            checked = tickerEnabled,
                            enabled = !isExporting,
                            onCheckedChange = {
                                tickerEnabled = it
                            }
                        )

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

                            Text("Text color")

                            ChoiceChips(
                                options = listOf(
                                    "White",
                                    "Yellow",
                                    "Red",
                                    "Green",
                                    "Blue",
                                    "Black"
                                ),
                                selected = tickerColorName,
                                enabled = !isExporting
                            ) {
                                tickerColorName = it
                            }

                            Text("Text design")

                            ChoiceChips(
                                options = listOf(
                                    "Plain",
                                    "Background",
                                    "Outline"
                                ),
                                selected = tickerStyle,
                                enabled = !isExporting
                            ) {
                                tickerStyle = it
                            }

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
                                "Movement cycle: ${tickerSpeed.toInt()} seconds",
                                color = Muted,
                                fontSize = 12.sp
                            )

                            Slider(
                                value = tickerSpeed,
                                onValueChange = {
                                    tickerSpeed = it
                                },
                                valueRange = 2f..60f,
                                enabled = !isExporting
                            )

                            Text(
                                "Lower seconds = faster scrolling",
                                color = Muted,
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                // WATERMARK
                item {
                    SectionTitle("03  WATERMARK")
                }

                item {

                    PanelCard {

                        ToggleRow(
                            title = "Transparent watermark",
                            subtitle = "Outline text without a solid background",
                            checked = watermarkEnabled,
                            enabled = !isExporting,
                            onCheckedChange = {
                                watermarkEnabled = it
                            }
                        )

                        if (watermarkEnabled) {

                            OutlinedTextField(
                                value = watermarkText,
                                onValueChange = {
                                    watermarkText = it
                                },
                                label = {
                                    Text("Watermark text")
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !isExporting
                            )

                            Text(
                                "Text size: ${watermarkSize.toInt()}%",
                                color = Muted,
                                fontSize = 12.sp
                            )

                            Slider(
                                value = watermarkSize,
                                onValueChange = {
                                    watermarkSize = it
                                },
                                valueRange = 1f..8f,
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
                                "Movement cycle: ${watermarkSpeed.toInt()} seconds",
                                color = Muted,
                                fontSize = 12.sp
                            )

                            Slider(
                                value = watermarkSpeed,
                                onValueChange = {
                                    watermarkSpeed = it
                                },
                                valueRange = 2f..60f,
                                enabled = !isExporting
                            )

                            Text(
                                "Lower seconds = faster movement",
                                color = Muted,
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                // VIDEO SELECTION
                item {
                    SectionTitle("04  BATCH VIDEOS")
                }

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
                                videoPicker.launch(
                                    PickVisualMediaRequest(
                                        ActivityResultContracts
                                            .PickVisualMedia
                                            .VideoOnly
                                    )
                                )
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

                // EXPORT
                item {
                    SectionTitle("05  EXPORT")
                }

                item {

                    PanelCard {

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
                                    cancelBackgroundExport(context)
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

                                    val hasLogo =
                                        logoEnabled && logoUri != null

                                    val hasTicker =
                                        tickerEnabled && tickerText.isNotBlank()

                                    val hasWatermark =
                                        watermarkEnabled &&
                                        watermarkText.isNotBlank()

                                    if (selectedVideos.isEmpty()) {

                                        status =
                                            "Select at least one video first."

                                    } else if (
                                        !hasLogo &&
                                        !hasTicker &&
                                        !hasWatermark
                                    ) {

                                        status =
                                            "Choose a logo or enable an overlay."

                                    } else {

                                        startBackgroundExport(
                                            context = context,
                                            videos = selectedVideos,
                                            logoUri = logoUri,
                                            logoEnabled = logoEnabled,
                                            logoPosition = logoPosition,
                                            logoScale = logoScale,
                                            tickerEnabled = tickerEnabled,
                                            tickerText = tickerText,
                                            tickerDirection = tickerDirection,
                                            tickerPosition = tickerPosition,
                                            tickerSpeed = tickerSpeed,
                                            tickerColor = tickerColor(
                                                tickerColorName
                                            ),
                                            tickerStyle = tickerStyle,
                                            watermarkEnabled = watermarkEnabled,
                                            watermarkText = watermarkText,
                                            watermarkSize = watermarkSize,
                                            watermarkMotion = watermarkMotion,
                                            watermarkSpeed = watermarkSpeed
                                        )

                                        isExporting = true
                                        exportProgress = 0f
                                        status =
                                            "Starting background export..."
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = selectedVideos.isNotEmpty() &&
                                        !isExporting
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
                            "Saved in Movies/BZVideoEditor.",
                            color = Muted,
                            fontSize = 11.sp
                        )
                    }
                }

                // FOOTER
                item {

                    Text(
                        "BZ VIDEO LOGO EDITOR • VERSION 1.0.0",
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

// LOGO PREVIEW LOADER
private fun loadLogoPreview(
    context: Context,
    uri: Uri
): Bitmap? {

    return try {

        val bounds = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }

        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }

        val maxDimension = 1200

        var sampleSize = 1

        while (
            bounds.outWidth / sampleSize > maxDimension ||
            bounds.outHeight / sampleSize > maxDimension
        ) {
            sampleSize *= 2
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
        }

        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }

    } catch (_: Exception) {
        null
    }
}

// START BACKGROUND EXPORT
private fun startBackgroundExport(
    context: Context,
    videos: List<Uri>,
    logoUri: Uri?,
    logoEnabled: Boolean,
    logoPosition: String,
    logoScale: Float,
    tickerEnabled: Boolean,
    tickerText: String,
    tickerDirection: String,
    tickerPosition: String,
    tickerSpeed: Float,
    tickerColor: Int,
    tickerStyle: String,
    watermarkEnabled: Boolean,
    watermarkText: String,
    watermarkSize: Float,
    watermarkMotion: String,
    watermarkSpeed: Float
) {

    val intent = Intent(
        context,
        ExportForegroundService::class.java
    ).apply {

        action = ExportForegroundService.ACTION_START

        putParcelableArrayListExtra(
            ExportForegroundService.EXTRA_VIDEOS,
            ArrayList(videos)
        )

        putExtra(
            ExportForegroundService.EXTRA_LOGO_URI,
            logoUri
        )

        putExtra(
            ExportForegroundService.EXTRA_LOGO_ENABLED,
            logoEnabled
        )

        putExtra(
            ExportForegroundService.EXTRA_LOGO_POSITION,
            logoPosition
        )

        putExtra(
            ExportForegroundService.EXTRA_LOGO_SCALE,
            logoScale
        )

        putExtra(
            ExportForegroundService.EXTRA_TICKER_ENABLED,
            tickerEnabled
        )

        putExtra(
            ExportForegroundService.EXTRA_TICKER_TEXT,
            tickerText
        )

        putExtra(
            ExportForegroundService.EXTRA_TICKER_DIRECTION,
            tickerDirection
        )

        putExtra(
            ExportForegroundService.EXTRA_TICKER_POSITION,
            tickerPosition
        )

        putExtra(
            ExportForegroundService.EXTRA_TICKER_REPEAT,
            tickerSpeed
        )

        putExtra(
            ExportForegroundService.EXTRA_TICKER_COLOR,
            tickerColor
        )

        putExtra(
            ExportForegroundService.EXTRA_TICKER_STYLE,
            tickerStyle
        )

        putExtra(
            ExportForegroundService.EXTRA_WATERMARK_ENABLED,
            watermarkEnabled
        )

        putExtra(
            ExportForegroundService.EXTRA_WATERMARK_TEXT,
            watermarkText
        )

        putExtra(
            ExportForegroundService.EXTRA_WATERMARK_SIZE,
            watermarkSize
        )

        putExtra(
            ExportForegroundService.EXTRA_WATERMARK_MOTION,
            watermarkMotion
        )

        putExtra(
            ExportForegroundService.EXTRA_WATERMARK_REPEAT,
            watermarkSpeed
        )
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

        ContextCompat.startForegroundService(
            context,
            intent
        )

    } else {

        context.startService(intent)
    }
}

// CANCEL BACKGROUND EXPORT
private fun cancelBackgroundExport(context: Context) {

    val intent = Intent(
        context,
        ExportForegroundService::class.java
    ).apply {
        action = ExportForegroundService.ACTION_CANCEL
    }

    context.startService(intent)
}

// TICKER COLOR
private fun tickerColor(name: String): Int {

    return when (name) {
        "Yellow" -> AndroidColor.YELLOW
        "Red" -> AndroidColor.RED
        "Green" -> AndroidColor.GREEN
        "Blue" -> AndroidColor.BLUE
        "Black" -> AndroidColor.BLACK
        else -> AndroidColor.WHITE
    }
}

// TOGGLE ROW
@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {

    Row(
        verticalAlignment = Alignment.CenterVertically
    ) {

        Column(
            modifier = Modifier.weight(1f)
        ) {

            Text(
                title,
                fontWeight = FontWeight.SemiBold
            )

            Text(
                subtitle,
                color = Muted,
                fontSize = 12.sp
            )
        }

        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled
        )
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
