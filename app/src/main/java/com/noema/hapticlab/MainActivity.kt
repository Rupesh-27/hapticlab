package com.noema.hapticlab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.noema.hapticlab.wardrobe.HangerIcon
import com.noema.hapticlab.wardrobe.TextureTabIcon
import com.noema.hapticlab.wardrobe.WardrobeScreen
import com.noema.hapticlab.wardrobe.WardrobeViewModel
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import android.media.ExifInterface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

class MainActivity : ComponentActivity() {
    private lateinit var hapticEngine: HapticEngine
    private val textureSignal = TextureSignal()
    private lateinit var audioEngine: AudioEngine
    private lateinit var fabricClassifier: FabricClassifier

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hapticEngine = HapticEngine(this)
        audioEngine = AudioEngine(textureSignal)
        fabricClassifier = FabricClassifier(this)
        setContent {
            MaterialTheme {
                var activeTab by rememberSaveable { mutableIntStateOf(0) }
                val wardrobeViewModel: WardrobeViewModel = viewModel()
                val prefs = remember { getSharedPreferences("hapticlab_prefs", Context.MODE_PRIVATE) }
                var showFirstLaunchTip by rememberSaveable {
                    mutableStateOf(!prefs.getBoolean("seen_android16_tip", false))
                }

                val dismissTip = {
                    prefs.edit().putBoolean("seen_android16_tip", true).apply()
                    showFirstLaunchTip = false
                }

                if (showFirstLaunchTip) {
                    AlertDialog(
                        onDismissRequest = dismissTip,
                        title = {
                            Text(
                                text = "Best Experience Tip",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        },
                        text = {
                            Text(
                                text = "Use Android 16 or above and remove your phone case to feel the textures even better.",
                                fontSize = 14.sp,
                                color = Color(0xFF374151),
                            )
                        },
                        confirmButton = {
                            Button(onClick = dismissTip) {
                                Text("Got it")
                            }
                        },
                    )
                }

                Scaffold(
                    containerColor = Color(0xFFF6F7F9),
                    bottomBar = {
                        NavigationBar(containerColor = Color.White) {
                            NavigationBarItem(
                                selected = activeTab == 0,
                                onClick = {
                                    if (activeTab != 0) {
                                        wardrobeViewModel.onLeaveScreen()
                                        activeTab = 0
                                    }
                                },
                                icon = {
                                    TextureTabIcon(
                                        color = if (activeTab == 0) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            Color(0xFF6B7280)
                                        },
                                        modifier = Modifier.size(22.dp),
                                    )
                                },
                                label = { Text("Textures", fontSize = 12.sp) },
                            )
                            NavigationBarItem(
                                selected = activeTab == 1,
                                onClick = {
                                    if (activeTab != 1) {
                                        textureSignal.silence()
                                        audioEngine.silenceNow()
                                        hapticEngine.stop()
                                        activeTab = 1
                                    }
                                },
                                icon = {
                                    HangerIcon(
                                        color = if (activeTab == 1) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            Color(0xFF6B7280)
                                        },
                                        modifier = Modifier.size(22.dp),
                                    )
                                },
                                label = { Text("Wardrobe", fontSize = 12.sp) },
                            )
                        }
                    },
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        if (activeTab == 0) {
                            HapticLabScreen(
                                engine = hapticEngine,
                                signal = textureSignal,
                                audioEngine = audioEngine,
                                classifier = fabricClassifier,
                            )
                        } else {
                            WardrobeScreen(viewModel = wardrobeViewModel)
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::audioEngine.isInitialized) {
            audioEngine.start()
        }
    }

    override fun onPause() {
        super.onPause()
        textureSignal.silence()
        if (::hapticEngine.isInitialized) {
            hapticEngine.stop()
        }
        if (::audioEngine.isInitialized) {
            audioEngine.stop()
        }
    }

    override fun onDestroy() {
        textureSignal.silence()
        if (::hapticEngine.isInitialized) {
            hapticEngine.stop()
        }
        if (::audioEngine.isInitialized) {
            audioEngine.stop()
        }
        if (::fabricClassifier.isInitialized) {
            fabricClassifier.close()
        }
        super.onDestroy()
    }
}

@Composable
fun HapticLabScreen(
    engine: HapticEngine,
    signal: TextureSignal,
    audioEngine: AudioEngine,
    classifier: FabricClassifier,
) {
    var selected by remember { mutableStateOf(TEXTURES[0]) }
    var tierName by remember { mutableStateOf("Auto (${engine.detectedTier})") }
    var speedText by remember { mutableStateOf("0 mm/s") }
    var soundOn by remember { mutableStateOf(true) }
    var autoDemoRunning by remember { mutableStateOf(false) }
    var demoPausing by remember { mutableStateOf(false) }
    var deviceInfoExpanded by remember { mutableStateOf(false) }

    // Uploaded cloth photo & ML classification state (no default fabric when a photo is uploaded).
    var uploadedPhotoUri by remember { mutableStateOf<Uri?>(null) }
    var uploadedPhotoBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var isClassifying by remember { mutableStateOf(false) }
    var mlResult by remember { mutableStateOf<ClassificationResult?>(null) }
    var mlError by remember { mutableStateOf<String?>(null) }
    var mlPickedTexture by remember { mutableStateOf<Texture?>(null) }

    val context = LocalContext.current
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            autoDemoRunning = false
            mlResult = null
            mlError = null
            mlPickedTexture = null
            isClassifying = true
            uploadedPhotoUri = uri
        }
    }

    // Blind test state
    var blindTexture by remember { mutableStateOf<Texture?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    var correct by remember { mutableIntStateOf(0) }
    var lastResult by remember { mutableStateOf("") }

    // When a photo is uploaded (outside blind test / auto demo), ML drives the texture with no default fallback.
    val photoMode = uploadedPhotoUri != null && blindTexture == null && !autoDemoRunning
    val active: Texture? = when {
        blindTexture != null -> blindTexture
        autoDemoRunning -> selected
        photoMode -> mlPickedTexture
        else -> selected
    }
    val activeState = rememberUpdatedState(active)
    val density = LocalDensity.current.density
    var padSize by remember { mutableStateOf(IntSize.Zero) }
    val touchEffect = remember { TouchEffectState() }

    // Run TFLite classification whenever a new photo is uploaded.
    LaunchedEffect(uploadedPhotoUri) {
        val uri = uploadedPhotoUri
        if (uri == null) {
            isClassifying = false
            mlResult = null
            mlError = null
            mlPickedTexture = null
            return@LaunchedEffect
        }
        isClassifying = true
        mlResult = null
        mlError = null
        mlPickedTexture = null

        val outcome = withContext(Dispatchers.IO) {
            try {
                val decoded = decodeOrientedPhoto(context, uri, maxSide = 1024)
                    ?: return@withContext Result.failure<ClassificationResult>(
                        IllegalStateException("Could not read image")
                    )
                try {
                    Result.success(classifier.classify(decoded))
                } finally {
                    decoded.recycle()
                }
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

        isClassifying = false
        outcome.onSuccess { res ->
            mlResult = res
            mlError = null
            if (res.isConfident) {
                mlPickedTexture = textureForMlLabel(res.top1.label)
            }
        }.onFailure { err ->
            mlResult = null
            mlError = err.message ?: "Could not analyze photo"
            mlPickedTexture = null
        }
    }

    // Auto-play demo: plays each fabric for 3 s at 60 mm/s with a 1 s pause between fabrics.
    LaunchedEffect(autoDemoRunning) {
        if (!autoDemoRunning) return@LaunchedEffect
        val demoSpeed = 60f
        val playDurationMs = 3000L
        val pauseDurationMs = 1000L
        try {
            TEXTURES.forEachIndexed { index, fabric ->
                selected = fabric
                demoPausing = false
                speedText = "60 mm/s"

                val startMs = System.currentTimeMillis()
                var lastPlayMs = 0L
                while (true) {
                    val elapsedMs = System.currentTimeMillis() - startMs
                    if (elapsedMs >= playDurationMs) break

                    val progress = elapsedMs.toFloat() / playDurationMs.toFloat()
                    val w = padSize.width.toFloat().coerceAtLeast(100f)
                    val h = padSize.height.toFloat().coerceAtLeast(100f)
                    // Smooth left-to-right sweep with a gentle vertical wave.
                    val sweepX = w * (0.12f + 0.76f * progress)
                    val sweepY = h * (0.5f + 0.18f * sin(progress * 4.0 * PI).toFloat())

                    signal.update(fabric, demoSpeed, touching = true)
                    touchEffect.onMove(
                        x = sweepX,
                        y = sweepY,
                        speedMmPerS = demoSpeed,
                        texture = fabric,
                        density = density,
                        nowNs = System.nanoTime(),
                        revealTextureStyle = true,
                    )

                    val nowMs = System.currentTimeMillis()
                    if (lastPlayMs == 0L || nowMs - lastPlayMs >= 120L) {
                        engine.play(fabric, demoSpeed)
                        lastPlayMs = nowMs
                    }

                    delay(16L)
                }

                touchEffect.onRelease()
                signal.silence()
                audioEngine.silenceNow()
                engine.stop()
                speedText = "0 mm/s"

                if (index < TEXTURES.lastIndex) {
                    demoPausing = true
                    delay(pauseDurationMs)
                }
            }
        } finally {
            touchEffect.onRelease()
            signal.silence()
            audioEngine.silenceNow()
            engine.stop()
            speedText = "0 mm/s"
            demoPausing = false
            autoDemoRunning = false
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFFF6F7F9))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Texture Touch: Haptic Lab",
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF111827),
        )

        // Decode & prepare pad bitmaps and animation state before rendering the Live Signal card.
        val pxPerMm = density * 160f / 25.4f
        var effectFrameNs by remember { mutableLongStateOf(0L) }
        val meshCols = 10
        val meshRows = 8
        val meshVerts = remember { FloatArray((meshCols + 1) * (meshRows + 1) * 2) }
        val blindState = rememberUpdatedState(blindTexture != null)

        // Decode & center-crop the uploaded photo off the main thread to match the scratch pad size.
        LaunchedEffect(uploadedPhotoUri, padSize) {
            val uri = uploadedPhotoUri
            if (uri == null || padSize.width <= 0 || padSize.height <= 0) {
                if (uri == null) uploadedPhotoBitmap = null
                return@LaunchedEffect
            }
            uploadedPhotoBitmap = withContext(Dispatchers.IO) {
                decodeCenterCroppedPhoto(context, uri, padSize.width, padSize.height)
            }
        }

        val fabricBitmap = remember(active, padSize, pxPerMm, blindTexture, photoMode) {
            if (blindTexture != null || photoMode || active == null || padSize.width <= 0 || padSize.height <= 0) {
                null
            } else {
                loadOrDrawFabricBitmap(context, active, padSize.width, padSize.height, pxPerMm)
            }
        }

        // Show uploaded photo if present (unless in blind test mode); otherwise show the drawn fabric.
        val padBitmap = if (blindTexture != null) null else (uploadedPhotoBitmap ?: fabricBitmap)

        // Frame clock driving ripple expansion & smooth cloth spring-back at 60+ fps.
        LaunchedEffect(touchEffect) {
            var prevNs = 0L
            while (true) {
                withFrameNanos { frameNs ->
                    val dt = if (prevNs == 0L) 1f / 60f else ((frameNs - prevNs) / 1_000_000_000f)
                    prevNs = frameNs
                    touchEffect.step(frameNs, dt)
                    effectFrameNs = frameNs
                }
            }
        }

        // Card 1: Live Signal & Scratch Pad (immediately visible above the fold).
        val neutralTexture = remember {
            Texture("Pending", pitch = 0.5f, intensity = 0.3f, randomness = 0.2f, spacingMm = 1.0f, sharpness = 0.4f)
        }
        val graphLabel = when {
            blindTexture != null -> "Hidden"
            active != null -> active.name
            isClassifying -> "Detecting"
            else -> "Pick fabric"
        }
        val graphColor = when {
            blindTexture != null -> Color(0xFF4DD0E1)
            active != null -> textureGraphColor(active)
            else -> Color(0xFF9CA3AF)
        }
        SectionCard(title = "Live Signal & Scratch Pad") {
            VibrationGraph(
                signal = signal,
                fabricName = graphLabel,
                accentColor = graphColor,
                methodName = engine.tier.name,
            )

            Box(
                Modifier
                    .fillMaxWidth()
                    .height(270.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFFEDEFF2))
                    .border(1.dp, Color(0xFFD1D5DB), RoundedCornerShape(10.dp))
                    .onSizeChanged { padSize = it }
                    .pointerInput(Unit) {
                        val touchPxPerMm = this.density * 160f / 25.4f
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            var lastPos = down.position
                            var lastT = down.uptimeMillis
                            var speed = 0f
                            var lastPlay = 0L
                            var lastPlayedSpeed = 0f
                            val initialTex = activeState.value ?: neutralTexture
                            touchEffect.onMove(
                                x = down.position.x,
                                y = down.position.y,
                                speedMmPerS = 0f,
                                texture = initialTex,
                                density = this.density,
                                nowNs = System.nanoTime(),
                                revealTextureStyle = !blindState.value && activeState.value != null,
                            )
                            while (true) {
                                val event = awaitPointerEvent()
                                val ch = event.changes.firstOrNull() ?: break
                                if (!ch.pressed) break
                                val dt = (ch.uptimeMillis - lastT).coerceAtLeast(1L)
                                val distMm = (ch.position - lastPos).getDistance() / touchPxPerMm
                                val instant = distMm / dt * 1000f
                                speed = 0.7f * speed + 0.3f * instant   // smoothed finger speed
                                lastPos = ch.position
                                lastT = ch.uptimeMillis

                                val currentTex = activeState.value
                                touchEffect.onMove(
                                    x = ch.position.x,
                                    y = ch.position.y,
                                    speedMmPerS = speed,
                                    texture = currentTex ?: neutralTexture,
                                    density = this.density,
                                    nowNs = System.nanoTime(),
                                    revealTextureStyle = !blindState.value && currentTex != null,
                                )

                                if (currentTex != null) {
                                    signal.update(currentTex, speed, touching = true)
                                    val changed = lastPlayedSpeed == 0f ||
                                        abs(speed - lastPlayedSpeed) / lastPlayedSpeed > 0.3f
                                    if (ch.uptimeMillis - lastPlay > 120 || changed) {
                                        engine.play(currentTex, speed)
                                        lastPlay = ch.uptimeMillis
                                        lastPlayedSpeed = speed
                                        speedText = "%.0f mm/s".format(speed)
                                    }
                                } else {
                                    // No fabric detected yet (or fallback active): keep vibration & audio silent.
                                    signal.silence()
                                    engine.stop()
                                    speedText = "%.0f mm/s".format(speed)
                                }
                                ch.consume()
                            }
                            touchEffect.onRelease()
                            signal.silence()
                            audioEngine.silenceNow()
                            engine.stop()
                            speedText = "0 mm/s"
                        }
                    },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val nowNs = effectFrameNs
                    if (padBitmap != null) {
                        if (touchEffect.dragX != 0f || touchEffect.dragY != 0f) {
                            val sharpness = active?.sharpness ?: 0.4f
                            val influencePx = (95f + (1f - sharpness) * 40f) * density
                            touchEffect.fillMeshVertices(
                                verts = meshVerts,
                                cols = meshCols,
                                rows = meshRows,
                                width = size.width,
                                height = size.height,
                                influenceRadiusPx = influencePx,
                            )
                            drawContext.canvas.nativeCanvas.drawBitmapMesh(
                                padBitmap.asAndroidBitmap(),
                                meshCols,
                                meshRows,
                                meshVerts,
                                0,
                                null,
                                0,
                                null,
                            )
                        } else {
                            drawImage(
                                image = padBitmap,
                                dstOffset = IntOffset.Zero,
                                dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                            )
                        }
                    }

                    // Expanding wavy ripple rings fading over 600 ms.
                    if (nowNs != 0L) {
                        for (r in touchEffect.ripples) {
                            if (!r.active) continue
                            val t = ((nowNs - r.birthNs).toFloat() / RIPPLE_LIFETIME_NS.toFloat())
                                .coerceIn(0f, 1f)
                            val eased = 1f - (1f - t) * (1f - t)
                            val radius = 6.dp.toPx() + eased * r.maxRadiusPx
                            val fade = (1f - t) * (1f - t * 0.35f)
                            val alpha = (r.baseAlpha * fade).coerceIn(0f, 1f)
                            if (r.softHalo) {
                                drawCircle(
                                    color = r.color.copy(alpha = alpha * 0.28f),
                                    radius = radius,
                                    center = Offset(r.x, r.y),
                                    style = Stroke(width = r.strokeWidthPx * 2.1f),
                                )
                            }
                            drawCircle(
                                color = r.color.copy(alpha = alpha),
                                radius = radius,
                                center = Offset(r.x, r.y),
                                style = Stroke(width = r.strokeWidthPx * (1f - 0.3f * t)),
                            )
                        }
                    }

                    // Subtle soft touch indicator at the current finger / sweep position.
                    if (touchEffect.isPressed) {
                        drawCircle(
                            color = Color.White.copy(alpha = 0.28f),
                            radius = 18.dp.toPx(),
                            center = touchEffect.currentOffset(),
                        )
                        drawCircle(
                            color = Color.White.copy(alpha = 0.65f),
                            radius = 8.dp.toPx(),
                            center = touchEffect.currentOffset(),
                            style = Stroke(width = 2.dp.toPx()),
                        )
                    }
                }

                if (autoDemoRunning) {
                    // Large centered fabric title during Auto demo.
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.52f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp),
                            ) {
                                Text(
                                    text = selected.name,
                                    fontSize = 34.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    textAlign = TextAlign.Center,
                                )
                                Text(
                                    text = if (demoPausing) "Pausing before next fabric..." else "Auto demo • 60 mm/s",
                                    fontSize = 13.sp,
                                    color = Color.White.copy(alpha = 0.92f),
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                } else {
                    // Corner pills keep the center clear for sliding and viewing uploaded photos.
                    Surface(
                        color = Color.Black.copy(alpha = if (blindTexture == null) 0.52f else 0.16f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(graphColor),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = when {
                                    blindTexture != null -> "Hidden fabric"
                                    isClassifying -> "Analyzing photo..."
                                    active != null && photoMode -> {
                                        val res = mlResult
                                        if (res != null && res.isConfident &&
                                            textureForMlLabel(res.top1.label)?.name == active.name
                                        ) {
                                            "${active.name} (${(res.top1.confidence * 100f).roundToInt()}%)"
                                        } else {
                                            "${active.name} (manual)"
                                        }
                                    }
                                    active != null -> active.name
                                    else -> "Pick fabric below"
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (blindTexture == null) Color.White else Color(0xFF1F2937),
                            )
                        }
                    }

                    Surface(
                        color = Color.Black.copy(alpha = if (blindTexture == null) 0.52f else 0.16f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp),
                    ) {
                        Text(
                            text = when {
                                speedText != "0 mm/s" -> speedText
                                active == null -> "Pick fabric to feel"
                                else -> "Slide to feel"
                            },
                            fontSize = 11.sp,
                            color = if (blindTexture == null) Color.White else Color(0xFF1F2937),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }

        // Card 2: Demo Controls (Sound toggle, Auto demo, and Upload photo row with thumbnail).
        SectionCard(title = "Demo Controls") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (soundOn) {
                    Button(
                        onClick = {
                            soundOn = false
                            audioEngine.setEnabled(false)
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Sound: ON") }
                } else {
                    OutlinedButton(
                        onClick = {
                            soundOn = true
                            audioEngine.setEnabled(true)
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Sound: OFF") }
                }

                if (autoDemoRunning) {
                    Button(
                        onClick = { autoDemoRunning = false },
                        modifier = Modifier.weight(1f),
                    ) { Text("Stop demo") }
                } else {
                    OutlinedButton(
                        onClick = {
                            blindTexture = null
                            autoDemoRunning = true
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Auto demo") }
                }
            }

            // Upload photo row with thumbnail preview when a photo is selected.
            if (blindTexture == null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFFF3F4F6),
                    border = BorderStroke(1.dp, Color(0xFFE0E3E8)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val thumb = uploadedPhotoBitmap
                        if (thumb != null) {
                            Image(
                                bitmap = thumb,
                                contentDescription = "Uploaded cloth photo preview",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .border(1.dp, Color(0xFFD1D5DB), RoundedCornerShape(8.dp)),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFFE5E7EB)),
                                contentAlignment = Alignment.Center,
                            ) {
                                UploadPhotoIcon(
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    uploadedPhotoUri == null -> "Cloth photo"
                                    isClassifying -> "Detecting fabric..."
                                    mlPickedTexture != null -> {
                                        val res = mlResult
                                        if (res != null && res.isConfident &&
                                            textureForMlLabel(res.top1.label)?.name == mlPickedTexture!!.name
                                        ) {
                                            val pct = (res.top1.confidence * 100f).roundToInt()
                                            "Detected: ${mlPickedTexture!!.name} ($pct%)"
                                        } else {
                                            "Selected: ${mlPickedTexture!!.name}"
                                        }
                                    }
                                    else -> "Need manual pick"
                                },
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF1F2937),
                            )
                            Text(
                                text = when {
                                    uploadedPhotoUri == null -> "Upload a cloth photo for ML detection"
                                    isClassifying -> "Running MobileNetV3 model on device..."
                                    mlError != null -> mlError!!
                                    mlResult?.warningNote != null && mlResult!!.isConfident ->
                                        "Ready to feel (${mlResult!!.warningNote})"
                                    mlResult != null && !mlResult!!.isConfident ->
                                        mlResult!!.fallbackReason ?: "Pick the closest match below"
                                    mlPickedTexture != null -> "Scratch the pad to feel ${mlPickedTexture!!.name}"
                                    else -> "Pick a fabric below to enable scratching"
                                },
                                fontSize = 11.sp,
                                color = when {
                                    mlError != null || (mlResult != null && !mlResult!!.isConfident && mlPickedTexture == null) ->
                                        Color(0xFFB45309)
                                    mlResult?.isConfident == true -> Color(0xFF15803D)
                                    else -> Color(0xFF6B7280)
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(if (uploadedPhotoUri == null) "Upload" else "Change", fontSize = 12.sp)
                        }

                        if (uploadedPhotoUri != null) {
                            OutlinedButton(
                                onClick = {
                                    uploadedPhotoUri = null
                                    uploadedPhotoBitmap = null
                                    isClassifying = false
                                    mlResult = null
                                    mlError = null
                                    mlPickedTexture = null
                                    signal.silence()
                                    engine.stop()
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text("Clear", fontSize = 12.sp)
                            }
                        }
                    }
                }

                // Top-3 ML suggestions (shown after inference so user can confirm or pick on fallback).
                val currentResult = mlResult
                if (uploadedPhotoUri != null && currentResult != null && currentResult.top3.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (currentResult.isConfident) {
                                "Top matches (tap to switch):"
                            } else {
                                "Fallback — top 3 guesses (tap one to feel):"
                            },
                            fontSize = 11.sp,
                            color = if (currentResult.isConfident) Color(0xFF6B7280) else Color(0xFFB45309),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            currentResult.top3.forEach { pred ->
                                val tex = textureForMlLabel(pred.label)
                                val isPicked = tex != null && mlPickedTexture?.name == tex.name
                                val pct = (pred.confidence * 100f).roundToInt()
                                val chipLabel = "${pred.displayName} $pct%"
                                if (isPicked) {
                                    Button(
                                        onClick = { if (tex != null) mlPickedTexture = tex },
                                        modifier = Modifier.weight(1f),
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                    ) {
                                        Text(chipLabel, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                } else {
                                    OutlinedButton(
                                        onClick = { if (tex != null) mlPickedTexture = tex },
                                        modifier = Modifier.weight(1f),
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                    ) {
                                        Text(chipLabel, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Card 3: Fabrics & Method selector (active selections clearly highlighted).
        SectionCard(title = "Fabrics & Method") {
            if (blindTexture == null) {
                TEXTURES.chunked(3).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        row.forEach { t ->
                            val isSelected = if (photoMode) {
                                mlPickedTexture?.name == t.name
                            } else {
                                t == selected
                            }
                            val swatch = textureGraphColor(t)
                            if (isSelected) {
                                Button(
                                    onClick = {
                                        autoDemoRunning = false
                                        selected = t
                                        if (uploadedPhotoUri != null) {
                                            mlPickedTexture = t
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                    border = BorderStroke(1.5.dp, swatch),
                                ) {
                                    Box(
                                        Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(swatch),
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(t.name, fontSize = 12.sp, maxLines = 1)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = {
                                        autoDemoRunning = false
                                        selected = t
                                        if (uploadedPhotoUri != null) {
                                            mlPickedTexture = t
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                ) {
                                    Box(
                                        Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(swatch),
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(t.name, fontSize = 12.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            } else {
                Text(
                    "Blind test active: slide on the pad above, then guess below.",
                    fontSize = 12.sp,
                    color = Color(0xFF4B5563),
                )
            }

            Text(
                text = "Method: $tierName",
                fontSize = 12.sp,
                color = Color(0xFF4B5563),
                modifier = Modifier.padding(top = 2.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val isAuto = engine.forcedTier == null
                if (isAuto) {
                    Button(
                        onClick = { engine.forcedTier = null; tierName = "Auto (${engine.detectedTier})" },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) { Text("Auto", fontSize = 11.sp) }
                } else {
                    OutlinedButton(
                        onClick = { engine.forcedTier = null; tierName = "Auto (${engine.detectedTier})" },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) { Text("Auto", fontSize = 11.sp) }
                }

                Tier.entries.filter { it.ordinal >= engine.detectedTier.ordinal }.forEach { t ->
                    val isTierSelected = engine.forcedTier == t
                    if (isTierSelected) {
                        Button(
                            onClick = { engine.forcedTier = t; tierName = t.name },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            colors = ButtonDefaults.buttonColors(),
                        ) { Text(t.name.take(5), fontSize = 11.sp) }
                    } else {
                        OutlinedButton(
                            onClick = { engine.forcedTier = t; tierName = t.name },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        ) { Text(t.name.take(5), fontSize = 11.sp) }
                    }
                }
            }
        }

        // Card 4: Blind Test controls.
        SectionCard(title = "Blind Test") {
            Text(
                text = "Score: $correct / $tries" + if (lastResult.isNotEmpty()) "  •  $lastResult" else "",
                fontSize = 13.sp,
                color = Color(0xFF1F2937),
            )
            if (blindTexture == null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        autoDemoRunning = false
                        blindTexture = TEXTURES.random()
                        lastResult = ""
                    }) { Text("Start blind round") }
                    OutlinedButton(onClick = { tries = 0; correct = 0; lastResult = "" }) {
                        Text("Reset score")
                    }
                }
            } else {
                TEXTURES.chunked(3).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        row.forEach { guess ->
                            OutlinedButton(
                                onClick = {
                                    val answer = blindTexture!!
                                    tries++
                                    if (guess == answer) { correct++; lastResult = "Right: ${answer.name}" }
                                    else lastResult = "Wrong: it was ${answer.name}"
                                    blindTexture = null
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                            ) { Text(guess.name, fontSize = 12.sp, maxLines = 1) }
                        }
                    }
                }
                OutlinedButton(onClick = { tries = 0; correct = 0; lastResult = "" }) {
                    Text("Reset score")
                }
            }
        }

        // Collapsible Device Info card (collapsed by default to reduce scrolling).
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = Color.White,
            border = BorderStroke(1.dp, Color(0xFFE5E7EB)),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { deviceInfoExpanded = !deviceInfoExpanded }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Device info",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF374151),
                    )
                    Text(
                        text = if (deviceInfoExpanded) "Hide ▲" else "Show ▼",
                        fontSize = 11.sp,
                        color = Color(0xFF6B7280),
                    )
                }
                if (deviceInfoExpanded) {
                    Text(
                        text = engine.report,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = Color(0xFF374151),
                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun SectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = Color.White,
        border = BorderStroke(1.dp, Color(0xFFE5E7EB)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF374151),
            )
            content()
        }
    }
}

/**
 * Simple vector upload-photo icon drawn with Compose Canvas (no extra icon library needed).
 */
@Composable
private fun UploadPhotoIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)

        // Photo frame.
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.08f, h * 0.16f),
            size = Size(w * 0.84f, h * 0.72f),
            cornerRadius = CornerRadius(w * 0.12f, w * 0.12f),
            style = stroke,
        )

        // Small sun dot.
        drawCircle(
            color = color,
            radius = w * 0.07f,
            center = Offset(w * 0.30f, h * 0.38f),
        )

        // Simple mountain ridge inside frame.
        val mountain = Path().apply {
            moveTo(w * 0.14f, h * 0.78f)
            lineTo(w * 0.42f, h * 0.50f)
            lineTo(w * 0.62f, h * 0.68f)
            lineTo(w * 0.76f, h * 0.55f)
            lineTo(w * 0.88f, h * 0.78f)
        }
        drawPath(mountain, color = color, style = stroke)

        // Upward upload arrow in top-right corner.
        val arrowX = w * 0.78f
        drawLine(color, Offset(arrowX, h * 0.38f), Offset(arrowX, h * 0.05f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
        drawLine(color, Offset(arrowX - w * 0.13f, h * 0.18f), Offset(arrowX, h * 0.05f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
        drawLine(color, Offset(arrowX + w * 0.13f, h * 0.18f), Offset(arrowX, h * 0.05f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
    }
}

/**
 * Decodes an uploaded photo URI upright (applying EXIF orientation) and safely downsampled
 * so the ML classifier receives the exact orientation and crisp detail without OOM.
 */
private fun decodeOrientedPhoto(
    context: Context,
    uri: Uri,
    maxSide: Int,
): Bitmap? {
    return try {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        }
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null

        var sampleSize = 1
        while (boundsOpts.outWidth / (sampleSize * 2) >= maxSide &&
            boundsOpts.outHeight / (sampleSize * 2) >= maxSide
        ) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        val orientation = context.contentResolver.openInputStream(uri)?.use { stream ->
            ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        } ?: ExifInterface.ORIENTATION_NORMAL

        FabricClassifier.applyExifRotation(decoded, orientation)
    } catch (_: Throwable) {
        null
    }
}

/**
 * Decodes a picked photo URI safely (EXIF-oriented and downsampled) and center-crops it to fill
 * the scratching pad dimensions.
 */
private fun decodeCenterCroppedPhoto(
    context: Context,
    uri: Uri,
    targetW: Int,
    targetH: Int,
): ImageBitmap? {
    return try {
        val decoded = decodeOrientedPhoto(context, uri, maxSide = max(targetW, targetH)) ?: return null

        // Center-crop to match the scratch pad aspect ratio cleanly without stretching.
        val scale = max(
            targetW.toFloat() / decoded.width.toFloat(),
            targetH.toFloat() / decoded.height.toFloat(),
        )
        val scaledW = (decoded.width * scale).toInt().coerceAtLeast(targetW)
        val scaledH = (decoded.height * scale).toInt().coerceAtLeast(targetH)
        val scaled = Bitmap.createScaledBitmap(decoded, scaledW, scaledH, true)
        val cropX = ((scaled.width - targetW) / 2).coerceAtLeast(0)
        val cropY = ((scaled.height - targetH) / 2).coerceAtLeast(0)
        val cropped = Bitmap.createBitmap(scaled, cropX, cropY, targetW, targetH)

        if (scaled !== decoded && scaled !== cropped) scaled.recycle()
        if (decoded !== cropped) decoded.recycle()

        cropped.asImageBitmap()
    } catch (_: Throwable) {
        null
    }
}
