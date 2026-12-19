package app.m1revive.camera

import android.graphics.Bitmap

/** Size of the grid the assist overlays are computed on; drawn scaled up over the live picture. */
internal const val ASSIST_W = 400
internal const val ASSIST_H = 300

/**
 * Focus peaking, zebras and false colour for the live view, as one transparent bitmap over the picture.
 *
 * Peaking is described at [peakInto]. Zebras draw dark diagonal stripes over highlights that are
 * about to clip. Zebras and false colour work on a small copy of the frame to stay cheap at 30 fps.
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
    if (peaking) peakInto(src, out, ASSIST_W, ASSIST_H, peakColor)
    return Bitmap.createBitmap(out, ASSIST_W, ASSIST_H, Bitmap.Config.ARGB_8888)
}

private const val ZEBRA_LEVEL = 240 // of 255
private const val ZEBRA_STRIPE = 0xD9000000.toInt()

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

/** Reused buffers: peaking runs on every frame and must not churn the garbage collector. */
private class PeakWork(val w: Int, val h: Int) {
    val luma = IntArray(w * h)
    val mag = IntArray(w * h)
    val ridge = ByteArray(w * h)
    val joined = ByteArray(w * h)
    val keep = ByteArray(w * h)
    val queue = IntArray(w * h)
}

private val peakWork = ThreadLocal<PeakWork?>()

private const val PEAK_MIN_STEP = 20 // brightness change across 2 pixels, of 255*2
private const val PEAK_RATIO = 0.45f // how much of the local contrast must be crossed within those 2 pixels
private const val PEAK_WINDOW = 5 // local contrast is measured over (2*5+1) pixels square
private const val PEAK_MIN_SPAN = 50 // pieces of edge shorter than this (on an 800 px wide frame) are dropped

/**
 * Focus peaking at the picture's full resolution. An edge is marked when it is
 *  1. steep: it changes brightness within a pixel or two, not smoothly over many, and
 *  2. part of a long outline, not a small closed ring.
 * The second rule is what keeps out-of-focus lights ("bokeh") quiet. Their rims are crisp, so no
 * test on the edge alone can tell them from a real subject, but each is a small isolated circle,
 * while a focused object's outline is long and connected.
 */
private fun peakInto(src: Bitmap, out: IntArray, outW: Int, outH: Int, color: Int) {
    val w = src.width
    val h = src.height
    var work = peakWork.get()
    if (work == null || work.w != w || work.h != h) {
        work = PeakWork(w, h)
        peakWork.set(work)
    }
    val px = work.queue // borrowed until the luma is made
    src.getPixels(px, 0, w, 0, 0, w, h)
    val luma = work.luma
    for (i in 0 until w * h) {
        val c = px[i]
        luma[i] = (((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
    }

    val mag = work.mag
    java.util.Arrays.fill(mag, 0)
    for (y in 1 until h - 1) {
        val r = y * w
        for (x in 1 until w - 1) {
            val i = r + x
            mag[i] = kotlin.math.abs(luma[i + 1] - luma[i - 1]) + kotlin.math.abs(luma[i + w] - luma[i - w])
        }
    }

    // Candidate edge pixels: steep enough, thin (ridge of the gradient), and steep relative to the
    // brightness range around them.
    val ridge = work.ridge
    val joined = work.joined
    java.util.Arrays.fill(ridge, 0)
    java.util.Arrays.fill(joined, 0)
    val k = PEAK_WINDOW
    for (y in k until h - k) {
        val r = y * w
        for (x in k until w - k) {
            val i = r + x
            val m = mag[i]
            if (m < PEAK_MIN_STEP) continue
            if (!((m >= mag[i - 1] && m >= mag[i + 1]) || (m >= mag[i - w] && m >= mag[i + w]))) continue
            var lo = 255
            var hi = 0
            for (yy in y - k..y + k) {
                val row = yy * w
                for (xx in x - k..x + k) {
                    val l = luma[row + xx]
                    if (l < lo) lo = l
                    if (l > hi) hi = l
                }
            }
            if (m < PEAK_RATIO * (hi - lo)) continue
            ridge[i] = 1
            // Join neighbours so a slightly broken outline still counts as one piece.
            for (yy in -1..1) for (xx in -1..1) joined[i + yy * w + xx] = 1
        }
    }

    // Length of every connected piece; keep only the long ones.
    val keep = work.keep
    java.util.Arrays.fill(keep, 0)
    val queue = work.queue
    val minSpan = PEAK_MIN_SPAN * w / 800
    for (start in 0 until w * h) {
        if (joined[start].toInt() != 1) continue
        var head = 0
        var tail = 0
        queue[tail++] = start
        joined[start] = 2
        var x0 = start % w
        var x1 = x0
        var y0 = start / w
        var y1 = y0
        while (head < tail) {
            val i = queue[head++]
            val x = i % w
            val y = i / w
            if (x < x0) x0 = x
            if (x > x1) x1 = x
            if (y < y0) y0 = y
            if (y > y1) y1 = y
            for (yy in -1..1) {
                val ny = y + yy
                if (ny < 0 || ny >= h) continue
                for (xx in -1..1) {
                    val nx = x + xx
                    if (nx < 0 || nx >= w) continue
                    val j = ny * w + nx
                    if (joined[j].toInt() == 1) {
                        joined[j] = 2
                        queue[tail++] = j
                    }
                }
            }
        }
        if (maxOf(x1 - x0, y1 - y0) >= minSpan) {
            for (q in 0 until tail) if (ridge[queue[q]].toInt() == 1) keep[queue[q]] = 1
        }
    }

    // Down to the overlay's grid: a cell is marked if any pixel in it is.
    for (y in 0 until h) {
        val r = y * w
        val oy = y * outH / h
        for (x in 0 until w) {
            if (keep[r + x].toInt() == 1) out[oy * outW + x * outW / w] = color
        }
    }
}
