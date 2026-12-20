package app.m1revive.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Network
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

class LiveFrame(
    val bitmap: Bitmap, val receivedAt: Long, val fps: Float, val histogram: IntArray?,
    val overlay: Bitmap? = null, val focus: Float? = null,
)

/** 64-bin luminance histogram of a downscaled copy of the frame. */
internal fun luminanceHistogram(src: Bitmap): IntArray {
    val small = Bitmap.createScaledBitmap(src, 160, 120, false)
    val px = IntArray(160 * 120)
    small.getPixels(px, 0, 160, 0, 0, 160, 120)
    if (small !== src) small.recycle()
    val bins = IntArray(64)
    for (c in px) {
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        bins[(r * 77 + g * 150 + b * 29) shr 10]++ // Rec.601 luma, 0..255 -> 0..63
    }
    return bins
}

/**
 * Rows at the top of a truncated JPEG that hold picture. The decoder fills the rows it had no
 * data for with a single colour; scan up from the bottom for the first row that differs, and
 * leave out one more MCU row (8 px), which may be half-decoded.
 */
internal fun validRows(b: Bitmap): Int {
    val fill = b.getPixel(0, b.height - 1)
    val xs = IntArray(16) { (it * (b.width - 1)) / 15 }
    var y = b.height - 1
    while (y >= 0 && xs.all { b.getPixel(it, y) == fill }) y--
    return ((y + 1) / 8 * 8 - 8).coerceAtLeast(0)
}

/** Shown in the stats log so experiments can be told apart. Set by the view model. */
@Volatile var keepAliveTag = 0

/** Receives the camera's UDP live-view stream while remote control is on. */
class LiveViewReceiver(private val network: Network?) {
    private val _frame = MutableStateFlow<LiveFrame?>(null)
    val frame: StateFlow<LiveFrame?> = _frame

    private val _status = MutableStateFlow<Map<String, String>>(emptyMap())
    val status: StateFlow<Map<String, String>> = _status

    /**
     * True while few pictures get through: under 10 a second, or none for 1.5 s. Cleared once
     * 15 a second arrive again, and shown for at least 2 s so it doesn't flicker. With the camera
     * close by, this is the 2.4 GHz channel being crowded (neighbours' Wi-Fi), not the app.
     */
    private val _linkBusy = MutableStateFlow(false)
    val linkBusy: StateFlow<Boolean> = _linkBusy

    private var job: Job? = null

    /** Set while the histogram overlay is visible. */
    @Volatile var computeHistogram = false
    /** Where the focus meter looks, 0..1 across the picture. */
    @Volatile var meterX = 0.5f
    @Volatile var meterY = 0.5f
    @Volatile var falseColor = false

    /** Called with each new picture, on the receiver thread (used by face detection). */
    @Volatile var onFrame: ((Bitmap) -> Unit)? = null

    /** Focus peaking / zebra overlays, and the peaking colour (ARGB). */
    @Volatile var peaking = false
    @Volatile var zebra = false
    @Volatile var peakColor = 0xFF39FF14.toInt()

    /** Uptime of the last good frame, for the watchdog. */
    @Volatile var lastFrameAt = 0L
        private set

    /** The newest assist results, carried onto each new picture. Written by the assist thread only. */
    private class Assist(val histogram: IntArray?, val overlay: Bitmap?, val focus: Float?)
    @Volatile private var latestAssist: Assist? = null

