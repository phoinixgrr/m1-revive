package app.m1revive.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Network
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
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

class LiveFrame(val bitmap: Bitmap, val receivedAt: Long, val fps: Float, val histogram: IntArray?)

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

/** Receives the camera's UDP live-view stream while remote control is on. */
class LiveViewReceiver(private val network: Network?) {
    private val _frame = MutableStateFlow<LiveFrame?>(null)
    val frame: StateFlow<LiveFrame?> = _frame

    private val _status = MutableStateFlow<Map<String, String>>(emptyMap())
    val status: StateFlow<Map<String, String>> = _status

    private var job: Job? = null

    /** Set while the histogram overlay is visible. */
    @Volatile var computeHistogram = false

    /** Uptime of the last good frame, for the watchdog. */
    @Volatile var lastFrameAt = 0L
        private set

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) { receive() }
    }

    fun stop() {
        job?.cancel()
        job = null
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

            while (isActive) {
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                val frame = assembler.accept(packet.data, packet.length) ?: continue
                if (frame.status.isNotEmpty()) _status.value = frame.status
                val bitmap = BitmapFactory.decodeByteArray(frame.jpeg, 0, frame.jpeg.size, options) ?: continue
                val now = SystemClock.uptimeMillis()
                if (last != 0L) {
                    val instant = 1000f / (now - last).coerceAtLeast(1)
                    fps = if (fps == 0f) instant else fps * 0.9f + instant * 0.1f
                }
                last = now
                lastFrameAt = now
                val histogram = if (computeHistogram) luminanceHistogram(bitmap) else null
                _frame.value = LiveFrame(bitmap, now, fps, histogram)
            }
        } catch (e: Exception) {
            if (isActive) Log.w("M1Live", "live view stopped", e)
        } finally {
            socket.close()
        }
    }
}
