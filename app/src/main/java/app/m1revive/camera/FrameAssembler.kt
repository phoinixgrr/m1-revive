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
class FrameAssembler(maxFrameBytes: Int = 1 shl 20) {
    private val buffer = ByteArray(maxFrameBytes)
    private var length = 0
    private var frameId = -1
    private var lastPacket = -1
    private var valid = false

    /** Returns a complete frame body, or null if more packets are needed. */
    fun accept(packet: ByteArray, size: Int): Frame? {
        if (size < 12) return null
        val id = int32(packet, 0)
        val count = int32(packet, 4)
        val index = int32(packet, 8)

        if (count <= 0 || count > 4096 || index < 0 || index >= count) {
            return fromRtp(packet, size)
        }

        if (id != frameId) {
            frameId = id
            length = 0
            lastPacket = -1
            valid = true
        }
        if (!valid) return null
        if (index != lastPacket + 1) {
            valid = false // a datagram was lost: drop this frame, the next one arrives in ~60 ms
            return null
        }
        val payload = size - 12
        if (length + payload > buffer.size) {
            valid = false
            return null
        }
        System.arraycopy(packet, 12, buffer, length, payload)
        length += payload
        lastPacket = index
        if (index != count - 1) return null
        valid = false
        return split(buffer, 0, length)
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

    class Frame(val status: Map<String, String>, val jpeg: ByteArray)

    companion object {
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
