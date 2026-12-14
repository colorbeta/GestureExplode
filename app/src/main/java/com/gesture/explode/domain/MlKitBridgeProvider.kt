package com.gesture.explode.domain

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object MlKitBridgeProvider {
    fun create(context: Context): OptionalMlKitBridge = ProMlKitBridge()
}

private class ProMlKitBridge : OptionalMlKitBridge {
    override val isSupported: Boolean = true

    private val _state = MutableStateFlow(MlKitModelState.NOT_DOWNLOADED)
    override val state: StateFlow<MlKitModelState> = _state.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    override val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    @Volatile
    private var cachedModel: DigitalInkRecognitionModel? = null

    private fun resolveModel(): DigitalInkRecognitionModel? {
        cachedModel?.let { return it }
        return try {
            val id = DigitalInkRecognitionModelIdentifier.fromLanguageTag("en-US")
                ?: DigitalInkRecognitionModelIdentifier.fromLanguageTag("en")
            id?.let { DigitalInkRecognitionModel.builder(it).build() }?.also {
                cachedModel = it
            }
        } catch (t: Throwable) {
            _errorMessage.value = t.localizedMessage ?: t.javaClass.simpleName
            null
        }
    }

    @Volatile
    private var recognizer: DigitalInkRecognizer? = null

    private fun getOrCreateRecognizer(): DigitalInkRecognizer? {
        recognizer?.let { return it }
        val m = resolveModel() ?: return null
        return try {
            synchronized(this) {
                recognizer ?: DigitalInkRecognition.getClient(
                    DigitalInkRecognizerOptions.builder(m).build()
                ).also { recognizer = it }
            }
        } catch (t: Throwable) {
            _errorMessage.value = t.localizedMessage ?: t.javaClass.simpleName
            null
        }
    }

    override suspend fun checkLocalModelStatus() {
        try {
            val m = resolveModel()
            if (m == null) {
                _state.value = MlKitModelState.NOT_DOWNLOADED
                return
            }
            val isDownloaded = RemoteModelManager.getInstance().isModelDownloaded(m).awaitTask()
            _state.value = if (isDownloaded) {
                MlKitModelState.READY_OFFLINE
            } else {
                MlKitModelState.NOT_DOWNLOADED
            }
        } catch (_: Throwable) {
            _state.value = MlKitModelState.NOT_DOWNLOADED
        }
    }

    override fun downloadModelOnce(onSuccess: () -> Unit) {
        // Strict network lock: never initiate network calls once READY_OFFLINE or already downloading
        val cur = _state.value
        if (cur == MlKitModelState.READY_OFFLINE || cur == MlKitModelState.DOWNLOADING) {
            if (cur == MlKitModelState.READY_OFFLINE) onSuccess()
            return
        }
        val m = resolveModel()
        if (m == null) {
            _state.value = MlKitModelState.ERROR
            if (_errorMessage.value.isNullOrBlank()) {
                _errorMessage.value = "Model identifier unavailable"
            }
            return
        }

        _state.value = MlKitModelState.DOWNLOADING
        _errorMessage.value = null

        try {
            RemoteModelManager.getInstance()
                .download(m, DownloadConditions.Builder().build())
                .addOnSuccessListener {
                    _state.value = MlKitModelState.READY_OFFLINE
                    _errorMessage.value = null
                    onSuccess()
                }
                .addOnFailureListener { e ->
                    _state.value = MlKitModelState.ERROR
                    _errorMessage.value = e.localizedMessage ?: "Download failed"
                }
        } catch (t: Throwable) {
            _state.value = MlKitModelState.ERROR
            _errorMessage.value = t.localizedMessage ?: "Download failed"
        }
    }

    override fun deleteDownloadedModel() {
        val m = resolveModel() ?: return
        try {
            recognizer?.close()
        } catch (_: Throwable) {
        }
        recognizer = null
        try {
            RemoteModelManager.getInstance()
                .deleteDownloadedModel(m)
                .addOnCompleteListener {
                    _state.value = MlKitModelState.NOT_DOWNLOADED
                    _errorMessage.value = null
                }
        } catch (_: Throwable) {
            _state.value = MlKitModelState.NOT_DOWNLOADED
        }
    }

    override suspend fun recognizeAlphanumeric(
        strokes: List<List<StrokePoint>>,
        maxCandidates: Int
    ): List<String> {
        if (_state.value != MlKitModelState.READY_OFFLINE) return emptyList()
        val nonEmpty = strokes.filter { it.isNotEmpty() }
        if (nonEmpty.isEmpty()) return emptyList()
        val client = getOrCreateRecognizer() ?: return emptyList()

        return try {
            val inkBuilder = Ink.builder()
            var lastT = 0L
            for (st in nonEmpty) {
                val sb = Ink.Stroke.builder()
                for (i in st.indices) {
                    val pt = st[i]
                    val t = if (pt.tMs > 0L) {
                        if (lastT == 0L) pt.tMs else maxOf(lastT + 1L, pt.tMs)
                    } else {
                        lastT + if (i == 0 && lastT > 0L) 80L else 16L
                    }
                    lastT = t
                    sb.addPoint(Ink.Point.create(pt.x, pt.y, t))
                }
                inkBuilder.addStroke(sb.build())
            }

            val result = client.recognize(inkBuilder.build()).awaitTask()
            val seen = LinkedHashSet<String>(maxCandidates)
            for (cand in result.candidates) {
                val text = cand.text.trim()
                if (text.length == 1) {
                    val ch = text[0]
                    if (ch in '0'..'9' || ch in 'a'..'z' || ch in 'A'..'Z') {
                        seen.add(ch.lowercaseChar().toString())
                        if (seen.size >= maxCandidates) break
                    }
                }
            }
            seen.toList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    override fun close() {
        try {
            recognizer?.close()
        } catch (_: Throwable) {
        }
        recognizer = null
    }
}

private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { res ->
        if (cont.isActive) cont.resume(res)
    }
    addOnFailureListener { err ->
        if (cont.isActive) cont.resumeWithException(err)
    }
    addOnCanceledListener {
        cont.cancel()
    }
}
