package com.noema.hapticlab

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** Best haptic method the phone supports, from richest to simplest. */
enum class Tier { ENVELOPE, PRIMITIVES, AMPLITUDE, ON_OFF }

class HapticEngine(context: Context) {

    private val vibrator: Vibrator =
        context.getSystemService(VibratorManager::class.java).defaultVibrator
    private val rnd = Random(7)

    private var loHz = 0f
    private var hiHz = 0f
    private var pointMs = 20L

    /** Forced tier for comparing methods on one phone; null = automatic. */
    var forcedTier: Tier? = null

    val detectedTier: Tier
    val report: String

    val tier: Tier get() = forcedTier ?: detectedTier

    init {
        val lines = mutableListOf<String>()
        lines += "Device: ${Build.MANUFACTURER} ${Build.MODEL}"
        lines += "Android SDK level: ${Build.VERSION.SDK_INT}"
        lines += "Has vibrator: ${vibrator.hasVibrator()}"
        lines += "Amplitude control: ${vibrator.hasAmplitudeControl()}"

        val res = vibrator.resonantFrequency
        lines += "Resonant frequency: " + if (res.isNaN()) "not reported" else "%.0f Hz".format(res)

        val primitives = vibrator.areAllPrimitivesSupported(
            VibrationEffect.Composition.PRIMITIVE_TICK,
            VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
            VibrationEffect.Composition.PRIMITIVE_CLICK,
            VibrationEffect.Composition.PRIMITIVE_THUD,
        )
        lines += "Primitives (tick, low tick, click, thud): $primitives"

        var envelope = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            // Android 16+ envelope (PWLE) support. If a name below does not compile
            // with your SDK, check android.os.Vibrator in the Android 16 reference.
            envelope = vibrator.areEnvelopeEffectsSupported()
            lines += "Envelope effects: $envelope"
            if (envelope) {
                val info = vibrator.envelopeEffectInfo
                pointMs = max(20L, info.minControlPointDurationMillis.toLong())
                lines += "  max points: ${info.maxSize}, min point: ${info.minControlPointDurationMillis} ms, " +
                    "max total: ${info.maxDurationMillis} ms"
                val profile = vibrator.frequencyProfile
                if (profile != null) {
                    val minHz = profile.minFrequencyHz
                    val maxHz = profile.maxFrequencyHz
                    val span = maxHz - minHz
                    // Stay away from the extreme ends, where output is weakest.
                    loHz = minHz + 0.1f * span
                    hiHz = maxHz - 0.1f * span
                    lines += "  frequency range: %.0f to %.0f Hz (using %.0f to %.0f)".format(minHz, maxHz, loHz, hiHz)
                } else {
                    lines += "  frequency range: not reported"
                }
            }
        } else {
            lines += "Envelope effects: needs Android 16 or newer"
        }

