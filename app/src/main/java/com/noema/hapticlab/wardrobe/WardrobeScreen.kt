package com.noema.hapticlab.wardrobe

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.noema.hapticlab.SectionCard

private val PageBackground = Color(0xFFF6F7F9)
private val TextPrimary = Color(0xFF111827)
private val TextSecondary = Color(0xFF4B5563)
private val TextMuted = Color(0xFF6B7280)
private val BorderSubtle = Color(0xFFE5E7EB)
private val ControlSurface = Color(0xFFF3F4F6)
private val WarningBg = Color(0xFFFFFBEB)
private val WarningBorder = Color(0xFFF59E0B)
private val WarningText = Color(0xFF92400E)
private val ErrorBg = Color(0xFFFEF2F2)
private val ErrorBorder = Color(0xFFFCA5A5)
private val ErrorText = Color(0xFF991B1B)
private val SuccessText = Color(0xFF166534)

@Composable
fun WardrobeScreen(
    viewModel: WardrobeViewModel,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsState()
    val accent = MaterialTheme.colorScheme.primary

    var showSettingsDialog by remember { mutableStateOf(false) }
    var showCameraDeniedDialog by remember { mutableStateOf(false) }
    var pendingCaptureUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var fullScreenImage by remember { mutableStateOf<Pair<String, Bitmap>?>(null) }
    var showPersonSourceDialog by remember { mutableStateOf(false) }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
    ) { success ->
        viewModel.onCameraCaptureResult(success, pendingCaptureUri)
        pendingCaptureUri = null
    }

    val launchCamera: () -> Unit = {
        val uri = viewModel.prepareCameraCapture()
        pendingCaptureUri = uri
        takePictureLauncher.launch(uri)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            launchCamera()
        } else {
            showCameraDeniedDialog = true
        }
    }

    val onTakePhotoClick: () -> Unit = {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            launchCamera()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val personGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) viewModel.setPersonPhoto(uri, isFromCamera = false)
    }

    val garmentGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) viewModel.setGarmentPhoto(uri)
    }

    val inputsEnabled = !state.isGenerating

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(PageBackground)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Top bar: title, subtitle, and gear icon for server settings.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Wardrobe",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary,
                )
                Text(
                    text = "See how a garment looks on you.",
                    fontSize = 13.sp,
                    color = TextMuted,
                )
            }
            IconButton(
                onClick = {
                    viewModel.clearHealthState()
                    showSettingsDialog = true
                },
            ) {
                GearIcon(
                    color = TextSecondary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        // Step 1: Your photo (camera + gallery).
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SectionCard(title = "Step 1: Your photo") {
                if (state.personPreview != null) {
                    SelectedPhotoPreview(
                        bitmap = state.personPreview!!,
                        contentDescription = "Your photo",
                        aspectRatio = 3f / 4f,
                        enabled = inputsEnabled,
                        onTapImage = { fullScreenImage = "Before" to state.personPreview!! },
                        onChange = { showPersonSourceDialog = true },
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onTakePhotoClick,
                            enabled = inputsEnabled,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            CameraIcon(
                                color = if (inputsEnabled) accent else TextMuted,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Take photo", fontSize = 13.sp, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = {
                                personGalleryLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            enabled = inputsEnabled,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            GalleryIcon(
                                color = if (inputsEnabled) accent else TextMuted,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Upload", fontSize = 13.sp, maxLines = 1)
                        }
                    }
                }
            }
            Text(
                text = "One person, facing the camera, upper body visible, good light.",
                fontSize = 11.sp,
                color = TextMuted,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        // Step 2: Garment (gallery upload only).
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SectionCard(title = "Step 2: Garment") {
                if (state.garmentPreview != null) {
                    SelectedPhotoPreview(
                        bitmap = state.garmentPreview!!,
                        contentDescription = "Garment photo",
                        aspectRatio = 3f / 4f,
                        enabled = inputsEnabled,
                        onTapImage = { fullScreenImage = "Garment" to state.garmentPreview!! },
                        onChange = {
                            garmentGalleryLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                    )
                } else {
                    OutlinedButton(
                        onClick = {
                            garmentGalleryLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        enabled = inputsEnabled,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        GalleryIcon(
                            color = if (inputsEnabled) accent else TextMuted,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Upload", fontSize = 13.sp)
                    }
                }
            }
            Text(
                text = "Whole garment, front side: a shop photo or laid flat works best.",
                fontSize = 11.sp,
                color = TextMuted,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        // Options: compact segmented controls, one row each.
        SectionCard(title = "Options") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Garment type",
                    fontSize = 12.sp,
                    color = if (state.highlightGarmentType) WarningText else TextSecondary,
                    fontWeight = if (state.highlightGarmentType) FontWeight.SemiBold else FontWeight.Normal,
                )
                SegmentedRow(
                    options = GarmentType.entries,
                    selected = state.garmentType,
                    labelOf = { it.label },
                    enabled = inputsEnabled,
                    highlighted = state.highlightGarmentType,
                    onSelect = { viewModel.setGarmentType(it) },
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Quality",
                    fontSize = 12.sp,
                    color = TextSecondary,
                )
                SegmentedRow(
                    options = TryOnQuality.entries,
                    selected = state.quality,
                    labelOf = { it.label },
                    enabled = inputsEnabled,
                    highlighted = false,
                    onSelect = { viewModel.setQuality(it) },
                )
            }
        }

        // Primary action button + Cancel while running.
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Button(
                onClick = { viewModel.tryItOn() },
                enabled = state.canTryOn,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(10.dp),
            ) {
                if (state.tryOnState is TryOnUiState.Generating) {
                    val elapsed = (state.tryOnState as TryOnUiState.Generating).elapsedSeconds
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("Generating... $elapsed s", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                } else {
                    Text("Try it on", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            if (state.isGenerating) {
                TextButton(onClick = { viewModel.cancelTryOn() }) {
                    Text("Cancel", fontSize = 13.sp, color = TextSecondary)
                }
            }
        }

        // Status confirmation banner (e.g. "Saved to gallery").
        if (state.statusMessage != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = ControlSurface,
                border = BorderStroke(1.dp, BorderSubtle),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = state.statusMessage!!,
                        fontSize = 12.sp,
                        color = TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { viewModel.clearMessage() },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text("OK", fontSize = 12.sp)
                    }
                }
            }
        }

        // Result area.
        when (val result = state.tryOnState) {
            is TryOnUiState.Success -> {
                SectionCard(title = "Result") {
                    if (!result.warning.isNullOrBlank()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            color = WarningBg,
                            border = BorderStroke(1.dp, WarningBorder),
                        ) {
                            Text(
                                text = result.warning,
                                fontSize = 12.sp,
                                color = WarningText,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val beforeBitmap = state.personPreview
                        if (beforeBitmap != null) {
                            ComparisonImageTile(
                                label = "Before",
                                bitmap = beforeBitmap,
                                modifier = Modifier.weight(1f),
                                onClick = { fullScreenImage = "Before" to beforeBitmap },
                            )
                        }
                        ComparisonImageTile(
                            label = "After",
                            bitmap = result.bitmap,
                            modifier = Modifier.weight(1f),
                            onClick = { fullScreenImage = "After" to result.bitmap },
                        )
                    }

                    Text(
                        text = result.note,
                        fontSize = 11.sp,
                        color = TextMuted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.saveResultToGallery(result.bitmap) },
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            SaveIcon(color = accent, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Save", fontSize = 12.sp, maxLines = 1)
                        }

                        OutlinedButton(
                            onClick = {
                                val intent = WardrobeImageUtils.createShareIntent(context, result.bitmap)
                                if (intent != null) {
                                    context.startActivity(Intent.createChooser(intent, "Share preview"))
                                } else {
                                    viewModel.showMessage("Could not prepare image for sharing.")
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            ShareIcon(color = accent, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Share", fontSize = 12.sp, maxLines = 1)
                        }
                    }

                    OutlinedButton(
                        onClick = { viewModel.tryAnother() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("Try another", fontSize = 13.sp)
                    }
                }
            }

            is TryOnUiState.SafetyBlocked -> {
                SectionCard(title = "Result") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                        color = ControlSurface,
                        border = BorderStroke(1.dp, BorderSubtle),
                    ) {
                        Text(
                            text = "Result hidden by safety filter",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = TextPrimary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 20.dp),
                        )
                    }
                    OutlinedButton(
                        onClick = { viewModel.tryAnother() },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("Try another", fontSize = 13.sp)
                    }
                }
            }

            is TryOnUiState.ServerError -> {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = ErrorBg,
                    border = BorderStroke(1.dp, ErrorBorder),
                ) {
                    Text(
                        text = result.message,
                        fontSize = 13.sp,
                        color = ErrorText,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            is TryOnUiState.NetworkError -> {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = ErrorBg,
                    border = BorderStroke(1.dp, ErrorBorder),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = result.message,
                            fontSize = 13.sp,
                            color = ErrorText,
                        )
                        OutlinedButton(
                            onClick = { viewModel.tryItOn() },
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text("Retry", fontSize = 13.sp)
                        }
                    }
                }
            }

            else -> Unit
        }

        // Privacy line at bottom.
        Text(
            text = "Photos are sent to the try-on server on your network to create the preview and are not stored.",
            fontSize = 11.sp,
            color = TextMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }

    // Choose camera vs gallery when tapping "Change" on Step 1.
    if (showPersonSourceDialog) {
        AlertDialog(
            onDismissRequest = { showPersonSourceDialog = false },
            title = { Text("Change your photo", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            showPersonSourceDialog = false
                            onTakePhotoClick()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        CameraIcon(color = accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Take photo")
                    }
                    OutlinedButton(
                        onClick = {
                            showPersonSourceDialog = false
                            personGalleryLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        GalleryIcon(color = accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Upload from gallery")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPersonSourceDialog = false }) { Text("Cancel") }
            },
        )
    }

    // Camera permission denied explanation dialog.
    if (showCameraDeniedDialog) {
        AlertDialog(
            onDismissRequest = { showCameraDeniedDialog = false },
            title = { Text("Camera permission needed", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "Allow camera access in Settings to take a photo directly, or use Upload to pick one from your gallery.",
                    fontSize = 13.sp,
                    color = TextSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = { showCameraDeniedDialog = false }) { Text("OK") }
            },
        )
    }

    // Server settings dialog (gear icon in top bar).
    if (showSettingsDialog) {
        ServerSettingsDialog(
            initialUrl = state.serverUrl,
            healthState = state.healthState,
            onTest = { url -> viewModel.testConnection(url) },
            onSave = { url ->
                viewModel.saveServerUrl(url)
                showSettingsDialog = false
            },
            onDismiss = { showSettingsDialog = false },
        )
    }

    // Full-screen pinch-zoom viewer for Before / After / thumbnails.
    fullScreenImage?.let { (label, bitmap) ->
        FullScreenZoomDialog(
            label = label,
            bitmap = bitmap,
            onDismiss = { fullScreenImage = null },
        )
    }
}

@Composable
private fun SelectedPhotoPreview(
    bitmap: Bitmap,
    contentDescription: String,
    aspectRatio: Float,
    enabled: Boolean,
    onTapImage: () -> Unit,
    onChange: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .width(96.dp)
                .aspectRatio(aspectRatio)
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, BorderSubtle, RoundedCornerShape(8.dp))
                .clickable(onClick = onTapImage),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "Photo selected",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = TextPrimary,
            )
            Text(
                text = "Tap the preview to inspect full screen.",
                fontSize = 11.sp,
                color = TextMuted,
            )
            OutlinedButton(
                onClick = onChange,
                enabled = enabled,
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                modifier = Modifier.height(38.dp),
            ) {
                Text("Change", fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun <T> SegmentedRow(
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    enabled: Boolean,
    highlighted: Boolean,
    onSelect: (T) -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val borderColor = if (highlighted) WarningBorder else BorderSubtle
    val borderWidth = if (highlighted) 2.dp else 1.dp

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp),
        shape = RoundedCornerShape(10.dp),
        color = ControlSurface,
        border = BorderStroke(borderWidth, borderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (isSelected) accent else Color.Transparent,
                        )
                        .clickable(enabled = enabled) { onSelect(option) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = labelOf(option),
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = when {
                            isSelected -> MaterialTheme.colorScheme.onPrimary
                            !enabled -> TextMuted
                            else -> TextSecondary
                        },
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun ComparisonImageTile(
    label: String,
    bitmap: Bitmap,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = TextSecondary,
        )
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = label,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, BorderSubtle, RoundedCornerShape(8.dp))
                .clickable(onClick = onClick),
        )
    }
}

@Composable
private fun ServerSettingsDialog(
    initialUrl: String,
    healthState: HealthUiState,
    onTest: (String) -> Unit,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draftUrl by remember(initialUrl) { mutableStateOf(initialUrl) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Server settings",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = draftUrl,
                    onValueChange = { draftUrl = it },
                    label = { Text("Server address") },
                    placeholder = { Text(DEFAULT_SERVER_URL) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedButton(
                    onClick = { onTest(draftUrl) },
                    enabled = healthState !is HealthUiState.Testing,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    if (healthState is HealthUiState.Testing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Testing...")
                    } else {
                        Text("Test connection")
                    }
                }

                when (healthState) {
                    is HealthUiState.Connected -> Text(
                        text = healthState.message,
                        fontSize = 12.sp,
                        color = SuccessText,
                    )
                    is HealthUiState.Error -> Text(
                        text = healthState.message,
                        fontSize = 12.sp,
                        color = ErrorText,
                    )
                    else -> Unit
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(draftUrl) }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
    )
}

@Composable
private fun FullScreenZoomDialog(
    label: String,
    bitmap: Bitmap,
    onDismiss: () -> Unit,
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = label,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y,
                    )
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val nextScale = (scale * zoom).coerceIn(1f, 5f)
                            scale = nextScale
                            offset = if (nextScale <= 1f) {
                                Offset.Zero
                            } else {
                                offset + pan
                            }
                        }
                    },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 12.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Surface(
                    color = Color.Black.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(
                        text = label,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.55f)),
                ) {
                    CloseIcon(color = Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
