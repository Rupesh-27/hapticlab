package com.noema.hapticlab

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { HapticLabScreen() }
            }
        }
    }
}

@Composable
fun HapticLabScreen() {
    val context = LocalContext.current
    val engine = remember { HapticEngine(context) }

    var selected by remember { mutableStateOf(TEXTURES[0]) }
    var tierName by remember { mutableStateOf("Auto (${engine.detectedTier})") }
    var speedText by remember { mutableStateOf("0 mm/s") }

    // Blind test state
    var blindTexture by remember { mutableStateOf<Texture?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    var correct by remember { mutableIntStateOf(0) }
    var lastResult by remember { mutableStateOf("") }

    val active = blindTexture ?: selected
    val activeState = rememberUpdatedState(active)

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

        // Texture choice (hidden during a blind test).
        if (blindTexture == null) {
            Text("Texture: ${selected.name}", fontSize = 13.sp)
            TEXTURES.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { t -> Button(onClick = { selected = t }) { Text(t.name) } }
                }
            }
        } else {
            Text("Blind test: slide on the pad, then pick the fabric", fontSize = 13.sp)
        }

        // The touch pad: slide a finger here to feel the active texture.
        Box(
            Modifier
                .fillMaxWidth()
                .height(260.dp)
                .background(Color(0xFFF2F2F2))
                .border(1.dp, Color.Gray)
                .pointerInput(Unit) {
                    val pxPerMm = density * 160f / 25.4f
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        var lastPos = down.position
                        var lastT = down.uptimeMillis
                        var speed = 0f
                        var lastPlay = 0L
                        var lastPlayedSpeed = 0f
                        while (true) {
                            val event = awaitPointerEvent()
                            val ch = event.changes.firstOrNull() ?: break
                            if (!ch.pressed) break
                            val dt = (ch.uptimeMillis - lastT).coerceAtLeast(1L)
                            val distMm = (ch.position - lastPos).getDistance() / pxPerMm
                            val instant = distMm / dt * 1000f
                            speed = 0.7f * speed + 0.3f * instant   // smoothed finger speed
                            lastPos = ch.position
                            lastT = ch.uptimeMillis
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
                        engine.stop()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (blindTexture == null) "Slide here: ${selected.name}\n$speedText" else "Slide here (hidden)\n$speedText",
                color = Color.DarkGray,
            )
        }

        // Blind test controls.
        Spacer(Modifier.height(4.dp))
        Text("Blind test score: $correct / $tries  $lastResult", fontSize = 13.sp)
        if (blindTexture == null) {
            Button(onClick = { blindTexture = TEXTURES.random(); lastResult = "" }) {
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
