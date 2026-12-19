package com.noema.hapticlab.wardrobe

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val PREFS_NAME = "wardrobe_prefs"
private const val KEY_SERVER_URL = "server_url"

sealed interface HealthUiState {
    data object Idle : HealthUiState
    data object Testing : HealthUiState
    data class Connected(val message: String) : HealthUiState
    data class Error(val message: String) : HealthUiState
}

sealed interface TryOnUiState {
    data object Idle : TryOnUiState
    data class Generating(val elapsedSeconds: Int) : TryOnUiState
    data class Success(
        val bitmap: Bitmap,
        val detectedType: String?,
        val seconds: Double?,
        val warning: String?,
        val note: String,
    ) : TryOnUiState
    data object SafetyBlocked : TryOnUiState
    data class ServerError(
        val message: String,
        val highlightGarmentType: Boolean,
    ) : TryOnUiState
    data class NetworkError(val message: String) : TryOnUiState
}

@Immutable
data class WardrobeUiState(
    val serverUrl: String = DEFAULT_SERVER_URL,
    val healthState: HealthUiState = HealthUiState.Idle,
    val personUri: Uri? = null,
    val personPreview: Bitmap? = null,
    val garmentUri: Uri? = null,
    val garmentPreview: Bitmap? = null,
    val garmentType: GarmentType = GarmentType.AUTO,
    val quality: TryOnQuality = TryOnQuality.FAST,
    val highlightGarmentType: Boolean = false,
    val tryOnState: TryOnUiState = TryOnUiState.Idle,
    val statusMessage: String? = null,
) {
    val isGenerating: Boolean get() = tryOnState is TryOnUiState.Generating
    val canTryOn: Boolean get() = personUri != null && garmentUri != null && !isGenerating
}

class WardrobeViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val api = WardrobeApi()

    private val _uiState = MutableStateFlow(
        WardrobeUiState(
            serverUrl = prefs.getString(KEY_SERVER_URL, DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL,
        )
    )
    val uiState: StateFlow<WardrobeUiState> = _uiState.asStateFlow()

    private var tryOnJob: Job? = null
    private var timerJob: Job? = null
    private var healthJob: Job? = null
    private var activePersonUploadFile: File? = null
    private var activeGarmentUploadFile: File? = null
    private var pendingCameraFile: File? = null
    private var savedPersonCameraFile: File? = null

    fun prepareCameraCapture(): Uri {
        // Remove any abandoned previous pending camera file.
        WardrobeImageUtils.deleteTempFile(pendingCameraFile)
        val (file, uri) = WardrobeImageUtils.createCameraOutput(getApplication())
        pendingCameraFile = file
        return uri
    }

    fun onCameraCaptureResult(success: Boolean, uri: Uri?) {
        if (!success || uri == null) {
            WardrobeImageUtils.deleteTempFile(pendingCameraFile)
            pendingCameraFile = null
            return
        }
        val oldCamera = savedPersonCameraFile
        savedPersonCameraFile = pendingCameraFile
        pendingCameraFile = null
        if (oldCamera != null && oldCamera != savedPersonCameraFile) {
            WardrobeImageUtils.deleteTempFile(oldCamera)
        }
        setPersonPhoto(uri, isFromCamera = true)
    }

    fun setPersonPhoto(uri: Uri, isFromCamera: Boolean = false) {
        if (!isFromCamera && savedPersonCameraFile != null) {
            WardrobeImageUtils.deleteTempFile(savedPersonCameraFile)
            savedPersonCameraFile = null
        }
        _uiState.update {
            it.copy(
                personUri = uri,
                tryOnState = if (it.tryOnState is TryOnUiState.Generating) it.tryOnState else TryOnUiState.Idle,
                highlightGarmentType = false,
                statusMessage = null,
            )
        }
        viewModelScope.launch {
            val preview = withContext(Dispatchers.IO) {
                WardrobeImageUtils.decodeOrientedBitmap(getApplication(), uri, maxSidePx = 1024)
            }
            _uiState.update { state ->
                if (state.personUri == uri) state.copy(personPreview = preview) else state
            }
        }
    }

    fun setGarmentPhoto(uri: Uri) {
        _uiState.update {
            it.copy(
                garmentUri = uri,
                tryOnState = if (it.tryOnState is TryOnUiState.Generating) it.tryOnState else TryOnUiState.Idle,
                highlightGarmentType = false,
                statusMessage = null,
            )
        }
        viewModelScope.launch {
            val preview = withContext(Dispatchers.IO) {
                WardrobeImageUtils.decodeOrientedBitmap(getApplication(), uri, maxSidePx = 1024)
            }
            _uiState.update { state ->
                if (state.garmentUri == uri) state.copy(garmentPreview = preview) else state
            }
        }
    }

    fun setGarmentType(type: GarmentType) {
        _uiState.update { it.copy(garmentType = type, highlightGarmentType = false) }
    }

    fun setQuality(quality: TryOnQuality) {
        _uiState.update { it.copy(quality = quality) }
    }

    fun saveServerUrl(rawUrl: String) {
        val normalized = api.normalizeBaseUrl(rawUrl).ifBlank { DEFAULT_SERVER_URL }
        prefs.edit().putString(KEY_SERVER_URL, normalized).apply()
        _uiState.update { it.copy(serverUrl = normalized) }
    }

    fun clearHealthState() {
        _uiState.update { it.copy(healthState = HealthUiState.Idle) }
    }

    fun testConnection(rawUrl: String) {
        val normalized = api.normalizeBaseUrl(rawUrl).ifBlank { DEFAULT_SERVER_URL }
        saveServerUrl(normalized)
        healthJob?.cancel()
        _uiState.update { it.copy(healthState = HealthUiState.Testing) }
        healthJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                api.checkHealth(normalized)
            }
            _uiState.update { state ->
                state.copy(
                    healthState = when (result) {
                        is HealthResult.Ok -> {
                            val gpuLabel = result.gpu.ifBlank { "ready" }
                            val suffix = when {
                                result.status.equals("loading", ignoreCase = true) -> " - loading model"
                                result.busy -> " - busy"
                                else -> ""
                            }
                            HealthUiState.Connected("Connected ($gpuLabel)$suffix")
                        }
                        is HealthResult.Error -> HealthUiState.Error(result.message)
                    }
                )
            }
        }
    }

    fun tryItOn() {
        val snapshot = _uiState.value
        val personUri = snapshot.personUri ?: return
        val garmentUri = snapshot.garmentUri ?: return
        if (snapshot.isGenerating) return

        cancelTryOn()
        _uiState.update {
            it.copy(
                tryOnState = TryOnUiState.Generating(elapsedSeconds = 0),
                highlightGarmentType = false,
                statusMessage = null,
            )
        }

        // Live elapsed-seconds counter.
        timerJob = viewModelScope.launch {
            val startMs = System.currentTimeMillis()
            while (true) {
                delay(500L)
                val elapsed = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
                _uiState.update { state ->
                    if (state.tryOnState is TryOnUiState.Generating) {
                        state.copy(tryOnState = TryOnUiState.Generating(elapsed))
                    } else {
                        state
                    }
                }
            }
        }

        tryOnJob = viewModelScope.launch {
            val app = getApplication<Application>()
            try {
                val (personFile, garmentFile) = withContext(Dispatchers.IO) {
                    val p = WardrobeImageUtils.prepareUploadJpeg(app, personUri, "person")
                    val g = WardrobeImageUtils.prepareUploadJpeg(app, garmentUri, "garment")
                    p to g
                }
                activePersonUploadFile = personFile
                activeGarmentUploadFile = garmentFile

                if (personFile == null || garmentFile == null) {
                    _uiState.update {
                        it.copy(
                            tryOnState = TryOnUiState.ServerError(
                                message = "Could not read one of the selected photos. Please pick another image.",
                                highlightGarmentType = false,
                            )
                        )
                    }
                    return@launch
                }

                val response = withContext(Dispatchers.IO) {
                    api.submitTryOn(
                        baseUrl = snapshot.serverUrl,
                        personFile = personFile,
                        garmentFile = garmentFile,
                        garmentType = snapshot.garmentType,
                        quality = snapshot.quality,
                    )
                }

                _uiState.update { state ->
                    when (response) {
                        is TryOnResult.Success -> state.copy(
                            tryOnState = TryOnUiState.Success(
                                bitmap = response.bitmap,
                                detectedType = response.detectedType,
                                seconds = response.seconds,
                                warning = response.warning,
                                note = response.note,
                            ),
                            highlightGarmentType = false,
                        )
                        is TryOnResult.SafetyBlocked -> state.copy(
                            tryOnState = TryOnUiState.SafetyBlocked,
                            highlightGarmentType = false,
                        )
                        is TryOnResult.ServerError -> state.copy(
                            tryOnState = TryOnUiState.ServerError(
                                message = response.message,
                                highlightGarmentType = response.highlightGarmentType,
                            ),
                            highlightGarmentType = response.highlightGarmentType,
                        )
                        is TryOnResult.NetworkError -> state.copy(
                            tryOnState = TryOnUiState.NetworkError(response.message),
                            highlightGarmentType = false,
                        )
                    }
                }
            } finally {
                timerJob?.cancel()
                timerJob = null
                cleanupUploadFiles()
            }
        }
    }

    fun cancelTryOn() {
        tryOnJob?.cancel()
        tryOnJob = null
        timerJob?.cancel()
        timerJob = null
        cleanupUploadFiles()
        _uiState.update { state ->
            if (state.tryOnState is TryOnUiState.Generating) {
                state.copy(tryOnState = TryOnUiState.Idle)
            } else {
                state
            }
        }
    }

    /** Resets the garment photo and result while keeping the user's photo. */
    fun tryAnother() {
        cancelTryOn()
        _uiState.update {
            it.copy(
                garmentUri = null,
                garmentPreview = null,
                highlightGarmentType = false,
                tryOnState = TryOnUiState.Idle,
                statusMessage = null,
            )
        }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(statusMessage = message) }
    }

    fun clearMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun saveResultToGallery(bitmap: Bitmap) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                WardrobeImageUtils.saveToGallery(getApplication(), bitmap)
            }
            result.onSuccess {
                showMessage("Saved to gallery (Pictures/Wardrobe).")
            }.onFailure {
                showMessage("Could not save image to gallery.")
            }
        }
    }

    /** Cancels in-flight requests and clears temporary cache when leaving Wardrobe. */
    fun onLeaveScreen() {
        cancelTryOn()
        healthJob?.cancel()
        healthJob = null
        pendingCameraFile = null
        savedPersonCameraFile = null
        WardrobeImageUtils.clearTempCache(getApplication())
        _uiState.update {
            it.copy(
                personUri = null,
                personPreview = null,
                garmentUri = null,
                garmentPreview = null,
                highlightGarmentType = false,
                tryOnState = TryOnUiState.Idle,
                statusMessage = null,
            )
        }
    }

    private fun cleanupUploadFiles() {
        WardrobeImageUtils.deleteTempFile(activePersonUploadFile)
        WardrobeImageUtils.deleteTempFile(activeGarmentUploadFile)
        activePersonUploadFile = null
        activeGarmentUploadFile = null
    }

    override fun onCleared() {
        cancelTryOn()
        healthJob?.cancel()
        WardrobeImageUtils.clearTempCache(getApplication())
        super.onCleared()
    }
}
