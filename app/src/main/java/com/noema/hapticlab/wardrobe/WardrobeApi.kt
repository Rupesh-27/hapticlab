package com.noema.hapticlab.wardrobe

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

const val DEFAULT_SERVER_URL = "http://192.168.31.72:8000"
const val TRYON_SIZE = "768x576"
const val NETWORK_ERROR_MESSAGE =
    "Cannot reach the try-on server. Check the server address and that your phone is on the same Wi-Fi."

enum class GarmentType(val apiValue: String, val label: String) {
    AUTO("auto", "Auto"),
    UPPER("upper", "Top"),
    LOWER("lower", "Bottom"),
    OVERALL("overall", "Dress"),
}

enum class TryOnQuality(val steps: Int, val label: String) {
    FAST(20, "Fast"),
    BETTER(30, "Better"),
}

sealed interface HealthResult {
    data class Ok(val status: String, val busy: Boolean, val gpu: String) : HealthResult
    data class Error(val message: String) : HealthResult
}

sealed interface TryOnResult {
    data class Success(
        val bitmap: Bitmap,
        val detectedType: String?,
        val seconds: Double?,
        val warning: String?,
        val note: String,
    ) : TryOnResult

    data object SafetyBlocked : TryOnResult

    data class ServerError(
        val httpCode: Int,
        val errorCode: String?,
        val message: String,
        val highlightGarmentType: Boolean = false,
    ) : TryOnResult

    data class NetworkError(val message: String) : TryOnResult
}

/**
 * HTTP client for the local-network try-on server.
 * Timeouts match the server contract: connect 10 s, write 60 s, read 240 s.
 * Never logs image bytes or base64 strings.
 */
class WardrobeApi {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(240, TimeUnit.SECONDS)
        .callTimeout(310, TimeUnit.SECONDS)
        .build()

    fun normalizeBaseUrl(raw: String): String =
        raw.trim().trimEnd('/')

    suspend fun checkHealth(baseUrl: String): HealthResult {
        val url = "${normalizeBaseUrl(baseUrl)}/health"
        val request = try {
            Request.Builder().url(url).get().build()
        } catch (_: IllegalArgumentException) {
            return HealthResult.Error("Enter a valid server address (e.g. $DEFAULT_SERVER_URL).")
        }

        return try {
            val (code, body) = executeCancellable(request)
            if (code in 200..299) {
                val json = JSONObject(body.ifBlank { "{}" })
                val status = json.optString("status", "ok")
                val busy = json.optBoolean("busy", false)
                val gpu = json.optString("gpu", "").trim()
                HealthResult.Ok(status = status, busy = busy, gpu = gpu)
            } else {
                val msg = extractErrorMessage(body) ?: "Server returned HTTP $code."
                HealthResult.Error(msg)
            }
        } catch (_: IOException) {
            HealthResult.Error(NETWORK_ERROR_MESSAGE)
        } catch (_: Exception) {
            HealthResult.Error(NETWORK_ERROR_MESSAGE)
        }
    }

    suspend fun submitTryOn(
        baseUrl: String,
        personFile: File,
        garmentFile: File,
        garmentType: GarmentType,
        quality: TryOnQuality,
    ): TryOnResult {
        val url = "${normalizeBaseUrl(baseUrl)}/tryon"
        val jpegMediaType = "image/jpeg".toMediaType()

        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "person",
                "person.jpg",
                personFile.asRequestBody(jpegMediaType),
            )
            .addFormDataPart(
                "garment",
                "garment.jpg",
                garmentFile.asRequestBody(jpegMediaType),
            )
            .addFormDataPart("garment_type", garmentType.apiValue)
            .addFormDataPart("steps", quality.steps.toString())
            .addFormDataPart("size", TRYON_SIZE)
            .build()

        val request = try {
            Request.Builder().url(url).post(body).build()
        } catch (_: IllegalArgumentException) {
            return TryOnResult.ServerError(
                httpCode = 0,
                errorCode = "bad_url",
                message = "Enter a valid server address (e.g. $DEFAULT_SERVER_URL).",
            )
        }

