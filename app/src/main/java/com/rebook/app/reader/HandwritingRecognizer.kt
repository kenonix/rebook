package com.rebook.app.reader

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.Ink
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

data class InkStrokePoint(
    val x: Float,
    val y: Float,
    val t: Long
)

/**
 * On-device Korean / English handwriting recognition backed by Google ML Kit Digital Ink.
 */
object HandwritingRecognizer {

    suspend fun ensureModelDownloaded(languageTag: String = "ko"): Result<Unit> =
        suspendCancellableCoroutine { cont ->
            val identifier = runCatching {
                DigitalInkRecognitionModelIdentifier.fromLanguageTag(languageTag)
            }.getOrNull()
            if (identifier == null) {
                cont.resume(Result.failure(IllegalArgumentException("Unsupported ink language: $languageTag")))
                return@suspendCancellableCoroutine
            }

            val model = DigitalInkRecognitionModel.builder(identifier).build()
            val manager = RemoteModelManager.getInstance()

            manager.isModelDownloaded(model)
                .addOnSuccessListener { downloaded ->
                    if (downloaded) {
                        if (cont.isActive) cont.resume(Result.success(Unit))
                    } else {
                        manager.download(model, DownloadConditions.Builder().build())
                            .addOnSuccessListener {
                                if (cont.isActive) cont.resume(Result.success(Unit))
                            }
                            .addOnFailureListener { err ->
                                if (cont.isActive) cont.resume(Result.failure(err))
                            }
                    }
                }
                .addOnFailureListener { err ->
                    if (cont.isActive) cont.resume(Result.failure(err))
                }
        }

    suspend fun recognize(
        strokes: List<List<InkStrokePoint>>,
        languageTag: String = "ko"
    ): Result<String> {
        if (strokes.isEmpty()) return Result.success("")
        val downloadResult = ensureModelDownloaded(languageTag)
        if (downloadResult.isFailure) {
            return Result.failure(downloadResult.exceptionOrNull() ?: IllegalStateException("Model download failed"))
        }

        val identifier = DigitalInkRecognitionModelIdentifier.fromLanguageTag(languageTag)
            ?: return Result.failure(IllegalArgumentException("Unsupported ink language: $languageTag"))
        val model = DigitalInkRecognitionModel.builder(identifier).build()
        val recognizer = DigitalInkRecognition.getClient(
            DigitalInkRecognizerOptions.builder(model).build()
        )

        val inkBuilder = Ink.builder()
        for (stroke in strokes) {
            if (stroke.isEmpty()) continue
            val strokeBuilder = Ink.Stroke.builder()
            for (pt in stroke) {
                strokeBuilder.addPoint(Ink.Point.create(pt.x, pt.y, pt.t))
            }
            inkBuilder.addStroke(strokeBuilder.build())
        }
        val ink = inkBuilder.build()

        return suspendCancellableCoroutine { cont ->
            recognizer.recognize(ink)
                .addOnSuccessListener { result ->
                    val text = result.candidates.firstOrNull()?.text.orEmpty()
                    recognizer.close()
                    if (cont.isActive) cont.resume(Result.success(text))
                }
                .addOnFailureListener { err ->
                    recognizer.close()
                    if (cont.isActive) cont.resume(Result.failure(err))
                }
        }
    }
}
