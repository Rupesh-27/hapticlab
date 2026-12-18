package com.noema.hapticlab

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Output of a single time step of [TextureSignal].
 * Both the audio synthesizer and the live waveform graph consume this so
 * what the listener hears and sees matches the vibration parameters.
 */
data class SignalFrame(
    val envelope: Float,
    val bumpTriggered: Boolean,
    val bumpStrength: Float,
    val pitchHz: Float,
    val burstLengthSec: Float,
    val noiseAmount: Float,
)

/**
 * Shared bump-pattern generator driven by the current [Texture] and finger speed (mm/s).
 *
 * Uses the same bump-rate formula as HapticEngine:
 *   bumpRate (Hz) = speedMmPerS / texture.spacingMm
 *
 * Speed below [MIN_SPEED_MM_S] or finger lifted produces silence / a flat envelope.
 */
class TextureSignal {

    @Volatile
    var texture: Texture = TEXTURES[0]

    @Volatile
    var speedMmPerS: Float = 0f

    @Volatile
    var isTouching: Boolean = false

    // Synchronized generator state shared between audio thread and UI graph thread.
    private val lock = Any()
    private val rnd = Random(13)

    private var timeUntilNextBumpSec = 0f
    private var currentBumpAmp = 0f
    private var currentBumpAgeSec = 0f
    private var currentBurstLenSec = 0.01f
    private var filteredNoise = 0f

    // Peak envelope recorded by the audio thread between UI graph reads.
    private var pendingGraphPeak = 0f
    private var lastAudioAdvanceNs = 0L

    fun update(texture: Texture, speedMmPerS: Float, touching: Boolean = speedMmPerS >= MIN_SPEED_MM_S) {
        this.texture = texture
        this.speedMmPerS = speedMmPerS
        this.isTouching = touching
    }

    fun silence() {
        this.isTouching = false
        this.speedMmPerS = 0f
        synchronized(lock) {
            timeUntilNextBumpSec = 0f
            currentBumpAmp = 0f
            currentBumpAgeSec = 0f
            filteredNoise = 0f
            pendingGraphPeak = 0f
        }
    }

    /** Effective speed in mm/s (0 when lifted or below threshold). */
    fun activeSpeedMmPerS(): Float {
        val touching = isTouching
        val speed = speedMmPerS
        return if (touching && speed >= MIN_SPEED_MM_S) speed else 0f
    }

    /** Bumps per second using the same formula as HapticEngine. */
    fun bumpRateHz(): Float {
        val speed = activeSpeedMmPerS()
        if (speed <= 0f) return 0f
        return speed / max(0.05f, texture.spacingMm)
    }

