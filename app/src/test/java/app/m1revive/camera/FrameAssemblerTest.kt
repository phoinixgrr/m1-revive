package app.m1revive.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FrameAssemblerTest {

    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1, 2, 3, 4, 5, 0xFF.toByte(), 0xD9.toByte())

    private fun body(status: String = """{"BatteryLevel":"80","ISOSetting":"Auto","ISOAutoValue":"400"}"""): ByteArray {
        val header = ByteArray(M1.FRAME_HEADER_SIZE)
        status.toByteArray().copyInto(header)
        return header + jpeg
    }

    private fun packets(frameId: Int, data: ByteArray, chunk: Int): List<ByteArray> {
        val parts = data.toList().chunked(chunk).map { it.toByteArray() }
        return parts.mapIndexed { i, p -> int(frameId) + int(parts.size) + int(i) + p }
    }

    private fun int(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

    @Test fun reassemblesSmallPacketFrame() {
        val a = FrameAssembler()
        val ps = packets(7, body(), 500)
        ps.dropLast(1).forEach { assertNull(a.accept(it, it.size)) }
        val frame = a.accept(ps.last(), ps.last().size)
        assertNotNull(frame)
        frame!!
        assertArrayEquals(jpeg, frame.jpeg)
        assertEquals("80", frame.status["BatteryLevel"])
        assertEquals("400", frame.status["ISOAutoValue"])
    }

    @Test fun dropsFrameWithMissingPacketAndRecoversOnNext() {
        val a = FrameAssembler()
        val broken = packets(1, body(), 500)
        broken.forEachIndexed { i, p -> if (i != 1) assertNull(a.accept(p, p.size)) }
        val good = packets(2, body(), 500)
        var out: FrameAssembler.Frame? = null
        good.forEach { out = a.accept(it, it.size) ?: out }
        assertArrayEquals(jpeg, out!!.jpeg)
    }

    @Test fun acceptsRtpFramedSingleDatagram() {
        val rtp = ByteArray(12).also { it[0] = 0x80.toByte(); it[1] = 26; it[4] = 0x7F; it[5] = 0x11 }
        val packet = rtp + body()
        val frame = FrameAssembler().accept(packet, packet.size)
        assertArrayEquals(jpeg, frame!!.jpeg)
        assertEquals("Auto", frame.status["ISOSetting"])
    }

    @Test fun badStatusIsIgnored() {
        val packet = packets(3, body("garbage"), 5000).single()
        val frame = FrameAssembler().accept(packet, packet.size)
        assertEquals(emptyMap<String, String>(), frame!!.status)
    }
}