    /** Pictures waiting for the assist thread; only the newest matters, older ones are skipped. */
    private val toAssist = kotlinx.coroutines.channels.Channel<Bitmap>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private var assistThread: java.util.concurrent.ExecutorService? = null
    private var assistJob: Job? = null

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        // One fixed thread for the assist work: peaking remembers the last frames between calls.
        val exec = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "m1-assist") }
        assistThread = exec
        assistJob = scope.launch(exec.asCoroutineDispatcher()) { assistLoop() }
        job = scope.launch(Dispatchers.IO) { receive() }
    }

    fun stop() {
        job?.cancel()
        job = null
        assistJob?.cancel()
        assistJob = null
        assistThread?.shutdown()
        assistThread = null
        latestAssist = null
        _linkBusy.value = false
    }

    private suspend fun assistLoop() {
        for (bitmap in toAssist) {
            val manual = _status.value["FocusMode"] == "MF"
            val wantsOverlay = peaking || zebra || falseColor || manual
            val histogram = if (computeHistogram) luminanceHistogram(bitmap) else null
            val result = if (wantsOverlay) {
                assistOverlay(bitmap, peaking, zebra, peakColor, falseColor, manual, meterX, meterY)
            } else null
            latestAssist = if (histogram != null || result != null) Assist(histogram, result?.overlay, result?.focus) else null
        }
    }

    private fun CoroutineScope.receive() {
        val socket = DatagramSocket(null)
        try {
            socket.reuseAddress = true
            socket.receiveBufferSize = 2 shl 20
            socket.bind(InetSocketAddress(M1.LIVE_VIEW_PORT))
            network?.bindSocket(socket)
            socket.soTimeout = 1_000

            val assembler = FrameAssembler()
            val packet = DatagramPacket(ByteArray(65_536), 65_536)
            val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            var fps = 0f
            var last = 0L
            var shownInWindow = 0
            var statsAt = SystemClock.uptimeMillis()
            var decodeNs = 0L
            var decoded = 0
            var bytes = 0L

            var layoutLogged = false
            // Pictures shown in the last 2 s, for the "Wi-Fi busy" signal.
            val recent = ArrayDeque<Long>()
            var firstFrameAt = 0L
            var busySince = 0L
            fun updateLink(now: Long) {
                while (recent.isNotEmpty() && now - recent.first() > 2_000) recent.removeFirst()
                if (firstFrameAt == 0L || now - firstFrameAt < 2_000) return
                val rate = recent.size / 2f
                val stalled = now - lastFrameAt > 1_500
                val busy = _linkBusy.value
                if (!busy && (stalled || rate < 10f)) {
                    busySince = now
                    _linkBusy.value = true
                } else if (busy && !stalled && rate >= 15f && now - busySince >= 2_000) {
                    _linkBusy.value = false
                }
            }

            while (isActive) {
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    updateLink(SystemClock.uptimeMillis())
                    continue
                }
                bytes += packet.length
                val t = SystemClock.uptimeMillis()
                if (t - statsAt >= 2_000) {
                    val s = (t - statsAt) / 1000f
                    val st = _status.value
                    Log.d("M1LiveStats", "pkts/s=%.0f pkts/frame=%d frames/s=%.1f (partial %.1f) lost/s=%.1f sent/s=%.1f shown/s=%.1f decode=%.1fms kB/s=%.0f shutter=%s iso=%s/%s ka=%d".format(
                        assembler.packets / s, assembler.lastCount, assembler.completed / s + assembler.partials / s, assembler.partials / s, assembler.gapDrops / s, assembler.sent / s,
                        decoded / s, if (decoded > 0) decodeNs / decoded / 1e6 else 0.0, bytes / s / 1024,
                        st["ShutterSpeed"], st["ISO"], st["ISOAutoValue"], keepAliveTag))
                    assembler.packets = 0; assembler.completed = 0; assembler.gapDrops = 0; assembler.partials = 0; assembler.sent = 0
                    decoded = 0; decodeNs = 0; bytes = 0; statsAt = t
                }
                updateLink(t)
                val frame = assembler.accept(packet.data, packet.length) ?: continue
                if (!layoutLogged && !frame.partial) {
                    layoutLogged = true
                    Log.i("M1Jpeg", "live-view JPEG: ${JpegLayout.parse(frame.jpeg)} bytes=${frame.jpeg.size} packets=${assembler.lastCount}")
                }
                if (frame.status.isNotEmpty()) _status.value = frame.status
                val t0 = System.nanoTime()
                val decodedBmp = BitmapFactory.decodeByteArray(frame.jpeg, 0, frame.jpeg.size, options) ?: continue
                val bitmap = if (frame.partial) {
                    val prev = _frame.value?.bitmap
                    val rows = validRows(decodedBmp)
                    if (prev == null || prev.width != decodedBmp.width || prev.height != decodedBmp.height || rows <= 0) continue
                    // Fresh top from this frame, the rest from the previous one.
                    prev.copy(Bitmap.Config.ARGB_8888, true).also { out ->
                        android.graphics.Canvas(out).drawBitmap(
                            decodedBmp, android.graphics.Rect(0, 0, out.width, rows),
                            android.graphics.Rect(0, 0, out.width, rows), null,
                        )
                    }
                } else decodedBmp
                decodeNs += System.nanoTime() - t0
                decoded++
                val now = SystemClock.uptimeMillis()
                // Frames per second over the last second or so; averaging per-frame gaps overstates
                // the rate when frames arrive in quick pairs.
                if (last == 0L) last = now
                shownInWindow++
                if (now - last >= 1_000) {
                    val measured = shownInWindow * 1000f / (now - last)
                    fps = if (fps == 0f) measured else fps * 0.5f + measured * 0.5f
                    last = now
                    shownInWindow = 0
                }
                lastFrameAt = now
                if (firstFrameAt == 0L) firstFrameAt = now
                recent.addLast(now)
                toAssist.trySend(bitmap)
                val assist = latestAssist
                _frame.value = LiveFrame(bitmap, now, fps, assist?.histogram, assist?.overlay, assist?.focus)
                onFrame?.invoke(bitmap)
            }
        } catch (e: Exception) {
            if (isActive) Log.w("M1Live", "live view stopped", e)
        } finally {
            socket.close()
        }
    }
}
