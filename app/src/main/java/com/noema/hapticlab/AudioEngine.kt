package com.noema.hapticlab

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Tunable per-fabric sound parameters for continuous cloth-friction synthesis.
 */
data class FabricSoundProfile(
    val centerHz: Float,   // band-pass centre frequency (Hz)
    val q: Float,          // band-pass resonance / bandwidth Q
    val ridgeDepth: Float, // raised-cosine ridge modulation depth (0..1)
    val volume: Float,     // overall fabric loudness (0..1)
)

/** Per-fabric sound settings kept in one place for easy tuning. */
val FABRIC_SOUND_PROFILES: Map<String, FabricSoundProfile> = mapOf(
    "Silk"     to FabricSoundProfile(centerHz = 4500f, q = 0.7f, ridgeDepth = 0.05f, volume = 0.25f), // very quiet smooth airy hiss
    "Cotton"   to FabricSoundProfile(centerHz = 2500f, q = 0.8f, ridgeDepth = 0.15f, volume = 0.45f), // soft brushing
    "Linen"    to FabricSoundProfile(centerHz = 2800f, q = 1.0f, ridgeDepth = 0.35f, volume = 0.55f), // dry, slightly uneven
    "Denim"    to FabricSoundProfile(centerHz = 1800f, q = 1.2f, ridgeDepth = 0.40f, volume = 0.70f), // rough coarse scrape
    "Corduroy"     to FabricSoundProfile(centerHz = 1500f, q = 1.4f, ridgeDepth = 0.80f, volume = 0.75f), // clear rhythmic "zzt-zzt"
    "Wool"         to FabricSoundProfile(centerHz =  900f, q = 0.6f, ridgeDepth = 0.20f, volume = 0.45f), // muffled, warm, fuzzy
    "Cotton Blend" to FabricSoundProfile(centerHz = 2700f, q = 0.8f, ridgeDepth = 0.12f, volume = 0.40f), // smooth light cotton feel
    "Polyester"    to FabricSoundProfile(centerHz = 3400f, q = 0.85f, ridgeDepth = 0.10f, volume = 0.36f), // crisp sleek synthetic hiss
    "Viscose"      to FabricSoundProfile(centerHz = 3900f, q = 0.75f, ridgeDepth = 0.08f, volume = 0.30f), // silky soft airy sheen
)

private val DEFAULT_SOUND_PROFILE =
    FabricSoundProfile(centerHz = 2200f, q = 0.9f, ridgeDepth = 0.20f, volume = 0.45f)

/**
 * Low-latency streaming AudioTrack synthesizer generating continuous cloth-friction noise.
 * Outputs 16-bit mono PCM at 44100 Hz in ~20 ms chunks on a background thread.
 *
 * Does not advance [TextureSignal]'s bump clock so the graph continues using TextureSignal
 * independently without interference.
 */
class AudioEngine(private val signal: TextureSignal) {

    @Volatile
    private var running = false

    @Volatile
    private var enabled = true

    @Volatile
    private var track: AudioTrack? = null

    private var workerThread: Thread? = null
    private val lifecycleLock = Any()

    fun isEnabled(): Boolean = enabled

    fun setEnabled(value: Boolean) {
        enabled = value
        if (!value) {
            try {
                track?.pause()
                track?.flush()
            } catch (_: IllegalStateException) {
            }
        } else if (running) {
            try {
                track?.play()
            } catch (_: IllegalStateException) {
            }
        }
    }

    fun start() {
        synchronized(lifecycleLock) {
            if (running) return
            val minBufBytes = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBufBytes <= 0) return

            val chunkBytes = CHUNK_SAMPLES * 2
            val bufferBytes = max(minBufBytes, chunkBytes * 2)

            val audioTrack = try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufferBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } catch (_: Throwable) {
                return
            }

            track = audioTrack
            running = true
            if (enabled) {
                try {
                    audioTrack.play()
                } catch (_: IllegalStateException) {
                }
            }

