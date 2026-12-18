package com.noema.hapticlab

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class MainActivity : ComponentActivity() {
    private lateinit var hapticEngine: HapticEngine
    private val textureSignal = TextureSignal()
    private lateinit var audioEngine: AudioEngine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hapticEngine = HapticEngine(this)
        audioEngine = AudioEngine(textureSignal)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    HapticLabScreen(
                        engine = hapticEngine,
                        signal = textureSignal,
                        audioEngine = audioEngine,
                    )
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
        super.onDestroy()
    }
}

@Composable
fun HapticLabScreen(
    engine: HapticEngine,
    signal: TextureSignal,
    audioEngine: AudioEngine,
) {
    var selected by remember { mutableStateOf(TEXTURES[0]) }
    var tierName by remember { mutableStateOf("Auto (${engine.detectedTier})") }
    var speedText by remember { mutableStateOf("0 mm/s") }
    var soundOn by remember { mutableStateOf(true) }
    var autoDemoRunning by remember { mutableStateOf(false) }
    var demoPausing by remember { mutableStateOf(false) }

    // Blind test state
    var blindTexture by remember { mutableStateOf<Texture?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    var correct by remember { mutableIntStateOf(0) }
    var lastResult by remember { mutableStateOf("") }

    val active = blindTexture ?: selected
    val activeState = rememberUpdatedState(active)
    val density = LocalDensity.current.density
    var padSize by remember { mutableStateOf(IntSize.Zero) }
    val touchEffect = remember { TouchEffectState() }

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
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Texture Touch: Haptic Lab", fontSize = 20.sp)
        Text(engine.report, fontFamily = FontFamily.Monospace, fontSize = 11.sp)

        // Compare methods on the same phone.
        Text("Method: $tierName", fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { engine.forcedTier = null; tierName = "Auto (${engine.detectedTier})" }) { Text("Auto") }
            Tier.entries.filter { it.ordinal >= engine.detectedTier.ordinal }.forEach { t ->
                OutlinedButton(onClick = { engine.forcedTier = t; tierName = t.name }) {
                    Text(t.name.take(5), fontSize = 11.sp)
                }
            }
        }

        // Sound ON/OFF toggle (default ON) + Auto demo button for Google Meet demos.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (soundOn) {
                Button(onClick = {
                    soundOn = false
                    audioEngine.setEnabled(false)
                }) { Text("Sound: ON") }
            } else {
                OutlinedButton(onClick = {
                    soundOn = true
                    audioEngine.setEnabled(true)
                }) { Text("Sound: OFF") }
            }

            if (autoDemoRunning) {
                Button(onClick = { autoDemoRunning = false }) { Text("Stop demo") }
            } else {
                OutlinedButton(onClick = {
                    blindTexture = null
                    autoDemoRunning = true
                }) { Text("Auto demo") }
            }
        }

        // Texture choice (hidden during a blind test).
        if (blindTexture == null) {
            Text("Texture: ${selected.name}", fontSize = 13.sp)
            TEXTURES.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { t ->
                        Button(onClick = {
                            autoDemoRunning = false
                            selected = t
                        }) { Text(t.name) }
                    }
                }
            }
        } else {
            Text("Blind test: slide on the pad, then pick the fabric", fontSize = 13.sp)
        }

        // Live scrolling waveform graph (works even when sound is OFF).
        val graphLabel = if (blindTexture == null) active.name else "Hidden"
        val graphColor = if (blindTexture == null) textureGraphColor(active) else Color(0xFF4DD0E1)
        VibrationGraph(
            signal = signal,
            fabricName = graphLabel,
            accentColor = graphColor,
            methodName = engine.tier.name,
        )

        // The touch pad: slide a finger here to feel the active texture.
        val context = LocalContext.current
        val pxPerMm = density * 160f / 25.4f
        var effectFrameNs by remember { mutableLongStateOf(0L) }
        val meshCols = 10
        val meshRows = 8
        val meshVerts = remember { FloatArray((meshCols + 1) * (meshRows + 1) * 2) }
        val blindState = rememberUpdatedState(blindTexture != null)

        val fabricBitmap = remember(active, padSize, pxPerMm, blindTexture) {
            if (blindTexture != null || padSize.width <= 0 || padSize.height <= 0) {
                null
            } else {
                loadOrDrawFabricBitmap(context, active, padSize.width, padSize.height, pxPerMm)
            }
        }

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

        Box(
            Modifier
                .fillMaxWidth()
                .height(260.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFFF2F2F2))
                .border(1.dp, Color.Gray, RoundedCornerShape(8.dp))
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
                        touchEffect.onMove(
                            x = down.position.x,
                            y = down.position.y,
                            speedMmPerS = 0f,
                            texture = activeState.value,
                            density = this.density,
                            nowNs = System.nanoTime(),
                            revealTextureStyle = !blindState.value,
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
                            signal.update(activeState.value, speed, touching = true)
                            touchEffect.onMove(
                                x = ch.position.x,
                                y = ch.position.y,
                                speedMmPerS = speed,
                                texture = activeState.value,
                                density = this.density,
                                nowNs = System.nanoTime(),
                                revealTextureStyle = !blindState.value,
                            )
                            val changed = lastPlayedSpeed == 0f ||
                                abs(speed - lastPlayedSpeed) / lastPlayedSpeed > 0.3f
                            if (ch.uptimeMillis - lastPlay > 120 || changed) {
                                engine.play(activeState.value, speed)
                                lastPlay = ch.uptimeMillis
                                lastPlayedSpeed = speed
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
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val nowNs = effectFrameNs
                if (fabricBitmap != null) {
                    if (touchEffect.dragX != 0f || touchEffect.dragY != 0f) {
                        val influencePx = (95f + (1f - active.sharpness) * 40f) * density
                        touchEffect.fillMeshVertices(
                            verts = meshVerts,
                            cols = meshCols,
                            rows = meshRows,
                            width = size.width,
                            height = size.height,
                            influenceRadiusPx = influencePx,
                        )
                        drawContext.canvas.nativeCanvas.drawBitmapMesh(
                            fabricBitmap.asAndroidBitmap(),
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
                            image = fabricBitmap,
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
            Surface(
                color = Color.Black.copy(alpha = if (blindTexture == null) 0.48f else 0.12f),
                shape = RoundedCornerShape(10.dp),
            ) {
                if (autoDemoRunning) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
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
                            color = Color.White.copy(alpha = 0.9f),
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    Text(
                        if (blindTexture == null) "Slide here: ${selected.name}\n$speedText" else "Slide here (hidden)\n$speedText",
                        color = if (blindTexture == null) Color.White else Color.DarkGray,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }
        }

        // Blind test controls.
        Spacer(Modifier.height(4.dp))
        Text("Blind test score: $correct / $tries  $lastResult", fontSize = 13.sp)
        if (blindTexture == null) {
            Button(onClick = {
                autoDemoRunning = false
                blindTexture = TEXTURES.random()
                lastResult = ""
            }) {
                Text("Start blind round")
            }
        } else {
            TEXTURES.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { guess ->
                        OutlinedButton(onClick = {
                            val answer = blindTexture!!
                            tries++
                            if (guess == answer) { correct++; lastResult = "Right: ${answer.name}" }
                            else lastResult = "Wrong: it was ${answer.name}"
                            blindTexture = null
                        }) { Text(guess.name) }
                    }
                }
            }
        }
        OutlinedButton(onClick = { tries = 0; correct = 0; lastResult = "" }) { Text("Reset score") }
    }
}
