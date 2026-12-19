package app.m1revive.camera

import android.graphics.Bitmap

/** Size of the grid the assist overlays are computed on; drawn scaled up over the live picture. */
internal const val ASSIST_W = 320
internal const val ASSIST_H = 240

/**
 * Focus peaking and zebras for the live view, as one transparent bitmap over the picture.
 *
 * Peaking marks pixels where the image has strong local contrast (a Sobel edge), which in a sharp
 * area means "in focus". Zebras draw dark diagonal stripes over highlights that are about to clip.
 * Both work on a small copy of the frame so they stay cheap at 30 fps.
 */
internal fun assistOverlay(src: Bitmap, peaking: Boolean, zebra: Boolean, peakColor: Int): Bitmap {
    val small = Bitmap.createScaledBitmap(src, ASSIST_W, ASSIST_H, true)
    val px = IntArray(ASSIST_W * ASSIST_H)
    small.getPixels(px, 0, ASSIST_W, 0, 0, ASSIST_W, ASSIST_H)
    if (small !== src) small.recycle()

    val luma = IntArray(px.size)
    for (i in px.indices) {
        val c = px[i]
        luma[i] = (((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
    }

    val out = IntArray(px.size)
    if (zebra) {
        for (y in 0 until ASSIST_H) for (x in 0 until ASSIST_W) {
            if (luma[y * ASSIST_W + x] >= ZEBRA_LEVEL && ((x + y) shr 1 and 1) == 0) out[y * ASSIST_W + x] = ZEBRA_STRIPE
        }
    }
    if (peaking) {
        for (y in 1 until ASSIST_H - 1) {
            val r = y * ASSIST_W
            for (x in 1 until ASSIST_W - 1) {
                val i = r + x
                val gx = (luma[i - ASSIST_W + 1] + 2 * luma[i + 1] + luma[i + ASSIST_W + 1]) -
                    (luma[i - ASSIST_W - 1] + 2 * luma[i - 1] + luma[i + ASSIST_W - 1])
                val gy = (luma[i + ASSIST_W - 1] + 2 * luma[i + ASSIST_W] + luma[i + ASSIST_W + 1]) -
                    (luma[i - ASSIST_W - 1] + 2 * luma[i - ASSIST_W] + luma[i - ASSIST_W + 1])
                if (kotlin.math.abs(gx) + kotlin.math.abs(gy) >= PEAK_THRESHOLD) out[i] = peakColor
            }
        }
    }
    return Bitmap.createBitmap(out, ASSIST_W, ASSIST_H, Bitmap.Config.ARGB_8888)
}

private const val ZEBRA_LEVEL = 240 // of 255
private const val ZEBRA_STRIPE = 0xD9000000.toInt()
private const val PEAK_THRESHOLD = 150 // Sobel magnitude, of about 1020 at most
