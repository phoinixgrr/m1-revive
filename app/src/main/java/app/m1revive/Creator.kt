package app.m1revive

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** What you can make out of several photos. */
enum class CreateKind(val title: String, val blurb: String, val minPhotos: Int, val maxPhotos: Int) {
    VIDEO("Time-lapse video", "Plays the photos in order as an MP4 clip", 2, 400),
    HDR("HDR merge", "Blends photos taken at different exposures into one with detail in the shadows and highlights", 2, 7),
    TRAILS("Star trails", "Keeps the brightest pixels of every photo: stars, lights and moving cars draw lines", 2, 120),
    SMOOTH("Smooth long exposure", "Averages the photos: water turns silky and crowds fade, like a long exposure with a filter", 2, 120),
}

/** Computational photography on the phone: no network, no models, just maths on the pixels. */
object Creator {

    /**
     * Folds photos into one picture as they arrive, so a hundred-frame run never holds a hundred
     * pictures in memory. [CreateKind.TRAILS] keeps the brightest pixels; [CreateKind.SMOOTH] averages.
     */
    class Stack(private val kind: CreateKind) {
        private var w = 0
        private var h = 0
        private var count = 0
        private var out = IntArray(0)
        private var r = IntArray(0)
        private var g = IntArray(0)
        private var b = IntArray(0)
        private var px = IntArray(0)

        fun add(bmp: Bitmap) {
            if (count == 0) {
                w = bmp.width
                h = bmp.height
                px = IntArray(w * h)
                if (kind == CreateKind.TRAILS) out = IntArray(w * h)
                else { r = IntArray(w * h); g = IntArray(w * h); b = IntArray(w * h) }
            }
            val src = if (bmp.width == w && bmp.height == h) bmp else Bitmap.createScaledBitmap(bmp, w, h, true)
            src.getPixels(px, 0, w, 0, 0, w, h)
            if (kind == CreateKind.TRAILS) {
                if (count == 0) px.copyInto(out)
                else for (i in out.indices) {
                    val x = out[i]
                    val y = px[i]
                    out[i] = (0xFF shl 24) or
                        (max((x shr 16) and 0xFF, (y shr 16) and 0xFF) shl 16) or
                        (max((x shr 8) and 0xFF, (y shr 8) and 0xFF) shl 8) or
                        max(x and 0xFF, y and 0xFF)
                }
            } else {
                for (i in px.indices) {
                    val c = px[i]
                    r[i] += (c shr 16) and 0xFF
                    g[i] += (c shr 8) and 0xFF
                    b[i] += c and 0xFF
                }
            }
            count++
        }

        fun result(): Bitmap {
            check(count > 0) { "No photos" }
            if (kind != CreateKind.TRAILS) {
                out = IntArray(w * h) { i -> (0xFF shl 24) or ((r[i] / count) shl 16) or ((g[i] / count) shl 8) or (b[i] / count) }
            }
            return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
        }
    }

    // ---------------- Exposure fusion (Mertens, Kautz and Van Reeth) ----------------

    private class Plane(val w: Int, val h: Int, val d: FloatArray = FloatArray(w * h))

    private val KERNEL = floatArrayOf(1f / 16, 4f / 16, 6f / 16, 4f / 16, 1f / 16)

    private fun reduce(s: Plane): Plane {
        val w2 = (s.w + 1) / 2
        val h2 = (s.h + 1) / 2
        val tmp = FloatArray(w2 * s.h)
        for (y in 0 until s.h) {
            val row = y * s.w
            for (x2 in 0 until w2) {
                val x = x2 * 2
                var acc = 0f
                for (k in -2..2) acc += s.d[row + (x + k).coerceIn(0, s.w - 1)] * KERNEL[k + 2]
                tmp[y * w2 + x2] = acc
            }
        }
        val out = Plane(w2, h2)
        for (y2 in 0 until h2) {
            val y = y2 * 2
            for (x2 in 0 until w2) {
                var acc = 0f
                for (k in -2..2) acc += tmp[(y + k).coerceIn(0, s.h - 1) * w2 + x2] * KERNEL[k + 2]
                out.d[y2 * w2 + x2] = acc
            }
        }
        return out
    }

