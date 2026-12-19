package com.noema.hapticlab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** A single calibrated class probability from the fabric classifier. */
data class FabricPrediction(
    val label: String,
    val displayName: String,
    val confidence: Float,
)

/** Full result returned by [FabricClassifier.classify]. */
data class ClassificationResult(
    val top1: FabricPrediction,
    val top3: List<FabricPrediction>,
    val isConfident: Boolean,
    val fallbackReason: String? = null,
    val warningNote: String? = null,
)

/**
 * Offline TFLite fabric classifier matching `ml/fabric_model_meta.json`:
 * - Model: `fabric_small_224_fp16.tflite` (MobileNetV3Large, FP16, CPU)
 * - Input: RGB, raw pixels 0..255, shorter side resized to 224 then center-cropped to 224x224,
 *          float32 NHWC tensor `[1, 224, 224, 3]`
 * - Output: class probabilities in `labels.txt` order, calibrated with temperature T = 1.0106
 *           using `p_i' = p_i^(1/T) / sum_j p_j^(1/T)`
 * - Fallback: confidence < 0.50 or untrained class (`corduroy`)
 */
class FabricClassifier(context: Context) {

    private val appContext = context.applicationContext
    private val lock = Any()
    private var interpreter: Interpreter? = null
    private val labels: List<String> = loadLabels(appContext)
    private var initError: String? = null

    private fun ensureInterpreter(): Interpreter {
        interpreter?.let { return it }
        if (initError != null) throw IllegalStateException(initError)
        return try {
            val modelBuffer = loadModelFile(appContext, MODEL_FILE)
            val options = Interpreter.Options().apply {
                setNumThreads(4)
            }
            Interpreter(modelBuffer, options).also { created ->
                interpreter = created
            }
        } catch (t: Throwable) {
            initError = t.message ?: "Failed to load ML model"
            throw IllegalStateException(initError, t)
        }
    }

    /**
     * Classifies [bitmap] (already EXIF-oriented if loaded from a photo URI).
     * Call from a background thread (e.g. `Dispatchers.IO`).
     */
    fun classify(bitmap: Bitmap): ClassificationResult {
        return synchronized(lock) {
            val tflite = ensureInterpreter()
            val inputTensor = tflite.getInputTensor(0)
            val outputTensor = tflite.getOutputTensor(0)

            val inputShape = inputTensor.shape()
            val expectedSize = if (inputShape.size == 4) inputShape[1] else INPUT_SIZE
            val cropSize = if (expectedSize > 0) expectedSize else INPUT_SIZE

            val preprocessed = resizeShorterSideAndCenterCrop(bitmap, cropSize)
            val inputBuffer = bitmapToInputBuffer(preprocessed, cropSize, inputTensor.dataType())
            if (preprocessed !== bitmap) {
                preprocessed.recycle()
            }

            val outputCount = outputTensor.shape().lastOrNull() ?: labels.size
            val rawProbs = FloatArray(outputCount)

            when (outputTensor.dataType()) {
                DataType.FLOAT32 -> {
                    val outputArray = arrayOf(rawProbs)
                    tflite.run(inputBuffer, outputArray)
                }
                DataType.UINT8 -> {
                    val quant = outputTensor.quantizationParams()
                    val uint8Out = arrayOf(ByteArray(outputCount))
                    tflite.run(inputBuffer, uint8Out)
                    for (i in 0 until outputCount) {
                        val q = uint8Out[0][i].toInt() and 0xFF
                        rawProbs[i] = (q - quant.zeroPoint) * quant.scale
                    }
                }
                else -> {
                    throw IllegalStateException("Unsupported output type: ${outputTensor.dataType()}")
                }
            }

            val calibrated = applyTemperatureScaling(rawProbs, TEMPERATURE)
            val predictions = calibrated.indices.map { idx ->
                val rawLabel = labels.getOrElse(idx) { "class_$idx" }
                FabricPrediction(
                    label = rawLabel,
                    displayName = formatFabricLabel(rawLabel),
                    confidence = calibrated[idx].coerceIn(0f, 1f),
                )
            }.sortedByDescending { it.confidence }

            val top1 = predictions.first()
            val top3 = predictions.take(3)
            val pct = (top1.confidence * 100f).roundToInt()

            when {
                top1.label == UNTRAINED_CLASS -> ClassificationResult(
                    top1 = top1,
                    top3 = top3,
                    isConfident = false,
                    fallbackReason = "Model hasn't learned corduroy yet — pick a fabric below",
                )
                top1.confidence < LOW_CONFIDENCE_THRESHOLD -> ClassificationResult(
                    top1 = top1,
                    top3 = top3,
                    isConfident = false,
                    fallbackReason = "Low confidence ($pct%) — pick the closest match below",
                )
                top1.label == UNTESTED_CLASS -> ClassificationResult(
                    top1 = top1,
                    top3 = top3,
                    isConfident = true,
                    warningNote = "untested class",
                )
                else -> ClassificationResult(
                    top1 = top1,
                    top3 = top3,
                    isConfident = true,
                )
            }
        }
    }

    fun close() {
        synchronized(lock) {
            try {
                interpreter?.close()
            } catch (_: Throwable) {
            }
            interpreter = null
        }
    }

