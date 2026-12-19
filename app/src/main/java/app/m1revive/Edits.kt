package app.m1revive

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint

/** Crop shapes offered in the editor; null ratio keeps the whole frame. */
enum class CropAspect(val label: String, val ratio: Float?) {
    ORIGINAL("Original", null),
    SQUARE("1:1", 1f),
    PORTRAIT("4:5", 4f / 5f),
    WIDE("16:9", 16f / 9f),
    CLASSIC("3:2", 3f / 2f),
}

/** A non-destructive edit. Values are 0 = unchanged; sliders run -1..1. */
data class PhotoEdit(
    val quarterTurns: Int = 0,
    val crop: CropAspect = CropAspect.ORIGINAL,
    /** Where the crop window sits along the axis it can move on, 0..1 (0.5 = centered). */
    val cropPosition: Float = 0.5f,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val warmth: Float = 0f,
    val blackAndWhite: Boolean = false,
) {
    val isIdentity: Boolean get() = this == PhotoEdit()

    /** 4x5 row-major color matrix, usable by both android.graphics and Compose. */
    fun colorMatrix(): FloatArray {
        var m = identity()
        // Saturation (B&W forces 0)
        val s = if (blackAndWhite) 0f else 1f + saturation
        if (s != 1f) m = concat(saturationMatrix(s), m)
        // Contrast around mid-grey
        if (contrast != 0f) {
            val c = 1f + contrast * 0.6f
            val t = 128f * (1f - c)
            m = concat(floatArrayOf(c, 0f, 0f, 0f, t, 0f, c, 0f, 0f, t, 0f, 0f, c, 0f, t, 0f, 0f, 0f, 1f, 0f), m)
        }
        // Brightness offset
        if (brightness != 0f) {
            val b = brightness * 80f
            m = concat(floatArrayOf(1f, 0f, 0f, 0f, b, 0f, 1f, 0f, 0f, b, 0f, 0f, 1f, 0f, b, 0f, 0f, 0f, 1f, 0f), m)
        }
        // Warmth: push red up and blue down (or the reverse)
        if (warmth != 0f && !blackAndWhite) {
            val w = warmth * 25f
            m = concat(floatArrayOf(1f, 0f, 0f, 0f, w, 0f, 1f, 0f, 0f, w * 0.2f, 0f, 0f, 1f, 0f, -w, 0f, 0f, 0f, 1f, 0f), m)
        }
        return m
    }

    /** Crop rectangle (left, top, right, bottom) in the coordinates of the already-rotated image. */
    fun cropRect(width: Int, height: Int): IntArray {
        val ratio = crop.ratio ?: return intArrayOf(0, 0, width, height)
        val imageRatio = width.toFloat() / height
        return if (imageRatio > ratio) {
            val w = (height * ratio).toInt()
            val left = ((width - w) * cropPosition.coerceIn(0f, 1f)).toInt()
            intArrayOf(left, 0, left + w, height)
        } else {
            val h = (width / ratio).toInt()
            val top = ((height - h) * cropPosition.coerceIn(0f, 1f)).toInt()
            intArrayOf(0, top, width, top + h)
        }
    }

    /** Whether the crop window moves horizontally (true) or vertically for an image of this shape. */
    fun cropMovesHorizontally(width: Int, height: Int): Boolean {
        val ratio = crop.ratio ?: return false
        return width.toFloat() / height > ratio
    }

    /** Applies rotation, crop and color to a new bitmap. */
    fun render(src: Bitmap): Bitmap {
        val turns = ((quarterTurns % 4) + 4) % 4
        val rotated = if (turns == 0) src else Bitmap.createBitmap(
            src, 0, 0, src.width, src.height, Matrix().apply { postRotate(90f * turns) }, true,
        )
        val r = cropRect(rotated.width, rotated.height)
        val out = Bitmap.createBitmap(r[2] - r[0], r[3] - r[1], Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(colorMatrix()) }
        Canvas(out).drawBitmap(rotated, -r[0].toFloat(), -r[1].toFloat(), paint)
        if (rotated !== src) rotated.recycle()
        return out
    }

    companion object {
        fun identity() = floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)

        fun saturationMatrix(s: Float): FloatArray {
            val lr = 0.2126f * (1 - s)
            val lg = 0.7152f * (1 - s)
            val lb = 0.0722f * (1 - s)
            return floatArrayOf(
                lr + s, lg, lb, 0f, 0f,
                lr, lg + s, lb, 0f, 0f,
                lr, lg, lb + s, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            )
        }

        /** Returns a·b (apply b first, then a) for 4x5 color matrices. */
        fun concat(a: FloatArray, b: FloatArray): FloatArray {
            val out = FloatArray(20)
            for (row in 0 until 4) {
                for (col in 0 until 5) {
                    var v = if (col == 4) a[row * 5 + 4] else 0f
                    for (k in 0 until 4) v += a[row * 5 + k] * b[k * 5 + col]
                    out[row * 5 + col] = v
                }
            }
            return out
        }
    }
}
