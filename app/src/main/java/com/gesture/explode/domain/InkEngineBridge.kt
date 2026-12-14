package com.gesture.explode.domain

import kotlinx.coroutines.flow.StateFlow

enum class InkEngineMode(val prefValue: String) {
    BUILTIN_DUAL("builtin_dual"),
    MLKIT_ENHANCED("mlkit_enhanced");

    companion object {
        fun fromPref(value: String?): InkEngineMode =
            entries.firstOrNull { it.prefValue == value } ?: BUILTIN_DUAL
    }
}

enum class MlKitModelState {
    UNSUPPORTED,
    NOT_DOWNLOADED,
    DOWNLOADING,
    READY_OFFLINE,
    ERROR
}

interface OptionalMlKitBridge {
    val isSupported: Boolean
    val state: StateFlow<MlKitModelState>
    val errorMessage: StateFlow<String?>

    /** Checks local storage only — zero network traffic. */
    suspend fun checkLocalModelStatus()

    /** Triggered strictly by explicit user click in Settings; never runs once READY_OFFLINE. */
    fun downloadModelOnce(onSuccess: () -> Unit = {})

    /** Deletes locally cached model files and reverts state to NOT_DOWNLOADED. */
    fun deleteDownloadedModel()

    /** Runs local offline ML Kit recognition filtered strictly to single-character 0-9 / a-z. */
    suspend fun recognizeAlphanumeric(strokes: List<List<StrokePoint>>, maxCandidates: Int = 10): List<String>

    fun close()
}