    private fun loadModelFile(context: Context, assetName: String): MappedByteBuffer {
        context.assets.openFd(assetName).use { fd ->
            FileInputStream(fd.fileDescriptor).use { inputStream ->
                val channel = inputStream.channel
                return channel.map(
                    FileChannel.MapMode.READ_ONLY,
                    fd.startOffset,
                    fd.declaredLength,
                )
            }
        }
    }

    private fun loadLabels(context: Context): List<String> {
        return try {
            context.assets.open(LABELS_FILE).bufferedReader().useLines { lines ->
                lines.map { it.trim() }.filter { it.isNotEmpty() }.toList()
            }.ifEmpty { DEFAULT_LABELS }
        } catch (_: Throwable) {
            DEFAULT_LABELS
        }
    }

    /**
     * Exact spec from `fabric_model_meta.json`:
     * Resize the shorter side to [targetSize] (preserving aspect ratio), then center crop to [targetSize] x [targetSize].
     */
    private fun resizeShorterSideAndCenterCrop(src: Bitmap, targetSize: Int): Bitmap {
        val w = src.width.coerceAtLeast(1)
        val h = src.height.coerceAtLeast(1)
        val shorter = min(w, h)
        val scale = targetSize.toFloat() / shorter.toFloat()

        val scaledW = (w * scale).roundToInt().coerceAtLeast(targetSize)
        val scaledH = (h * scale).roundToInt().coerceAtLeast(targetSize)
        val scaled = Bitmap.createScaledBitmap(src, scaledW, scaledH, true)

        val cropX = ((scaled.width - targetSize) / 2).coerceAtLeast(0)
        val cropY = ((scaled.height - targetSize) / 2).coerceAtLeast(0)
        val cropped = Bitmap.createBitmap(scaled, cropX, cropY, targetSize, targetSize)

        if (scaled !== src && scaled !== cropped) {
            scaled.recycle()
        }
        return cropped
    }

    /**
     * Packs RGB pixels with raw values 0..255 (NO 0..1 or -1..1 normalization).
     * Uses float32 for fp16 models and uint8 if an int8 model is ever dropped in.
     */
    private fun bitmapToInputBuffer(
        bitmap: Bitmap,
        size: Int,
        dataType: DataType,
    ): ByteBuffer {
        val pixels = IntArray(size * size)
        bitmap.getPixels(pixels, 0, size, 0, 0, size, size)

        return if (dataType == DataType.UINT8) {
            val buffer = ByteBuffer.allocateDirect(size * size * 3).order(ByteOrder.nativeOrder())
            for (pixel in pixels) {
                buffer.put(((pixel shr 16) and 0xFF).toByte()) // R
                buffer.put(((pixel shr 8) and 0xFF).toByte())  // G
                buffer.put((pixel and 0xFF).toByte())          // B
            }
            buffer.rewind()
            buffer
        } else {
            val buffer = ByteBuffer.allocateDirect(size * size * 3 * 4).order(ByteOrder.nativeOrder())
            for (pixel in pixels) {
                buffer.putFloat(((pixel shr 16) and 0xFF).toFloat()) // R (0..255)
                buffer.putFloat(((pixel shr 8) and 0xFF).toFloat())  // G (0..255)
                buffer.putFloat((pixel and 0xFF).toFloat())          // B (0..255)
            }
            buffer.rewind()
            buffer
        }
    }

    /** Exact formula: p_i' = p_i^(1/T) / sum_j p_j^(1/T). */
    private fun applyTemperatureScaling(probs: FloatArray, temperature: Double): FloatArray {
        val invT = 1.0 / temperature
        val scaled = DoubleArray(probs.size) { i ->
            val p = probs[i].toDouble().coerceAtLeast(1e-12)
            p.pow(invT)
        }
        val sum = scaled.sum().coerceAtLeast(1e-12)
        return FloatArray(probs.size) { i -> (scaled[i] / sum).toFloat() }
    }

    companion object {
        const val MODEL_FILE = "fabric_small_224_fp16.tflite"
        const val LABELS_FILE = "labels.txt"
        const val INPUT_SIZE = 224
        const val TEMPERATURE = 1.0106
        const val LOW_CONFIDENCE_THRESHOLD = 0.5f

        private const val UNTRAINED_CLASS = "corduroy"
        private const val UNTESTED_CLASS = "linen"

        private val DEFAULT_LABELS = listOf(
            "cotton",
            "cotton_blend",
            "denim",
            "polyester",
            "silk",
            "viscose",
            "wool",
            "linen",
            "corduroy",
        )

        fun formatFabricLabel(raw: String): String = when (raw.lowercase()) {
            "cotton" -> "Cotton"
            "cotton_blend" -> "Cotton Blend"
            "denim" -> "Denim"
            "polyester" -> "Polyester"
            "silk" -> "Silk"
            "viscose" -> "Viscose"
            "wool" -> "Wool"
            "linen" -> "Linen"
            "corduroy" -> "Corduroy"
            else -> raw.replace('_', ' ').replaceFirstChar { it.uppercase() }
        }

        /** Rotates a decoded bitmap according to EXIF orientation so camera photos are upright. */
        fun applyExifRotation(bitmap: Bitmap, orientation: Int): Bitmap {
            val matrix = Matrix()
            when (orientation) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
                android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
                else -> return bitmap
            }
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) bitmap.recycle()
            return rotated
        }
    }
}
