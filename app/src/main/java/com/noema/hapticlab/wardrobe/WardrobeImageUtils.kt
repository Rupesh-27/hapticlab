package com.noema.hapticlab.wardrobe

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

private const val MAX_UPLOAD_SIDE_PX = 1600
private const val JPEG_QUALITY = 90
private const val MAX_UPLOAD_BYTES = 15L * 1024L * 1024L
private const val CACHE_SUBDIR = "wardrobe"

/**
 * Temporary cache, EXIF-aware preprocessing, gallery saving, and sharing utilities for Wardrobe.
 * All temporary files live strictly inside `cacheDir/wardrobe/` and are cleared on leave.
 */
object WardrobeImageUtils {

    fun cacheDir(context: Context): File =
        File(context.cacheDir, CACHE_SUBDIR).apply { mkdirs() }

    /** Creates a temporary FileProvider URI for `ActivityResultContracts.TakePicture`. */
    fun createCameraOutput(context: Context): Pair<File, Uri> {
        val file = File(cacheDir(context), "camera_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        return file to uri
    }

    /** Deletes all temporary files in `cacheDir/wardrobe/`. */
    fun clearTempCache(context: Context) {
        val dir = File(context.cacheDir, CACHE_SUBDIR)
        if (!dir.exists()) return
        dir.listFiles()?.forEach { file ->
            try {
                file.delete()
            } catch (_: Exception) {
            }
        }
    }

    /** Safely deletes a single temporary file. */
    fun deleteTempFile(file: File?) {
        if (file == null) return
        try {
            if (file.exists()) file.delete()
        } catch (_: Exception) {
        }
    }

    /**
     * Decodes a user-selected URI upright (EXIF orientation applied) and scales it down
     * so its longest side is at most [maxSidePx] pixels.
     */
    fun decodeOrientedBitmap(context: Context, uri: Uri, maxSidePx: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sampleSize = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sampleSize * 2) >= maxSidePx) {
                sampleSize *= 2
            }

            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            } ?: return null

            val orientation = context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL

            val upright = applyExifRotation(decoded, orientation)
            val longest = max(upright.width, upright.height)
            if (longest > maxSidePx) {
                val scale = maxSidePx.toFloat() / longest.toFloat()
                val newW = (upright.width * scale).roundToInt().coerceAtLeast(1)
                val newH = (upright.height * scale).roundToInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(upright, newW, newH, true)
                if (scaled !== upright) upright.recycle()
                scaled
            } else {
                upright
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Prepares a JPEG file for upload per the exact API spec:
     * - EXIF rotation applied
     * - Longest side scaled to at most 1600 px
     * - Compressed to JPEG quality 90 (max 15 MB per file)
     */
    fun prepareUploadJpeg(context: Context, uri: Uri, prefix: String): File? {
        val bitmap = decodeOrientedBitmap(context, uri, MAX_UPLOAD_SIDE_PX) ?: return null
        return try {
            val outFile = File(cacheDir(context), "${prefix}_${System.currentTimeMillis()}.jpg")
            var quality = JPEG_QUALITY
            val stream = ByteArrayOutputStream()
            while (quality >= 50) {
                stream.reset()
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)
                if (stream.size().toLong() <= MAX_UPLOAD_BYTES) break
                quality -= 10
            }
            if (stream.size().toLong() > MAX_UPLOAD_BYTES) return null

            FileOutputStream(outFile).use { fos ->
                stream.writeTo(fos)
            }
            outFile
        } catch (_: Throwable) {
            null
        } finally {
            bitmap.recycle()
        }
    }

    /** Saves a generated try-on preview PNG to the device gallery via MediaStore. */
    fun saveToGallery(context: Context, bitmap: Bitmap): Result<Uri> {
        return try {
            val filename = "wardrobe_preview_${System.currentTimeMillis()}.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/Wardrobe",
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }

            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return Result.failure(IllegalStateException("Could not create gallery entry."))

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                        throw IllegalStateException("Could not write image.")
                    }
                } ?: throw IllegalStateException("Could not open gallery output stream.")

                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                Result.success(uri)
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                Result.failure(t)
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /** Writes a temporary share PNG into cache and launches the system share sheet. */
    fun createShareIntent(context: Context, bitmap: Bitmap): Intent? {
        return try {
            val shareFile = File(cacheDir(context), "share_${System.currentTimeMillis()}.png")
            FileOutputStream(shareFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                shareFile,
            )
            Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun applyExifRotation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }
}
