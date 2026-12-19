package app.m1revive.camera

import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs

/** Where the tracked subject is, as fractions of the picture. [lost] means the subject got away. */
data class TrackState(val x: Float, val y: Float, val size: Float, val lost: Boolean = false)

/**
 * Follows whatever you long-press in the live view, with no model and nothing to download: it
 * remembers a small patch of the picture and looks for the best match near where it was, frame
 * after frame, slowly refreshing the patch as the subject turns or changes light.
 */
class SubjectTracker {
    private val _state = MutableStateFlow<TrackState?>(null)
    val state: StateFlow<TrackState?> = _state

    private var template: IntArray? = null
    private var cx = 0
    private var cy = 0
    private var misses = 0
    private var pendingStart: Pair<Float, Float>? = null
    private val luma = IntArray(W * H)

    val active: Boolean get() = template != null || pendingStart != null

    @Synchronized fun start(nx: Float, ny: Float) {
        pendingStart = nx to ny
    }

    @Synchronized fun stop() {
        pendingStart = null
        template = null
        misses = 0
        _state.value = null
    }

    @Synchronized fun submit(bitmap: Bitmap) {
        val start = pendingStart
        if (template == null && start == null) return
        val small = Bitmap.createScaledBitmap(bitmap, W, H, true)
        val px = IntArray(W * H)
        small.getPixels(px, 0, W, 0, 0, W, H)
        if (small !== bitmap) small.recycle()
        for (i in px.indices) {
            val c = px[i]
            luma[i] = (((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
        }

        if (start != null) {
            pendingStart = null
            cx = (start.first * W).toInt().coerceIn(P + 1, W - P - 2)
            cy = (start.second * H).toInt().coerceIn(P + 1, H - P - 2)
            template = patchAt(cx, cy)
            misses = 0
            publish(false)
            return
        }

        val t = template ?: return
        var best = Long.MAX_VALUE
        var bx = cx
        var by = cy
        val limit = (SIDE * SIDE).toLong()
        for (y in (cy - R).coerceAtLeast(P)..(cy + R).coerceAtMost(H - P - 1)) {
            for (x in (cx - R).coerceAtLeast(P)..(cx + R).coerceAtMost(W - P - 1)) {
                var sad = 0L
                var k = 0
                var row = (y - P) * W + (x - P)
                var over = false
                for (j in 0 until SIDE) {
                    for (i in 0 until SIDE) {
                        sad += abs(luma[row + i] - t[k++])
                    }
                    if (sad >= best) { over = true; break }
                    row += W
                }
                if (!over && sad < best) { best = sad; bx = x; by = y }
            }
        }
        val score = best / limit // average brightness difference per pixel
        if (score > LOST_SCORE) {
            if (++misses >= MAX_MISSES) {
                template = null
                _state.value = TrackState(cx / W.toFloat(), cy / H.toFloat(), SIDE / W.toFloat(), lost = true)
            }
            return
        }
        misses = 0
        cx = bx
        cy = by
        if (score < SURE_SCORE) {
            // Blend a little of the new look into the patch, so slow changes don't lose the subject.
            val fresh = patchAt(cx, cy)
            for (i in t.indices) t[i] = (t[i] * 7 + fresh[i]) / 8
        }
        publish(false)
    }

    private fun patchAt(x: Int, y: Int): IntArray {
        val out = IntArray(SIDE * SIDE)
        var k = 0
        for (j in -P..P) for (i in -P..P) out[k++] = luma[(y + j) * W + (x + i)]
        return out
    }

    private fun publish(lost: Boolean) {
        _state.value = TrackState(cx / W.toFloat(), cy / H.toFloat(), SIDE / W.toFloat(), lost)
    }

    private companion object {
        const val W = 160
        const val H = 120
        const val P = 12            // half the patch size
        const val SIDE = 2 * P + 1
        const val R = 14            // how far it can move between frames, in pixels of the small picture
        const val LOST_SCORE = 30
        const val SURE_SCORE = 14
        const val MAX_MISSES = 8
    }
}

/** Notices movement between live-view frames, for the motion shutter. */
class MotionDetector {
    private var prev: IntArray? = null

    /** The share of the picture that changed since the last call, 0..1 (0 for the first frame). */
    fun score(bitmap: Bitmap): Float {
        val small = Bitmap.createScaledBitmap(bitmap, W, H, true)
        val px = IntArray(W * H)
        small.getPixels(px, 0, W, 0, 0, W, H)
        if (small !== bitmap) small.recycle()
        val now = IntArray(px.size) {
            val c = px[it]
            (((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
        }
        val before = prev
        prev = now
        if (before == null) return 0f
        var changed = 0
        for (i in now.indices) if (abs(now[i] - before[i]) > 28) changed++
        val share = changed.toFloat() / now.size
        // Nearly everything changing at once is the camera adjusting its exposure, not a subject moving.
        return if (share > 0.6f) 0f else share
    }

    fun reset() {
        prev = null
    }

    private companion object {
        const val W = 64
        const val H = 48
    }
}