        return try {
            val (code, responseBody) = executeCancellable(request)
            when (code) {
                200 -> parseSuccessResponse(responseBody)
                422 -> {
                    val json = safeJson(responseBody)
                    val errCode = json?.optString("error_code")?.takeIf { it.isNotBlank() }
                    val message = json?.optString("message")?.takeIf { it.isNotBlank() }
                        ?: "Please check your photos and try again."
                    TryOnResult.ServerError(
                        httpCode = 422,
                        errorCode = errCode,
                        message = message,
                        highlightGarmentType = shouldHighlightGarmentType(message),
                    )
                }
                400 -> {
                    val json = safeJson(responseBody)
                    val errCode = json?.optString("error_code")?.takeIf { it.isNotBlank() }
                    val message = json?.optString("message")?.takeIf { it.isNotBlank() }
                        ?: "Invalid request. Check your photos and options."
                    TryOnResult.ServerError(
                        httpCode = 400,
                        errorCode = errCode,
                        message = message,
                        highlightGarmentType = errCode == "bad_garment_type",
                    )
                }
                else -> {
                    val message = extractErrorMessage(responseBody)
                        ?: "Server error (HTTP $code). Please try again."
                    TryOnResult.ServerError(
                        httpCode = code,
                        errorCode = null,
                        message = message,
                    )
                }
            }
        } catch (_: IOException) {
            TryOnResult.NetworkError(NETWORK_ERROR_MESSAGE)
        } catch (_: Exception) {
            TryOnResult.NetworkError(NETWORK_ERROR_MESSAGE)
        }
    }

    private fun parseSuccessResponse(rawBody: String): TryOnResult {
        val json = safeJson(rawBody)
            ?: return TryOnResult.ServerError(
                httpCode = 200,
                errorCode = "bad_response",
                message = "Could not read server response.",
            )

        val blocked = json.optBoolean("blocked", false)
        val base64 = if (json.isNull("result_png_base64")) "" else json.optString("result_png_base64", "")
        if (blocked || base64.isBlank()) {
            return if (blocked) {
                TryOnResult.SafetyBlocked
            } else {
                val msg = json.optString("message").takeIf { it.isNotBlank() }
                    ?: "Server did not return a preview image."
                TryOnResult.ServerError(httpCode = 200, errorCode = "empty_result", message = msg)
            }
        }

        val bitmap = try {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) {
            null
        } ?: return TryOnResult.ServerError(
            httpCode = 200,
            errorCode = "decode_error",
            message = "Could not decode the preview image.",
        )

        val detectedType = if (json.isNull("detected_type")) null else json.optString("detected_type").takeIf { it.isNotBlank() }
        val seconds = if (json.has("seconds") && !json.isNull("seconds")) json.optDouble("seconds") else null
        val warning = if (json.isNull("warning")) null else json.optString("warning").takeIf { it.isNotBlank() }
        val note = if (json.isNull("note")) {
            DEFAULT_AI_NOTE
        } else {
            json.optString("note").takeIf { it.isNotBlank() } ?: DEFAULT_AI_NOTE
        }

        return TryOnResult.Success(
            bitmap = bitmap,
            detectedType = detectedType,
            seconds = seconds,
            warning = warning,
            note = note,
        )
    }

    private suspend fun executeCancellable(request: Request): Pair<Int, String> =
        suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation {
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWith(Result.failure(e))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        val bodyText = try {
                            res.body?.string().orEmpty()
                        } catch (e: IOException) {
                            if (cont.isActive) cont.resumeWith(Result.failure(e))
                            return
                        }
                        if (cont.isActive) {
                            cont.resume(res.code to bodyText)
                        }
                    }
                }
            })
        }

    private fun safeJson(raw: String): JSONObject? = try {
        JSONObject(raw)
    } catch (_: Exception) {
        null
    }

    private fun extractErrorMessage(raw: String): String? =
        safeJson(raw)?.optString("message")?.takeIf { it.isNotBlank() }

    private fun shouldHighlightGarmentType(message: String): Boolean {
        val lower = message.lowercase()
        return ("garment" in lower || "type" in lower || "detect" in lower || "classify" in lower) &&
            ("choose" in lower || "select" in lower || "detect" in lower || "not " in lower || "couldn't" in lower || "could not" in lower)
    }

    companion object {
        const val DEFAULT_AI_NOTE = "AI-generated preview. Fit and size are approximate."
    }
}
