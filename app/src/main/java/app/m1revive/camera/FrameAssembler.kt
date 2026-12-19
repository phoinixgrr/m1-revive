package app.m1revive.camera

import org.json.JSONObject

/**
 * Rebuilds live-view frames from UDP datagrams.
 *
 * Firmware 3.2+ ("small packet" mode) splits each frame into datagrams with a 12-byte big-endian
 * header: frame id, number of packets in the frame, packet index. Older firmware sends one
 * RTP-framed datagram per frame. Either way the frame body is a 2048-byte NUL-padded JSON status
 * block followed by an 800x600 JPEG.
 */
class FrameAssembler(private val maxFrameBytes: Int = 1 shl 20, private val inFlight: Int = 4) {
    /** One frame being collected: its datagram payloads by packet index. */
    private class Pending(val id: Int, count: Int) {
        val parts = arrayOfNulls<ByteArray>(count)
        var received = 0
        var bytes = 0
    }

    // Wi-Fi delivers datagrams out of order now and then, so several frames are collected at once
    // and a packet is placed by its index. Frames older than the last one shown are dropped.
    private val pending = ArrayDeque<Pending>()
    private var lastDelivered: Int? = null
    private var stale = 0
    private var newestId: Int? = null

    // Counters for the live-view stats log. [sent]: frames the camera numbered, so frames lost on
    // the way can be told apart from frames it never sent.
    var packets = 0; var completed = 0; var gapDrops = 0; var partials = 0; var lastCount = 0; var sent = 0

    /** Returns a complete frame body, or null if more packets are needed. */
    fun accept(packet: ByteArray, size: Int): Frame? {
        if (size < 12) return null
        val id = int32(packet, 0)
        val count = int32(packet, 4)
        val index = int32(packet, 8)

        if (count <= 0 || count > 4096 || index < 0 || index >= count) {
            return fromRtp(packet, size)
        }
        packets++
        val last = lastDelivered
        if (last != null && id - last <= 0) {
            // A late packet of a frame already shown or skipped. Many in a row mean the camera
            // restarted its frame numbering, so start over.
            if (++stale < 200) return null
            pending.clear()
            lastDelivered = null
            newestId = null
        }
        stale = 0
        val newest = newestId
        if (newest == null || id - newest > 0) {
            sent += if (newest == null || id - newest > 1_000) 1 else id - newest
            newestId = id
        }

        var frame = pending.firstOrNull { it.id == id }
        if (frame == null) {
            if (pending.size >= inFlight) {
                pending.removeFirst()
                gapDrops++
            }
            frame = Pending(id, count).also { pending.addLast(it) }
            lastCount = count
        }
        if (index >= frame.parts.size || frame.parts[index] != null) return null
        val payload = size - 12
        if (frame.bytes + payload > maxFrameBytes) return null
        frame.parts[index] = packet.copyOfRange(12, size)
        frame.received++
        frame.bytes += payload
        if (frame.received < frame.parts.size) return partialBefore(frame)

        // Complete: drop it and every older frame still waiting for packets.
        while (true) {
            val f = pending.removeFirst()
            if (f === frame) break
            gapDrops++
        }
        lastDelivered = id
        stale = 0
        completed++
        val body = ByteArray(frame.bytes)
        var at = 0
        for (p in frame.parts) {
            p!!.copyInto(body, at)
            at += p.size
        }
        return split(body, 0, body.size)
    }

    /**
     * The camera sends frames one after another, so once a newer frame is well under way, an
     * older one still missing a packet has lost it. Its packets up to the first gap still decode
     * to the top of the picture; hand that out rather than skip the frame.
     */
    private fun partialBefore(newer: Pending): Frame? {
        if (newer.received < PARTIAL_AFTER_PACKETS) return null
        val old = pending.firstOrNull() ?: return null
        if (old === newer) return null
        var n = 0
        var bytes = 0
        while (n < old.parts.size) {
            val p = old.parts[n] ?: break
            bytes += p.size
            n++
        }
        // Drop it and anything else older than [newer]; it can't complete any more.
        while (pending.first() !== newer) pending.removeFirst()
        lastDelivered = old.id
        if (bytes < M1.FRAME_HEADER_SIZE + MIN_PARTIAL_JPEG) {
            gapDrops++
            return null
        }
        partials++
        val body = ByteArray(bytes + 2)
        var at = 0
        for (i in 0 until n) {
            old.parts[i]!!.copyInto(body, at)
            at += old.parts[i]!!.size
        }
        body[at] = 0xFF.toByte() // end-of-image marker so the decoder stops cleanly
        body[at + 1] = 0xD9.toByte()
        return split(body, 0, body.size)?.let { Frame(it.status, it.jpeg, partial = true) }
    }

    private fun fromRtp(packet: ByteArray, size: Int): Frame? {
        if (((packet[0].toInt() and 0xFF) ushr 6) != 2) return null // not RTP version 2 either
        val csrc = packet[0].toInt() and 0x0F
        val extension = (packet[0].toInt() shr 4) and 1
        var offset = 12 + csrc * 4
        if (extension == 1 && size >= offset + 4) {
            val words = ((packet[offset + 2].toInt() and 0xFF) shl 8) or (packet[offset + 3].toInt() and 0xFF)
            offset += 4 + words * 4
        }
        if (offset >= size) return null
        return split(packet, offset, size - offset)
    }

    private fun split(data: ByteArray, start: Int, len: Int): Frame? {
        if (len <= M1.FRAME_HEADER_SIZE + 4) return null
        val status = parseStatus(data, start, M1.FRAME_HEADER_SIZE)
        val jpegStart = start + M1.FRAME_HEADER_SIZE
        return Frame(status, data.copyOfRange(jpegStart, start + len))
    }

    /** [partial]: only the top of the picture is valid (a packet was lost). */
    class Frame(val status: Map<String, String>, val jpeg: ByteArray, val partial: Boolean = false)

    companion object {
        private const val PARTIAL_AFTER_PACKETS = 3
        private const val MIN_PARTIAL_JPEG = 4096

        fun int32(b: ByteArray, o: Int): Int =
            ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
                ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)

        fun parseStatus(data: ByteArray, start: Int, len: Int): Map<String, String> {
            var end = start
            while (end < start + len && data[end] != 0.toByte()) end++
            val text = String(data, start, end - start, Charsets.UTF_8).trim()
            if (!text.startsWith("{")) return emptyMap()
            return runCatching {
                val o = JSONObject(text)
                o.keys().asSequence().associateWith { o.optString(it) }
            }.getOrDefault(emptyMap())
        }
    }
}