    private fun expand(s: Plane, w: Int, h: Int): Plane {
        val out = Plane(w, h)
        val sx = s.w.toFloat() / w
        val sy = s.h.toFloat() / h
        for (y in 0 until h) {
            val fy = ((y + 0.5f) * sy - 0.5f).coerceIn(0f, s.h - 1f)
            val y0 = floor(fy).toInt()
            val y1 = min(y0 + 1, s.h - 1)
            val wy = fy - y0
            for (x in 0 until w) {
                val fx = ((x + 0.5f) * sx - 0.5f).coerceIn(0f, s.w - 1f)
                val x0 = floor(fx).toInt()
                val x1 = min(x0 + 1, s.w - 1)
                val wx = fx - x0
                val top = s.d[y0 * s.w + x0] * (1 - wx) + s.d[y0 * s.w + x1] * wx
                val bot = s.d[y1 * s.w + x0] * (1 - wx) + s.d[y1 * s.w + x1] * wx
                out.d[y * w + x] = top * (1 - wy) + bot * wy
            }
        }
        return out
    }

    private fun gaussian(p: Plane, levels: Int): List<Plane> {
        val out = ArrayList<Plane>(levels)
        out += p
        repeat(levels - 1) { out += reduce(out.last()) }
        return out
    }

    private fun laplacian(p: Plane, levels: Int): List<Plane> {
        val g = gaussian(p, levels)
        return g.mapIndexed { i, level ->
            if (i == g.lastIndex) level
            else {
                val up = expand(g[i + 1], level.w, level.h)
                Plane(level.w, level.h, FloatArray(level.d.size) { level.d[it] - up.d[it] })
            }
        }
    }

