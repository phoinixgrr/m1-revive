package app.m1revive.camera

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A face in the live picture. Edges are fractions of the picture (0..1); [smile] is 0..1 if known. */
data class FaceBox(val left: Float, val top: Float, val right: Float, val bottom: Float, val smile: Float?, val eyesOpen: Float? = null) {
    val centerX get() = (left + right) / 2f
    val centerY get() = (top + bottom) / 2f
    val area get() = (right - left) * (bottom - top)
}

/**
 * Finds faces in the live view with the on-device ML Kit model. It works on one picture at a time and
 * skips the ones that arrive while it is busy, so it never holds the live view back.
 */
class FaceTracker {
    private val detector by lazy {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
                .setMinFaceSize(0.08f)
                .build(),
        )
    }
    private val busy = AtomicBoolean(false)
    private val _faces = MutableStateFlow<List<FaceBox>>(emptyList())
    val faces: StateFlow<List<FaceBox>> = _faces

    @Volatile var enabled = false
        set(value) {
            field = value
            if (!value) _faces.value = emptyList()
        }

    fun submit(bitmap: Bitmap) {
        if (!enabled || !busy.compareAndSet(false, true)) return
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        detector.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { found ->
                if (enabled) {
                    _faces.value = found.map {
                        val b = it.boundingBox
                        FaceBox(
                            b.left / w, b.top / h, b.right / w, b.bottom / h, it.smilingProbability,
                            listOfNotNull(it.leftEyeOpenProbability, it.rightEyeOpenProbability).minOrNull(),
                        )
                    }
                }
            }
            .addOnCompleteListener { busy.set(false) }
    }

    fun close() {
        enabled = false
        runCatching { detector.close() }
    }
}
