package com.noema.hapticlab

/**
 * A texture signature. Every value is 0..1 except spacingMm.
 * These are hand-tuned starting points: adjust them after blind tests.
 */
data class Texture(
    val name: String,
    val pitch: Float,      // 0 = low rumble, 1 = high fine fizz
    val intensity: Float,  // overall strength
    val randomness: Float, // 0 = even and regular, 1 = gritty and irregular
    val spacingMm: Float,  // distance between bumps (weave or ridge spacing)
    val sharpness: Float,  // 0 = soft rounded pulses, 1 = sharp clicks
)

val TEXTURES = listOf(
    Texture("Silk", pitch = 0.90f, intensity = 0.15f, randomness = 0.10f, spacingMm = 0.4f, sharpness = 0.20f),
    Texture("Cotton", pitch = 0.60f, intensity = 0.35f, randomness = 0.30f, spacingMm = 0.8f, sharpness = 0.40f),
    Texture("Denim", pitch = 0.45f, intensity = 0.70f, randomness = 0.50f, spacingMm = 1.2f, sharpness = 0.60f),
    Texture("Corduroy", pitch = 0.35f, intensity = 0.85f, randomness = 0.10f, spacingMm = 3.0f, sharpness = 0.90f),
    Texture("Wool", pitch = 0.20f, intensity = 0.65f, randomness = 0.85f, spacingMm = 1.8f, sharpness = 0.30f),
    Texture("Linen", pitch = 0.50f, intensity = 0.50f, randomness = 0.70f, spacingMm = 1.5f, sharpness = 0.50f),
)