    /**
     * Advances the shared bump pattern by [dtSec] seconds.
     * Pass [fromAudioThread] = true from the AudioTrack synthesis loop so the
     * graph reuses the exact peak envelope generated for audio playback.
     */
    fun advance(dtSec: Float, fromAudioThread: Boolean = false): SignalFrame {
        val t = texture
        val speed = activeSpeedMmPerS()
        val pitchHz = 300f + t.pitch.coerceIn(0f, 1f) * 900f
        val burstLenSec = burstDurationSec(t.sharpness)
        val noiseAmount = t.randomness.coerceIn(0f, 1f) * t.intensity.coerceIn(0f, 1f)

        if (speed <= 0f || dtSec <= 0f) {
            synchronized(lock) {
                currentBumpAmp = 0f
                timeUntilNextBumpSec = 0f
                filteredNoise *= 0.85f
                if (fromAudioThread) {
                    lastAudioAdvanceNs = System.nanoTime()
                    pendingGraphPeak = 0f
                }
            }
            return SignalFrame(
                envelope = 0f,
                bumpTriggered = false,
                bumpStrength = 0f,
                pitchHz = pitchHz,
                burstLengthSec = burstLenSec,
                noiseAmount = 0f,
            )
        }

        val bumpRate = speed / max(0.05f, t.spacingMm)
        val baseIntervalSec = 1f / max(0.5f, bumpRate)
        val speedGain = (speed / 80f).coerceIn(0.45f, 1.25f)

        var triggered = false
        var triggerStrength = 0f
        val env: Float

        synchronized(lock) {
            // Smooth low-pass white noise scaled by randomness for fuzzy/gritty envelope detail.
            val white = rnd.nextFloat() * 2f - 1f
            val smoothAlpha = (dtSec / (0.002f + (1f - t.sharpness) * 0.006f)).coerceIn(0.02f, 0.5f)
            filteredNoise += smoothAlpha * (white - filteredNoise)

            timeUntilNextBumpSec -= dtSec
            if (timeUntilNextBumpSec <= 0f) {
                triggered = true
                // Timing jitter scaled by randomness (0 = perfectly even, 1 = very irregular).
                val timingJitter = 1f + t.randomness * 0.7f * (rnd.nextFloat() * 2f - 1f)
                val nextInterval = max(0.003f, baseIntervalSec * timingJitter.coerceAtLeast(0.25f))
                timeUntilNextBumpSec = nextInterval

                // Strength jitter scaled by randomness around texture intensity.
                val strengthJitter = 1f - t.randomness * 0.55f * rnd.nextFloat()
                triggerStrength = (t.intensity * speedGain * strengthJitter).coerceIn(0f, 1f)
                currentBumpAmp = triggerStrength
                currentBumpAgeSec = 0f
                currentBurstLenSec = burstLenSec
            } else {
                currentBumpAgeSec += dtSec
            }

            // Sharp fabrics decay quickly (~4 ms click); soft fabrics swell/decay gently (~15 ms).
            val tau = max(0.0012f, currentBurstLenSec * 0.42f)
            val decay = exp((-currentBumpAgeSec / tau).toDouble()).toFloat()
            val bumpEnv = currentBumpAmp * decay

            // Soft fabrics get a subtle rounded attack so bumps don't look needle-sharp.
            val attackSec = (1f - t.sharpness) * 0.0025f
            val attackGain = if (attackSec > 0.0001f && currentBumpAgeSec < attackSec) {
                0.4f + 0.6f * (currentBumpAgeSec / attackSec)
            } else {
                1f
            }

            // Slight continuous noise floor scaled by randomness (Wool fuzzy, Corduroy clean).
            val noiseRipple = kotlin.math.abs(filteredNoise) * noiseAmount * 0.35f
            env = min(1f, max(0f, bumpEnv * attackGain + noiseRipple))

            if (fromAudioThread) {
                lastAudioAdvanceNs = System.nanoTime()
                if (env > pendingGraphPeak) pendingGraphPeak = env
            }
        }

        return SignalFrame(
            envelope = env,
            bumpTriggered = triggered,
            bumpStrength = triggerStrength,
            pitchHz = pitchHz,
            burstLengthSec = burstLenSec,
            noiseAmount = noiseAmount,
        )
    }

    /**
     * Returns the peak envelope over the latest UI frame interval (~[dtSec] seconds).
     * When the audio thread is actively running, reuses the exact peak produced by it.
     * When sound is OFF, sub-steps [advance] at ~0.5 ms so narrow sharp spikes are never missed.
     */
    fun pollGraphEnvelope(dtSec: Float): Float {
        if (activeSpeedMmPerS() <= 0f) {
            synchronized(lock) { pendingGraphPeak = 0f }
            return 0f
        }
        val audioActive = synchronized(lock) {
            val now = System.nanoTime()
            val ageMs = (now - lastAudioAdvanceNs) / 1_000_000L
            if (lastAudioAdvanceNs != 0L && ageMs in 0L..120L) {
                val peak = pendingGraphPeak
                pendingGraphPeak = 0f
                return peak
            }
            false
        }
        if (audioActive) return 0f

        val clampedDt = dtSec.coerceIn(0.001f, 0.05f)
        val subStep = 0.0005f
        val steps = max(1, (clampedDt / subStep).toInt())
        val stepDt = clampedDt / steps
        var peak = 0f
        repeat(steps) {
            val sample = advance(stepDt, fromAudioThread = false)
            if (sample.envelope > peak) peak = sample.envelope
        }
        return peak
    }

    companion object {
        const val MIN_SPEED_MM_S = 5f

        /** Maps sharpness (0..1) to burst duration: soft ≈ 15 ms, sharp ≈ 4 ms. */
        fun burstDurationSec(sharpness: Float): Float {
            val ms = 15f - sharpness.coerceIn(0f, 1f) * 11f
            return ms / 1000f
        }
    }
}
