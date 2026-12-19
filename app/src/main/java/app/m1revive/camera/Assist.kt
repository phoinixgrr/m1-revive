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
internal fun assistOverlay(src: Bitmap, peaking: Boolean, zebra: Boolean, peakColor: Int, falseColor: Boolean = false): Bitmap {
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
    if (falseColor) {
        // Exposure map: a grey picture with bands of colour showing where each tone sits.
        for (i in luma.indices) out[i] = falseColorOf(luma[i])
    } else if (zebra) {
        for (y in 0 until ASSIST_H) for (x in 0 until ASSIST_W) {
            if (luma[y * ASSIST_W + x] >= ZEBRA_LEVEL && ((x + y) shr 1 and 1) == 0) out[y * ASSIST_W + x] = ZEBRA_STRIPE
        }
    }
    if (peaking) {
        // Edge strength first, then keep only the ridge of each edge so lines stay thin.
        val mag = IntArray(px.size)
        for (y in 1 until ASSIST_H - 1) {
            val r = y * ASSIST_W
            for (x in 1 until ASSIST_W - 1) {
                val i = r + x
                val gx = (luma[i - ASSIST_W + 1] + 2 * luma[i + 1] + luma[i + ASSIST_W + 1]) -
                    (luma[i - ASSIST_W - 1] + 2 * luma[i - 1] + luma[i + ASSIST_W - 1])
                val gy = (luma[i + ASSIST_W - 1] + 2 * luma[i + ASSIST_W] + luma[i + ASSIST_W + 1]) -
                    (luma[i - ASSIST_W - 1] + 2 * luma[i - ASSIST_W] + luma[i - ASSIST_W + 1])
                mag[i] = kotlin.math.abs(gx) + kotlin.math.abs(gy)
            }
        }
        for (y in 2 until ASSIST_H - 2) {
            val r = y * ASSIST_W
            for (x in 2 until ASSIST_W - 2) {
                val i = r + x
                val m = mag[i]
                if (m < PEAK_THRESHOLD) continue
                val ridgeX = m >= mag[i - 1] && m >= mag[i + 1]
                val ridgeY = m >= mag[i - ASSIST_W] && m >= mag[i + ASSIST_W]
                if (ridgeX || ridgeY) out[i] = peakColor
            }
        }
    }
    return Bitmap.createBitmap(out, ASSIST_W, ASSIST_H, Bitmap.Config.ARGB_8888)
}

private const val ZEBRA_LEVEL = 240 // of 255
private const val ZEBRA_STRIPE = 0xD9000000.toInt()
private const val PEAK_THRESHOLD = 380 // Sobel magnitude, of about 1020 at most

/** Exposure map colours, by luminance (0..255): crushed, shadows, middle grey, skin, near-clipping, clipped. */
private fun falseColorOf(l: Int): Int = when {
    l <= 6 -> 0xFF7B1FA2.toInt()
    l <= 22 -> 0xFF1E4DD8.toInt()
    l in 108..122 -> 0xFF2EA043.toInt()
    l in 172..196 -> 0xFFFF8FB8.toInt()
    l in 232..249 -> 0xFFFFE000.toInt()
    l >= 250 -> 0xFFFF2020.toInt()
    else -> {
        val g = l * 3 / 4 + 20
        0xFF000000.toInt() or (g shl 16) or (g shl 8) or g
    }
}

internal const val WAVE_W = 160
internal const val WAVE_H = 128

/**
 * Luma waveform: for every column of the picture, a dot for each brightness found in that column.
 * Bright at the top, so you can see exposure across the frame, not just overall like a histogram.
 */
internal fun waveformBitmap(src: Bitmap): Bitmap {
    val h = 120
    val small = Bitmap.createScaledBitmap(src, WAVE_W, h, false)
    val px = IntArray(WAVE_W * h)
    small.getPixels(px, 0, WAVE_W, 0, 0, WAVE_W, h)
    if (small !== src) small.recycle()
    val counts = IntArray(WAVE_W * WAVE_H)
    for (y in 0 until h) for (x in 0 until WAVE_W) {
        val c = px[y * WAVE_W + x]
        val l = (((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
        counts[(WAVE_H - 1 - (l shr 1)) * WAVE_W + x]++
    }
    val out = IntArray(counts.size)
    for (i in counts.indices) {
        val n = counts[i]
        if (n > 0) out[i] = ((minOf(255, 70 + n * 45)) shl 24) or 0x6BFFB0
    }
    return Bitmap.createBitmap(out, WAVE_W, WAVE_H, Bitmap.Config.ARGB_8888)
}
