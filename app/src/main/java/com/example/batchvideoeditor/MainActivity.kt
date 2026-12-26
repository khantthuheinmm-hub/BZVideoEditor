package com.example.batchvideoeditor

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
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
import androidx.compose.ui.res.painterResource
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
import kotlinx.coroutines.launch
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
    val pickerScope = rememberCoroutineScope()
    val initialDraft = remember(context) { EditorSessionStore.loadDraft(context) }
    val initialUpdate = remember(context) {
        if (ExportForegroundService.hasUpdate) ExportForegroundService.latestUpdate else EditorSessionStore.loadUpdate(context)
    }

    var selectedVideos by remember { mutableStateOf(initialDraft.videos.map(Uri::parse)) }
    var logoUri by remember { mutableStateOf(initialDraft.logo?.let(Uri::parse)) }
    var logoBitmap by remember { mutableStateOf<Bitmap?>(null) }

    var logoEnabled by remember { mutableStateOf(initialDraft.logoEnabled) }
    var logoPosition by remember { mutableStateOf(initialDraft.logoPosition) }
    var logoScale by remember { mutableFloatStateOf(initialDraft.logoScale) }

    var introOutroPhotoUri by remember { mutableStateOf(initialDraft.photo?.let(Uri::parse)) }
    var introOutroPhotoBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var introOutroPosition by remember { mutableStateOf(initialDraft.photoPosition) }
    var introOutroDurationSeconds by remember { mutableIntStateOf(initialDraft.photoDuration) }

    var tickerEnabled by remember { mutableStateOf(initialDraft.tickerEnabled) }
    var tickerText by remember { mutableStateOf(initialDraft.tickerText) }
    var tickerDirection by remember { mutableStateOf(initialDraft.tickerDirection) }
    var tickerPosition by remember { mutableStateOf(initialDraft.tickerPosition) }
    var tickerSpeed by remember { mutableFloatStateOf(initialDraft.tickerSpeed) }
    var tickerColorName by remember { mutableStateOf(initialDraft.tickerColor) }
    var tickerStyle by remember { mutableStateOf(initialDraft.tickerStyle) }
    var tickerRepeatCount by remember { mutableIntStateOf(initialDraft.tickerRepeat) }
    var tickerInterval by remember { mutableIntStateOf(initialDraft.tickerInterval) }

    var watermarkEnabled by remember { mutableStateOf(initialDraft.watermarkEnabled) }
    var watermarkText by remember { mutableStateOf(initialDraft.watermarkText) }
    var watermarkSize by remember { mutableFloatStateOf(initialDraft.watermarkSize) }
    var watermarkOpacity by remember { mutableFloatStateOf(initialDraft.watermarkOpacity) }
    var watermarkMotion by remember { mutableStateOf(initialDraft.watermarkMotion) }
    var watermarkFixedPosition by remember { mutableStateOf(initialDraft.watermarkPosition) }
    var watermarkSpeed by remember { mutableFloatStateOf(initialDraft.watermarkSpeed) }

    var outputFrameRate by remember { mutableStateOf(initialDraft.frameRate) }
    var outputResolution by remember { mutableStateOf(initialDraft.resolution) }

    var status by remember { mutableStateOf(initialUpdate.status) }
    var isExporting by remember { mutableStateOf(initialUpdate.exporting) }
    var exportProgress by remember { mutableFloatStateOf(initialUpdate.progress / 100f) }

    val draft = EditorDraft(
        selectedVideos.map(Uri::toString), logoUri?.toString(), logoEnabled, logoPosition, logoScale, introOutroPhotoUri?.toString(),
        introOutroPosition, introOutroDurationSeconds, tickerEnabled, tickerText, tickerDirection,
        tickerPosition, tickerSpeed, tickerColorName, tickerStyle, tickerRepeatCount, tickerInterval,
        watermarkEnabled, watermarkText, watermarkSize, watermarkOpacity, watermarkMotion,
        watermarkFixedPosition, watermarkSpeed, outputFrameRate, outputResolution
    )
    val latestDraft by rememberUpdatedState(draft)
    LaunchedEffect(draft) { EditorSessionStore.saveDraft(context, draft) }
    DisposableEffect(context) {
        onDispose { EditorSessionStore.saveDraft(context, latestDraft) }
    }

    val beginExport = {
        EditorSessionStore.saveDraft(context, draft)
        startBackgroundExport(
            context = context, videos = selectedVideos,
            logoUri = logoUri, logoEnabled = logoEnabled, logoPosition = logoPosition,
            logoScale = logoScale, tickerEnabled = tickerEnabled, tickerText = tickerText,
            tickerDirection = tickerDirection, tickerPosition = tickerPosition, tickerSpeed = tickerSpeed,
            tickerRepeatCount = tickerRepeatCount, tickerInterval = tickerInterval,
            tickerColor = tickerColor(tickerColorName), tickerStyle = tickerStyle,
            watermarkEnabled = watermarkEnabled, watermarkText = watermarkText,
            watermarkSize = watermarkSize, watermarkOpacity = watermarkOpacity,
            watermarkMotion = watermarkMotion, watermarkFixedPosition = watermarkFixedPosition,
            watermarkSpeed = watermarkSpeed, introOutroPhotoUri = introOutroPhotoUri,
            introOutroPosition = introOutroPosition, introOutroDurationSeconds = introOutroDurationSeconds,
            outputFrameRate = when (outputFrameRate) { "30 FPS" -> 30; "60 FPS" -> 60; else -> 0 },
            outputResolution = outputResolution
        )
        isExporting = true
        exportProgress = 0f
        status = "Starting background export..."
    }
    val legacyStoragePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) beginExport() else status = "Storage permission is required to save on this Android version."
    }

    val notificationPermissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (!granted) {
                status = "Notification permission denied. Export can still run."
            }
        }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 && !isExporting && ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(
                Manifest.permission.POST_NOTIFICATIONS
            )
        }
    }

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

    LaunchedEffect(introOutroPhotoUri) {
        val uri = introOutroPhotoUri
        introOutroPhotoBitmap = if (uri == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                loadLogoPreview(context, uri)
            }
        }
    }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(
                receiverContext: Context?,
                intent: Intent?
            ) {
                if (intent?.action != ExportForegroundService.BROADCAST_UPDATE) {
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

        val filter = IntentFilter(ExportForegroundService.BROADCAST_UPDATE)

        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        val latest = if (ExportForegroundService.hasUpdate) ExportForegroundService.latestUpdate else initialUpdate
        status = latest.status
        exportProgress = latest.progress / 100f
        isExporting = latest.exporting

        onDispose {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: Exception) {
            }
        }
    }

    // Select multiple videos from Gallery / Photo Picker.
    val videoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(100)
    ) { uris ->
        if (!isExporting && uris.isNotEmpty()) {
            // Photo Picker access can be temporary. Persist grants where supported,
            // then verify that each URI can actually be opened before accepting it.
            pickerScope.launch {
                status = "Checking selected video access..."
                val (readableVideos, permissionFailures, unreadableVideos) =
                    withContext(Dispatchers.IO) {
                        var failedGrants = 0
                        var failedReads = 0
                        val readable = uris.take(100).filter { uri ->
                            try {
                                context.contentResolver.takePersistableUriPermission(
                                    uri,
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                                )
                            } catch (_: SecurityException) {
                                failedGrants++
                            } catch (_: IllegalArgumentException) {
                                failedGrants++
                            }

                            try {
                                context.contentResolver.openAssetFileDescriptor(uri, "r").use {
                                    it != null
                                }
                            } catch (_: Exception) {
                                failedReads++
                                false
                            }
                        }
                        Triple(readable, failedGrants, failedReads)
                    }

                selectedVideos = readableVideos
                status = when {
                    readableVideos.isEmpty() ->
                        "No readable videos selected. Please select the files again."
                    unreadableVideos > 0 ->
                        "${readableVideos.size} readable video(s) selected. " +
                            "$unreadableVideos unavailable file(s) were excluded."
                    permissionFailures > 0 ->
                        "${readableVideos.size} video(s) selected. " +
                            "$permissionFailures permission grant(s) could not be persisted. " +
                            "Keep the original file access available during export."
                    else -> "${readableVideos.size} video(s) selected and checked."
                }
            }
        }
    }

    // Select one logo image from Gallery / Photo Picker.
    val logoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
                // Photo Picker may provide temporary access.
            }

            logoUri = uri
            logoEnabled = true
            status = "Logo selected."
        }
    }

    // Select one Intro / Outro image from Gallery / Photo Picker.
    val introOutroPhotoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
                // Photo Picker may provide temporary access.
            }

            introOutroPhotoUri = uri
            status = "Intro/Outro photo selected."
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
        Scaffold(containerColor = Bg) { padding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            color = Accent,
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_movie),
                                contentDescription = null,
                                modifier = Modifier.padding(12.dp),
                                tint = Color.White
                            )
                        }

                        Spacer(Modifier.width(12.dp))

                        Column(Modifier.weight(1f)) {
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

                        Text(
                            "EDITOR",
                            color = Color(0xFFB9A9FF),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                item { SectionTitle("01  LOGO DESIGN") }

                item {
                    PanelCard {
                        ToggleRow(
                            "Logo overlay",
                            if (logoUri == null) "No logo selected"
                            else "Logo image selected",
                            logoEnabled,
                            !isExporting
                        ) { logoEnabled = it }

                        Button(
                            onClick = {
                                logoPicker.launch(
                                    PickVisualMediaRequest(
                                        ActivityResultContracts.PickVisualMedia.ImageOnly
                                    )
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !isExporting
                        ) {
                                        Icon(painterResource(R.drawable.ic_image), null)
                            Spacer(Modifier.width(8.dp))
                            Text("Choose logo image")
                        }

                        logoBitmap?.let { bitmap ->
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(150.dp)
                                    .background(
                                        Color(0xFF0B0F14),
                                        RoundedCornerShape(12.dp)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    bitmap.asImageBitmap(),
                                    contentDescription = "Logo preview",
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
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !isExporting
                            ) {
                                Text("Remove logo")
                            }
                        }

                        if (logoEnabled) {
                            Text("Logo position")
                            ChoiceChips(
                                listOf(
                                    "Top left", "Top right",
                                    "Bottom left", "Bottom right",
                                    "Center"
                                ),
                                logoPosition,
                                !isExporting
                            ) { logoPosition = it }

                            Text("Logo width: ${logoScale.toInt()}%")
                            Slider(
                                value = logoScale,
                                onValueChange = { logoScale = it },
                                valueRange = 3f..30f,
                                enabled = !isExporting
                            )
                        }
                    }
                }

                item { SectionTitle("02  INTRO / OUTRO PHOTO") }

                item {
                    PanelCard {
                        Text(
                            "Choose one photo to show at the beginning, end, or both.",
                            color = Muted,
                            fontSize = 12.sp
                        )

                        Button(
                            onClick = {
                                introOutroPhotoPicker.launch(
                                    PickVisualMediaRequest(
                                        ActivityResultContracts.PickVisualMedia.ImageOnly
                                    )
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !isExporting
                        ) {
                                        Icon(painterResource(R.drawable.ic_image), null)
                            Spacer(Modifier.width(8.dp))
                            Text("Choose intro/outro photo")
                        }

                        introOutroPhotoBitmap?.let { bitmap ->
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(170.dp)
                                    .background(
                                        Color(0xFF0B0F14),
                                        RoundedCornerShape(12.dp)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    bitmap.asImageBitmap(),
                                    contentDescription = "Intro/outro photo preview",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(150.dp),
                                    contentScale = ContentScale.Fit
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    introOutroPhotoUri = null
                                    introOutroPhotoBitmap = null
                                    introOutroPosition = "Off"
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !isExporting
                            ) {
                                Text("Remove photo")
                            }
                        }

                        Text("Photo placement")
                        ChoiceChips(
                            listOf("Off", "Start", "End", "Both"),
                            introOutroPosition,
                            !isExporting
                        ) {
                            introOutroPosition = it
                        }

                        Text(
                            "Photo duration: $introOutroDurationSeconds seconds",
                            color = Muted,
                            fontSize = 12.sp
                        )

                        Slider(
                            value = introOutroDurationSeconds.toFloat(),
                            onValueChange = {
                                introOutroDurationSeconds = it.toInt()
                            },
                            valueRange = 1f..15f,
                            steps = 13,
                            enabled = !isExporting &&
                                introOutroPhotoUri != null &&
                                introOutroPosition != "Off"
                        )

                        Text(
                            "The selected photo will be added before/after each video. Both uses the same duration.",
                            color = Muted,
                            fontSize = 11.sp
                        )
                    }
                }

                item { SectionTitle("03  SCROLLING TEXT") }

                item {
                    PanelCard {
                        ToggleRow(
                            "Scrolling text",
                            "Text moves completely across the video",
                            tickerEnabled,
                            !isExporting
                        ) { tickerEnabled = it }

                        if (tickerEnabled) {
                            OutlinedTextField(
                                value = tickerText,
                                onValueChange = { tickerText = it },
                                label = { Text("Enter scrolling text") },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !isExporting
                            )

                            Text("Text color")
                            ChoiceChips(
                                listOf("White", "Yellow", "Red", "Green", "Blue", "Black"),
                                tickerColorName,
                                !isExporting
                            ) { tickerColorName = it }

                            Text("Text design")
                            ChoiceChips(
                                listOf("Plain", "Background", "Outline"),
                                tickerStyle,
                                !isExporting
                            ) { tickerStyle = it }

                            Text("Direction")
                            ChoiceChips(
                                listOf("Right to left", "Left to right"),
                                tickerDirection,
                                !isExporting
                            ) { tickerDirection = it }

                            Text("Position")
                            ChoiceChips(
                                listOf("Top", "Center", "Bottom"),
                                tickerPosition,
                                !isExporting
                            ) { tickerPosition = it }

                            Text(
                                "One complete crossing: ${tickerSpeed.toInt()} seconds",
                                color = Muted,
                                fontSize = 12.sp
                            )
                            Slider(
                                value = tickerSpeed,
                                onValueChange = { tickerSpeed = it },
                                valueRange = 2f..120f,
                                enabled = !isExporting
                            )

                            Text("Repeat count")
                            ChoiceChips(
                                listOf("1", "2", "3", "5", "10", "Unlimited"),
                                if (tickerRepeatCount == 0) "Unlimited"
                                else tickerRepeatCount.toString(),
                                !isExporting
                            ) {
                                tickerRepeatCount =
                                    if (it == "Unlimited") 0 else it.toInt()
                            }

                            Text("Pause before next repeat")
                            ChoiceChips(
                                listOf("0", "2", "5", "10", "15", "30"),
                                tickerInterval.toString(),
                                !isExporting
                            ) {
                                tickerInterval = it.toInt()
                            }

                            Text(
                                "0 = unlimited repeats. Interval is the pause between complete crossings.",
                                color = Muted,
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                item { SectionTitle("04  TRANSPARENT WATERMARK") }

                item {
                    PanelCard {
                        ToggleRow(
                            "Transparent watermark",
                            "Outline text with no solid background",
                            watermarkEnabled,
                            !isExporting
                        ) { watermarkEnabled = it }

                        if (watermarkEnabled) {
                            OutlinedTextField(
                                value = watermarkText,
                                onValueChange = { watermarkText = it },
                                label = { Text("Watermark text") },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !isExporting
                            )

                            Text("Text size: ${watermarkSize.toInt()}%")
                            Slider(
                                value = watermarkSize,
                                onValueChange = { watermarkSize = it },
                                valueRange = 1f..8f,
                                enabled = !isExporting
                            )

                            Text("Watermark opacity: ${watermarkOpacity.toInt()}%")
                            Slider(
                                value = watermarkOpacity,
                                onValueChange = { watermarkOpacity = it },
                                valueRange = 10f..100f,
                                enabled = !isExporting
                            )

                            Text("Moving style")
                            ChoiceChips(
                                listOf(
                                    "Bounce",
                                    "Corner to Corner",
                                    "Horizontal",
                                    "Vertical",
                                    "Diagonal",
                                    "Fixed"
                                ),
                                watermarkMotion,
                                !isExporting
                            ) {
                                watermarkMotion = it
                            }

                            if (watermarkMotion == "Fixed") {
                                Text("Fixed position")
                                ChoiceChips(
                                    listOf(
                                        "Top left", "Top center", "Top right",
                                        "Middle left", "Center", "Middle right",
                                        "Bottom left", "Bottom center", "Bottom right"
                                    ),
                                    watermarkFixedPosition,
                                    !isExporting
                                ) {
                                    watermarkFixedPosition = it
                                }
                            } else {
                                Text(
                                    if (watermarkMotion == "Corner to Corner")
                                        "Seconds at each corner: ${watermarkSpeed.toInt()}"
                                    else
                                        "Movement cycle: ${watermarkSpeed.toInt()} seconds",
                                    color = Muted,
                                    fontSize = 12.sp
                                )

                                Slider(
                                    value = watermarkSpeed,
                                    onValueChange = { watermarkSpeed = it },
                                    valueRange = 1f..60f,
                                    enabled = !isExporting
                                )
                            }
                        }
                    }
                }

                item { SectionTitle("05  BATCH VIDEOS") }

                item {
                    PanelCard {
                        Text(
                            "Selected videos: ${selectedVideos.size} / 100 (per selection)",
                            fontWeight = FontWeight.SemiBold
                        )

                        Button(
                            onClick = {
                                videoPicker.launch(
                                    PickVisualMediaRequest(
                                        ActivityResultContracts.PickVisualMedia.VideoOnly
                                    )
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !isExporting
                        ) {
                            Icon(painterResource(R.drawable.ic_video_library), null)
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
                            "Original files are not overwritten.",
                            color = Muted,
                            fontSize = 11.sp
                        )
                    }
                }

                item { SectionTitle("06  EXPORT") }

                item {
                    PanelCard {
                        Text(
                            "Output frame rate",
                            fontWeight = FontWeight.SemiBold
                        )

                        ChoiceChips(
                            listOf("Original", "30 FPS", "60 FPS"),
                            outputFrameRate,
                            !isExporting
                        ) {
                            outputFrameRate = it
                        }

                        Text(
                            when (outputFrameRate) {
                                "30 FPS" -> "Export at a maximum of 30 frames per second."
                                "60 FPS" -> "Export at a maximum of 60 frames per second."
                                else -> "Keep the source video's original frame rate."
                            },
                            color = Muted,
                            fontSize = 11.sp
                        )

                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Output resolution",
                            fontWeight = FontWeight.SemiBold
                        )
                        ChoiceChips(
                            listOf("Original", "1080p", "720p"),
                            outputResolution,
                            !isExporting
                        ) {
                            outputResolution = it
                        }
                        Text(
                            when (outputResolution) {
                                "1080p" -> "Limit the shorter video side to 1080 pixels. Smaller videos are not enlarged."
                                "720p" -> "Limit the shorter video side to 720 pixels. Smaller videos are not enlarged."
                                else -> "Keep the source video resolution."
                            },
                            color = Muted,
                            fontSize = 11.sp
                        )

                        Text(status, color = Muted, fontSize = 12.sp)

                        if (isExporting) {
                            LinearProgressIndicator(
                                progress = exportProgress.coerceIn(0f, 1f),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text("${(exportProgress * 100).toInt()}%")

                            OutlinedButton(
                                onClick = {
                                    cancelBackgroundExport(context)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Cancel export")
                            }
                        } else {
                            Button(
                                onClick = {
                                    when {
                                        selectedVideos.isEmpty() ->
                                            status = "Select at least one video first."

                                        tickerEnabled && tickerText.isBlank() ->
                                            status = "Enter scrolling text."

                                        watermarkEnabled && watermarkText.isBlank() ->
                                            status = "Enter watermark text."

                                        logoEnabled && logoUri == null ->
                                            status = "Select a logo image first."

                                        introOutroPosition != "Off" && introOutroPhotoUri == null ->
                                            status = "Select an intro/outro image first."

                                        Build.VERSION.SDK_INT <= 28 && ContextCompat.checkSelfPermission(
                                            context, Manifest.permission.WRITE_EXTERNAL_STORAGE
                                        ) != PackageManager.PERMISSION_GRANTED ->
                                            legacyStoragePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)

                                        else -> {
                                            beginExport()
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = selectedVideos.isNotEmpty() && !isExporting
                            ) {
                                Icon(painterResource(R.drawable.ic_sparkles), null)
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

private fun loadLogoPreview(context: Context, uri: Uri): Bitmap? {
    return try {
        val bounds = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }

        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }

        var sample = 1
        while (
            bounds.outWidth / sample > 1200 ||
            bounds.outHeight / sample > 1200
        ) {
            sample *= 2
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
        }

        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
    } catch (_: Exception) {
        null
    }
}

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
    tickerRepeatCount: Int,
    tickerInterval: Int,
    tickerColor: Int,
    tickerStyle: String,
    watermarkEnabled: Boolean,
    watermarkText: String,
    watermarkSize: Float,
    watermarkOpacity: Float,
    watermarkMotion: String,
    watermarkFixedPosition: String,
    watermarkSpeed: Float,
    introOutroPhotoUri: Uri?,
    introOutroPosition: String,
    introOutroDurationSeconds: Int,
    outputFrameRate: Int,
    outputResolution: String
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

        putExtra(ExportForegroundService.EXTRA_LOGO_URI, logoUri)
        putExtra(ExportForegroundService.EXTRA_LOGO_ENABLED, logoEnabled)
        putExtra(ExportForegroundService.EXTRA_LOGO_POSITION, logoPosition)
        putExtra(ExportForegroundService.EXTRA_LOGO_SCALE, logoScale)

        putExtra(ExportForegroundService.EXTRA_TICKER_ENABLED, tickerEnabled)
        putExtra(ExportForegroundService.EXTRA_TICKER_TEXT, tickerText)
        putExtra(ExportForegroundService.EXTRA_TICKER_DIRECTION, tickerDirection)
        putExtra(ExportForegroundService.EXTRA_TICKER_POSITION, tickerPosition)
        putExtra(ExportForegroundService.EXTRA_TICKER_REPEAT, tickerSpeed)
        putExtra(ExportForegroundService.EXTRA_TICKER_REPEAT_COUNT, tickerRepeatCount)
        putExtra(ExportForegroundService.EXTRA_TICKER_INTERVAL, tickerInterval)
        putExtra(ExportForegroundService.EXTRA_TICKER_COLOR, tickerColor)
        putExtra(ExportForegroundService.EXTRA_TICKER_STYLE, tickerStyle)

        putExtra(ExportForegroundService.EXTRA_WATERMARK_ENABLED, watermarkEnabled)
        putExtra(ExportForegroundService.EXTRA_WATERMARK_TEXT, watermarkText)
        putExtra(ExportForegroundService.EXTRA_WATERMARK_SIZE, watermarkSize)
        putExtra(ExportForegroundService.EXTRA_WATERMARK_OPACITY, watermarkOpacity)
        putExtra(ExportForegroundService.EXTRA_WATERMARK_MOTION, watermarkMotion)
        putExtra(
            ExportForegroundService.EXTRA_WATERMARK_FIXED_POSITION,
            watermarkFixedPosition
        )
        putExtra(ExportForegroundService.EXTRA_WATERMARK_REPEAT, watermarkSpeed)

        putExtra(
            ExportForegroundService.EXTRA_INTRO_OUTRO_PHOTO_URI,
            introOutroPhotoUri
        )
        putExtra(
            ExportForegroundService.EXTRA_INTRO_OUTRO_POSITION,
            introOutroPosition
        )
        putExtra(
            ExportForegroundService.EXTRA_INTRO_OUTRO_DURATION,
            introOutroDurationSeconds
        )

        putExtra(
            ExportForegroundService.EXTRA_OUTPUT_FPS,
            outputFrameRate
        )
        putExtra(
            ExportForegroundService.EXTRA_OUTPUT_RESOLUTION,
            outputResolution
        )
    }

    ContextCompat.startForegroundService(context, intent)
}

private fun cancelBackgroundExport(context: Context) {
    val intent = Intent(
        context,
        ExportForegroundService::class.java
    ).apply {
        action = ExportForegroundService.ACTION_CANCEL
    }
    context.startService(intent)
}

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

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Muted, fontSize = 12.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        color = Color(0xFFB9A9FF),
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp
    )
}

@Composable
private fun PanelCard(content: @Composable ColumnScope.() -> Unit) {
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

@Composable
private fun ChoiceChips(
    options: List<String>,
    selected: String,
    enabled: Boolean = true,
    onSelect: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        options.chunked(3).forEach { rowOptions ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowOptions.forEach { option ->
                    FilterChip(
                        selected = selected == option,
                        onClick = { onSelect(option) },
                        enabled = enabled,
                        label = {
                            Text(option, fontSize = 11.sp)
                        }
                    )
                }
            }
        }
    }
}