            val thread = Thread({ renderLoop(audioTrack) }, "HapticLab-Audio")
            thread.priority = Thread.MAX_PRIORITY
            workerThread = thread
            thread.start()
        }
    }

    fun stop() {
        val threadToJoin: Thread?
        val trackToRelease: AudioTrack?
        synchronized(lifecycleLock) {
            running = false
            threadToJoin = workerThread
            workerThread = null
            trackToRelease = track
            track = null
        }

        try {
            trackToRelease?.pause()
            trackToRelease?.flush()
            trackToRelease?.stop()
        } catch (_: IllegalStateException) {
        }

        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            try {
                threadToJoin.join(300L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        try {
            trackToRelease?.release()
        } catch (_: IllegalStateException) {
        }
    }

    /**
     * Kept for caller compatibility on finger lift.
     * Deliberately does not flush the AudioTrack so the 60 ms fade-out completes smoothly.
     */
    fun silenceNow() {
        // Render loop observes signal.activeSpeedMmPerS() == 0 and runs the 60 ms fade-out.
    }

    private fun renderLoop(audioTrack: AudioTrack) {
        val buffer = ShortArray(CHUNK_SAMPLES)
        val dtSec = 1f / SAMPLE_RATE
        val rnd = Random(29)

        // Speed slew limiter (~80 ms ramp across full 0..150 mm/s range).
        val speedSlewPerSample = (FULL_SPEED_MM_S / SPEED_SLEW_SEC) * dtSec
        var smoothedSpeed = 0f

        // Touch envelope: 40 ms fade-in, 60 ms fade-out.
        val fadeInStep = dtSec / FADE_IN_SEC
        val fadeOutStep = dtSec / FADE_OUT_SEC
        var touchEnv = 0f

        // Smoothly interpolated per-fabric filter/output parameters.
        var curCenterHz = DEFAULT_SOUND_PROFILE.centerHz
        var curQ = DEFAULT_SOUND_PROFILE.q
        var curDepth = DEFAULT_SOUND_PROFILE.ridgeDepth
        var curVolume = DEFAULT_SOUND_PROFILE.volume
        var curRandomness = 0f
        var paramSmoothAlpha = 1f - kotlin.math.exp((-dtSec / PARAM_SMOOTH_SEC).toDouble()).toFloat()

        // 2-pole Cytomic TPT state-variable band-pass filter state.
        var ic1eq = 0f
        var ic2eq = 0f
        var a1 = 0f
        var a2 = 0f
        var a3 = 0f

        // Gentle 1-pole high-pass filter at 150 Hz to remove rumble.
        val hpAlpha = (1.0 / (1.0 + 2.0 * PI * HIGH_PASS_HZ / SAMPLE_RATE)).toFloat()
        var hpPrevIn = 0f
        var hpOut = 0f

        // Raised-cosine ridge oscillator phase.
        var ridgePhase = 0.0

        // Slow random wobble (updates every 30..80 ms, smoothed — never per-sample jumps).
        var wobbleTimerSec = 0f
        var targetGainWobble = 0f
        var targetRateWobble = 0f
        var gainWobble = 0f
        var rateWobble = 0f
        val wobbleSmoothAlpha = 1f - kotlin.math.exp((-dtSec / WOBBLE_SMOOTH_SEC).toDouble()).toFloat()

        var tailZerosWritten = true

        while (running) {
            if (!enabled) {
                smoothedSpeed = 0f
                touchEnv = 0f
                ic1eq = 0f
                ic2eq = 0f
                hpPrevIn = 0f
                hpOut = 0f
                gainWobble = 0f
                rateWobble = 0f
                tailZerosWritten = true
                try {
                    Thread.sleep(20L)
                } catch (_: InterruptedException) {
                    break
                }
                continue
            }

            val rawSpeed = signal.activeSpeedMmPerS()
            val touchingActive = rawSpeed >= TextureSignal.MIN_SPEED_MM_S

            if (!touchingActive && touchEnv <= 0f) {
                if (!tailZerosWritten) {
                    buffer.fill(0)
                    try {
                        audioTrack.write(buffer, 0, CHUNK_SAMPLES, AudioTrack.WRITE_BLOCKING)
                    } catch (_: IllegalStateException) {
                        break
                    }
                    tailZerosWritten = true
                    smoothedSpeed = 0f
                    ic1eq = 0f
                    ic2eq = 0f
                    hpPrevIn = 0f
                    hpOut = 0f
                    gainWobble = 0f
                    rateWobble = 0f
                }
                try {
                    Thread.sleep(8L)
                } catch (_: InterruptedException) {
                    break
                }
                continue
            }

            tailZerosWritten = false
            val tex = signal.texture
            val profile = FABRIC_SOUND_PROFILES[tex.name] ?: DEFAULT_SOUND_PROFILE
            val targetSpacing = max(0.05f, tex.spacingMm)

            // Snap fabric parameters immediately when starting from complete silence.
            if (touchEnv <= 0.0001f) {
                curCenterHz = profile.centerHz
                curQ = profile.q
                curDepth = profile.ridgeDepth
                curVolume = profile.volume
                curRandomness = tex.randomness
                smoothedSpeed = rawSpeed.coerceAtLeast(TextureSignal.MIN_SPEED_MM_S)
                ridgePhase = 0.0
                wobbleTimerSec = 0f
            }

            for (i in 0 until CHUNK_SAMPLES) {
                // Smooth touch fade-in (40 ms) and fade-out (60 ms).
                touchEnv = if (touchingActive) {
                    min(1f, touchEnv + fadeInStep)
                } else {
                    max(0f, touchEnv - fadeOutStep)
                }

                // Slew-limit finger speed (~80 ms) so loudness and tone never jump.
                val targetSpeed = if (touchingActive) rawSpeed else 0f
                val deltaSpeed = (targetSpeed - smoothedSpeed).coerceIn(-speedSlewPerSample, speedSlewPerSample)
                smoothedSpeed = max(0f, smoothedSpeed + deltaSpeed)

                // Smooth fabric transitions if switched mid-stroke.
                curCenterHz += paramSmoothAlpha * (profile.centerHz - curCenterHz)
                curQ += paramSmoothAlpha * (profile.q - curQ)
                curDepth += paramSmoothAlpha * (profile.ridgeDepth - curDepth)
                curVolume += paramSmoothAlpha * (profile.volume - curVolume)
                curRandomness += paramSmoothAlpha * (tex.randomness - curRandomness)

                // Speed-to-loudness (sqrt curve: 0 at < 5 mm/s, full at ~150 mm/s).
                val speedNorm = ((smoothedSpeed - TextureSignal.MIN_SPEED_MM_S) /
                    (FULL_SPEED_MM_S - TextureSignal.MIN_SPEED_MM_S)).coerceIn(0f, 1f)
                val speedLoudness = sqrt(speedNorm)

                // Update SVF coefficients every 16 samples (~0.36 ms) as speed shifts centre Hz (x0.75..x1.3).
                if ((i and 15) == 0) {
                    val freqMult = FREQ_MULT_SLOW + (FREQ_MULT_FAST - FREQ_MULT_SLOW) * speedNorm
                    val fc = (curCenterHz * freqMult).coerceIn(200f, 12000f)
                    val g = tan(PI * fc.toDouble() / SAMPLE_RATE).toFloat()
                    val k = 1f / max(0.25f, curQ)
                    a1 = 1f / (1f + g * (g + k))
                    a2 = g * a1
                    a3 = g * a2
                }

                // Slow random wobble changing every 30..80 ms (never per-sample jumps).
                wobbleTimerSec -= dtSec
                if (wobbleTimerSec <= 0f) {
                    wobbleTimerSec = WOBBLE_MIN_SEC + rnd.nextFloat() * (WOBBLE_MAX_SEC - WOBBLE_MIN_SEC)
                    targetGainWobble = rnd.nextFloat() * 2f - 1f
                    targetRateWobble = rnd.nextFloat() * 2f - 1f
                }
                gainWobble += wobbleSmoothAlpha * (targetGainWobble - gainWobble)
                rateWobble += wobbleSmoothAlpha * (targetRateWobble - rateWobble)

                // Continuous white noise -> 2-pole band-pass SVF.
                val white = rnd.nextFloat() * 2f - 1f
                val v3 = white - ic2eq
                val v1 = a1 * ic1eq + a2 * v3
                val v2 = ic2eq + a2 * ic1eq + a3 * v3
                ic1eq = 2f * v1 - ic1eq
                ic2eq = 2f * v2 - ic2eq
                val bandNoise = v1

                // Gentle ridge rhythm via smooth raised-cosine wave at bump rate (speed / spacingMm).
                val wobbleRateMult = (1f + curRandomness * 0.25f * rateWobble).coerceIn(0.65f, 1.35f)
                val bumpRateHz = (smoothedSpeed / targetSpacing) * wobbleRateMult
                ridgePhase += 2.0 * PI * bumpRateHz * dtSec
                if (ridgePhase >= 2.0 * PI) ridgePhase -= 2.0 * PI
                val ridgeWave = 0.5f - 0.5f * cos(ridgePhase).toFloat()
                val ridgeGain = (1f - curDepth) + curDepth * ridgeWave

                // Slow randomness wobble in gain.
                val wobbleGainMult = (1f + curRandomness * 0.30f * gainWobble).coerceIn(0.5f, 1.3f)

                val rawOut = bandNoise * ridgeGain * wobbleGainMult * curVolume * speedLoudness * touchEnv * PRE_GAIN

                // Gentle 1-pole high-pass at 150 Hz to remove rumble.
                val hp = hpAlpha * (hpOut + rawOut - hpPrevIn)
                hpPrevIn = rawOut
                hpOut = hp

                // Soft limiter (tanh), peak strictly below 0.8 (never hard clipping).
                val limited = (SOFT_LIMIT_CEILING * tanh(hp.toDouble())).toFloat()
                buffer[i] = (limited * Short.MAX_VALUE).toInt().toShort()
            }

            if (running && enabled) {
                try {
                    val written = audioTrack.write(buffer, 0, CHUNK_SAMPLES, AudioTrack.WRITE_BLOCKING)
                    if (written < 0) break
                } catch (_: IllegalStateException) {
                    break
                }
            }
        }
    }

    companion object {
        const val SAMPLE_RATE = 44100
        // ~20 ms buffer at 44100 Hz for responsive friction feedback.
        const val CHUNK_SAMPLES = SAMPLE_RATE / 50

        private const val FULL_SPEED_MM_S = 150f
        private const val SPEED_SLEW_SEC = 0.080f
        private const val FADE_IN_SEC = 0.040f
        private const val FADE_OUT_SEC = 0.060f

        private const val FREQ_MULT_SLOW = 0.75f
        private const val FREQ_MULT_FAST = 1.30f

        private const val WOBBLE_MIN_SEC = 0.030f
        private const val WOBBLE_MAX_SEC = 0.080f
        private const val WOBBLE_SMOOTH_SEC = 0.035f
        private const val PARAM_SMOOTH_SEC = 0.025f

        private const val HIGH_PASS_HZ = 150.0
        private const val PRE_GAIN = 2.6f
        private const val SOFT_LIMIT_CEILING = 0.78
    }
}
