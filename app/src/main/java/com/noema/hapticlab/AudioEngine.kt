package com.noema.hapticlab

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Low-latency streaming AudioTrack synthesizer driven by the shared [TextureSignal].
 * Outputs 16-bit mono PCM at 44100 Hz in ~20 ms chunks on a background thread.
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
            // Immediately flush any queued audio so muting feels instant.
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

    /** Clears buffered samples right away when the finger lifts. */
    fun silenceNow() {
        try {
            val t = track ?: return
            if (t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                t.pause()
                t.flush()
                if (enabled && running) {
                    t.play()
                }
            }
        } catch (_: IllegalStateException) {
        }
    }

    private fun renderLoop(audioTrack: AudioTrack) {
        val buffer = ShortArray(CHUNK_SAMPLES)
        val dtSec = 1f / SAMPLE_RATE
        val rnd = Random(29)

        var burstPhase = 0.0
        var burstAgeSec = 1f
        var burstAmp = 0f
        var burstLenSec = 0.01f
        var burstPitchHz = 600f

        var lpNoise = 0f
        var prevWhite = 0f
        var hpNoise = 0f
        var wasActive = false

        while (running) {
            if (!enabled) {
                burstAmp = 0f
                lpNoise = 0f
                hpNoise = 0f
                wasActive = false
                try {
                    Thread.sleep(20L)
                } catch (_: InterruptedException) {
                    break
                }
                continue
            }

            val speed = signal.activeSpeedMmPerS()
            if (speed <= 0f) {
                if (wasActive) {
                    // Drain silence immediately when the finger lifts.
                    wasActive = false
                    burstAmp = 0f
                    lpNoise = 0f
                    hpNoise = 0f
                    buffer.fill(0)
                    try {
                        audioTrack.pause()
                        audioTrack.flush()
                        if (enabled && running) audioTrack.play()
                    } catch (_: IllegalStateException) {
                        break
                    }
                }
                try {
                    Thread.sleep(10L)
                } catch (_: InterruptedException) {
                    break
                }
                continue
            }

            wasActive = true
            val tex = signal.texture
            val speedGain = (speed / 80f).coerceIn(0.45f, 1.25f)

            for (i in 0 until CHUNK_SAMPLES) {
                val frame = signal.advance(dtSec, fromAudioThread = true)
                if (frame.bumpTriggered) {
                    burstPhase = 0.0
                    burstAgeSec = 0f
                    burstAmp = frame.bumpStrength
                    burstLenSec = frame.burstLengthSec
                    val pitchJitter = 1f + tex.randomness * 0.14f * (rnd.nextFloat() * 2f - 1f)
                    burstPitchHz = (frame.pitchHz * pitchJitter).coerceIn(300f, 1200f)
                } else {
                    burstAgeSec += dtSec
                }

                // Short decaying sine burst (sharp ≈ 4 ms click, soft ≈ 15 ms pulse).
                val tau = max(0.0012f, burstLenSec * 0.42f)
                val attack = min(1f, burstAgeSec / 0.0003f)
                val env = burstAmp * attack * exp((-burstAgeSec / tau).toDouble()).toFloat()
                burstPhase += 2.0 * PI * burstPitchHz * dtSec
                if (burstPhase > 2.0 * PI) burstPhase -= 2.0 * PI
                val tone = sin(burstPhase).toFloat() * env

                // Filtered noise:
                // - Low-pass rumble/fuzz scaled by randomness (Wool fuzzy, Denim gritty).
                // - Gentle airy hiss for soft high-pitch fabrics (Silk soft hiss).
                val white = rnd.nextFloat() * 2f - 1f
                val lpCutoff = (0.04f + tex.pitch * 0.25f).coerceIn(0.03f, 0.35f)
                lpNoise += lpCutoff * (white - lpNoise)
                hpNoise = 0.85f * (hpNoise + white - prevWhite)
                prevWhite = white

                val fuzzLevel = tex.randomness * tex.intensity * speedGain * 0.55f
                val hissLevel = tex.pitch * (1f - tex.sharpness) * tex.intensity * speedGain * 0.45f
                val noiseSample = lpNoise * fuzzLevel + hpNoise * hissLevel

                // Corduroy stays crisp and prominent; Silk stays delicate and quiet.
                val mix = (tone * 0.85f + noiseSample) * 0.9f
                val clamped = mix.coerceIn(-1f, 1f)
                buffer[i] = (clamped * Short.MAX_VALUE).toInt().toShort()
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
        // ~20 ms buffer at 44100 Hz for fast response to speed changes.
        const val CHUNK_SAMPLES = SAMPLE_RATE / 50
    }
}