    /**
     * Blends differently exposed photos by taking, at each place, mostly the one that is best exposed,
     * sharpest and most colourful there. The blend is done on a pyramid of scales so there are no seams.
     * All photos must show the same scene; they are scaled to the first one's size.
     */
    fun hdr(frames: List<Bitmap>, onProgress: (Int, Int) -> Unit = { _, _ -> }): Bitmap {
        val first = frames.first()
        val w = first.width
        val h = first.height
        val n = w * h
        val levels = (floor(kotlin.math.log2(min(w, h).toDouble())).toInt() - 3).coerceIn(3, 7)

        val pixels = frames.map { bmp ->
            val src = if (bmp.width == w && bmp.height == h) bmp else Bitmap.createScaledBitmap(bmp, w, h, true)
            IntArray(n).also { src.getPixels(it, 0, w, 0, 0, w, h) }
        }

        // Quality weight of every pixel of every photo, then normalised so they sum to one.
        val weights = pixels.map { px ->
            val gray = FloatArray(n) {
                val c = px[it]
                (((c shr 16) and 0xFF) * 0.299f + ((c shr 8) and 0xFF) * 0.587f + (c and 0xFF) * 0.114f) / 255f
            }
            FloatArray(n).also { wt ->
                for (y in 1 until h - 1) for (x in 1 until w - 1) {
                    val i = y * w + x
                    val contrast = kotlin.math.abs(4 * gray[i] - gray[i - 1] - gray[i + 1] - gray[i - w] - gray[i + w])
                    val c = px[i]
                    val r = ((c shr 16) and 0xFF) / 255f
                    val g = ((c shr 8) and 0xFF) / 255f
                    val b = (c and 0xFF) / 255f
                    val mean = (r + g + b) / 3f
                    val saturation = sqrt(((r - mean) * (r - mean) + (g - mean) * (g - mean) + (b - mean) * (b - mean)) / 3f)
                    val well = wellExposed(r) * wellExposed(g) * wellExposed(b)
                    wt[i] = contrast * 1f + 0.01f // a little baseline so flat areas still blend
                    wt[i] *= (saturation + 0.01f) * well
                }
            }
        }
        for (i in 0 until n) {
            var sum = 0f
            for (wt in weights) sum += wt[i]
            if (sum < 1e-12f) for (wt in weights) wt[i] = 1f / weights.size
            else for (wt in weights) wt[i] /= sum
        }

        // Accumulate the blended pyramid, one photo at a time to keep memory down.
        var result: Array<List<Plane>>? = null
        frames.indices.forEach { k ->
            onProgress(k, frames.size)
            val px = pixels[k]
            val weightPyr = gaussian(Plane(w, h, weights[k]), levels)
            val channelPyr = Array(3) { ch ->
                val shift = 16 - 8 * ch
                laplacian(Plane(w, h, FloatArray(n) { ((px[it] shr shift) and 0xFF) / 255f }), levels)
            }
            val acc = result ?: Array(3) { ch -> channelPyr[ch].map { Plane(it.w, it.h) } }.also { result = it }
            for (ch in 0 until 3) for (lv in 0 until levels) {
                val a = acc[ch][lv].d
                val l = channelPyr[ch][lv].d
                val wl = weightPyr[lv].d
                for (i in a.indices) a[i] += wl[i] * l[i]
            }
        }

        // Collapse the pyramid back into pictures.
        val planes = Array(3) { ch ->
            var cur = result!![ch][levels - 1]
            for (lv in levels - 2 downTo 0) {
                val target = result!![ch][lv]
                val up = expand(cur, target.w, target.h)
                cur = Plane(target.w, target.h, FloatArray(target.d.size) { up.d[it] + target.d[it] })
            }
            cur
        }
        val out = IntArray(n) { i ->
            val r = (planes[0].d[i] * 255f + 0.5f).toInt().coerceIn(0, 255)
            val g = (planes[1].d[i] * 255f + 0.5f).toInt().coerceIn(0, 255)
            val b = (planes[2].d[i] * 255f + 0.5f).toInt().coerceIn(0, 255)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun wellExposed(v: Float): Float = exp(-((v - 0.5f) * (v - 0.5f)) / (2 * 0.2f * 0.2f))

    // ---------------- Video ----------------

    /** Writes pictures one after another into an MP4 (H.264). Call [add] per frame, then [finish]. */
    class VideoWriter(private val file: File, val width: Int, val height: Int, private val fps: Int) {
        private val encoder: MediaCodec
        private val surface: android.view.Surface
        private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        private val info = MediaCodec.BufferInfo()
        private var track = -1
        private var muxerStarted = false
        private var written = 0
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val dst = Rect(0, 0, width, height)

        init {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, (width * height * 6).coerceIn(4_000_000, 20_000_000))
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = encoder.createInputSurface()
            encoder.start()
        }

        fun add(bitmap: Bitmap) {
            val canvas: Canvas = surface.lockHardwareCanvas()
            canvas.drawColor(0xFF000000.toInt())
            canvas.drawBitmap(bitmap, null, dst, paint)
            surface.unlockCanvasAndPost(canvas)
            drain(end = false)
        }

        fun finish() {
            runCatching { encoder.signalEndOfInputStream() }
            drain(end = true)
            runCatching { encoder.stop() }
            encoder.release()
            surface.release()
            if (muxerStarted) runCatching { muxer.stop() }
            muxer.release()
        }

        private fun drain(end: Boolean) {
            while (true) {
                val index = encoder.dequeueOutputBuffer(info, if (end) 100_000 else 0)
                when {
                    index == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!end) return else continue
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    index >= 0 -> {
                        val data = encoder.getOutputBuffer(index)
                        if (data != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && muxerStarted) {
                            // The frames come one per photo, so number them evenly instead of by wall clock.
                            info.presentationTimeUs = written * 1_000_000L / fps
                            data.position(info.offset)
                            data.limit(info.offset + info.size)
                            muxer.writeSampleData(track, data, info)
                            written++
                        }
                        encoder.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
        }
    }
}