        detectedTier = when {
            envelope && hiHz > loHz -> Tier.ENVELOPE
            primitives -> Tier.PRIMITIVES
            vibrator.hasAmplitudeControl() -> Tier.AMPLITUDE
            else -> Tier.ON_OFF
        }
        lines += "Best texture method on this phone: $detectedTier"
        report = lines.joinToString("\n")
    }

    /** Plays the next ~160 ms of texture for the current finger speed. */
    fun play(t: Texture, speedMmPerS: Float, windowMs: Int = 160) {
        if (speedMmPerS < 5f) {
            vibrator.cancel()
            return
        }
        val bumpRate = speedMmPerS / t.spacingMm                 // bumps per second
        val speedGain = (speedMmPerS / 80f).coerceIn(0.4f, 1.3f)  // faster stroke = a bit stronger
        val effect = when (tier) {
            Tier.ENVELOPE -> envelopeEffect(t, bumpRate, speedGain, windowMs)
            Tier.PRIMITIVES -> primitiveEffect(t, bumpRate, speedGain, windowMs)
            Tier.AMPLITUDE -> waveformEffect(t, bumpRate, speedGain, windowMs, useAmplitude = true)
            Tier.ON_OFF -> waveformEffect(t, bumpRate, speedGain, windowMs, useAmplitude = false)
        }
        vibrator.vibrate(effect)
    }

    fun stop() = vibrator.cancel()

    /** Bump shape: sharp fabrics give square-like bumps, soft fabrics give smooth ones. */
    private fun bump(phase: Double, sharpness: Float): Float {
        val s = sin(2 * PI * phase).toFloat()
        return if (sharpness > 0.6f) (if (s > 0f) 1f else 0.25f) else 0.6f + 0.4f * s
    }

    // Richest method: frequency carries the fine grain, amplitude carries the bumps.
    private fun envelopeEffect(t: Texture, bumpRate: Float, gain: Float, windowMs: Int): VibrationEffect {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) {
            return waveformEffect(t, bumpRate, gain, windowMs, useAmplitude = true)
        }
        val span = hiHz - loHz
        val baseHz = loHz + t.pitch * span
        val points = max(2, (windowMs / pointMs).toInt())
        val builder = VibrationEffect.WaveformEnvelopeBuilder().setInitialFrequencyHz(baseHz)
        var phase = rnd.nextDouble()
        repeat(points) {
            phase += bumpRate * pointMs / 1000.0
            val jitterHz = t.randomness * 0.25f * span * (rnd.nextFloat() * 2f - 1f)
            val hz = (baseHz + jitterHz).coerceIn(loHz, hiHz)
            val ampJitter = 1f - t.randomness * 0.4f * rnd.nextFloat()
            val amp = (t.intensity * gain * bump(phase, t.sharpness) * ampJitter).coerceIn(0.02f, 1f)
            builder.addControlPoint(amp, hz, pointMs)
        }
        return builder.build()
    }

    // Middle method: individual ticks and clicks timed to the bump rate.
    private fun primitiveEffect(t: Texture, bumpRate: Float, gain: Float, windowMs: Int): VibrationEffect {
        val primitive = when {
            t.sharpness > 0.6f -> VibrationEffect.Composition.PRIMITIVE_CLICK
            t.sharpness > 0.3f -> VibrationEffect.Composition.PRIMITIVE_TICK
            else -> VibrationEffect.Composition.PRIMITIVE_LOW_TICK
        }
        // Fine fabrics have very fast bumps; cap density so ticks stay separate.
        val intervalMs = max(12f, 1000f / bumpRate)
        val count = max(1, (windowMs / intervalMs).toInt())
        val comp = VibrationEffect.startComposition()
        repeat(count) { i ->
            val jitter = 1f + t.randomness * 0.6f * (rnd.nextFloat() * 2f - 1f)
            val delay = if (i == 0) 0 else (intervalMs * jitter).roundToInt().coerceAtLeast(1)
            val scale = (t.intensity * gain * (1f - t.randomness * 0.4f * rnd.nextFloat())).coerceIn(0.05f, 1f)
            comp.addPrimitive(primitive, scale, delay)
        }
        return comp.compose()
    }

    // Simplest methods: a 10 ms step waveform (strength-controlled, or plain on/off pulses).
    private fun waveformEffect(
        t: Texture, bumpRate: Float, gain: Float, windowMs: Int, useAmplitude: Boolean,
    ): VibrationEffect {
        val stepMs = 10L
        val steps = max(2, (windowMs / stepMs).toInt())
        val timings = LongArray(steps) { stepMs }
        var phase = rnd.nextDouble()
        val amps = IntArray(steps) {
            phase += bumpRate * stepMs / 1000.0
            val grain = 1f - t.randomness * 0.5f * rnd.nextFloat()
            val v = t.intensity * gain * bump(phase, t.sharpness) * grain
            if (useAmplitude) (v.coerceIn(0f, 1f) * 255).roundToInt().coerceIn(1, 255)
            else if (v > 0.45f) 255 else 0
        }
        if (!useAmplitude && amps.all { it == 0 }) amps[0] = 255
        return VibrationEffect.createWaveform(timings, amps, -1)
    }
}
