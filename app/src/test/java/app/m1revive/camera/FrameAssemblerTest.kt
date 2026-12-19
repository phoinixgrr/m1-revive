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

    private fun FrameAssembler.feed(ps: List<ByteArray>): List<FrameAssembler.Frame> =
        ps.mapNotNull { accept(it, it.size) }

    @Test fun reassemblesOutOfOrderPackets() {
        val ps = packets(5, body(), 300)
        val shuffled = listOf(ps[2], ps[0], ps.last()) + ps.subList(3, ps.size - 1) + ps[1]
        val out = FrameAssembler().feed(shuffled)
        assertEquals(1, out.size)
        assertArrayEquals(jpeg, out.single().jpeg)
    }

    @Test fun interleavedFramesBothComplete() {
        val a = packets(10, body(), 700)
        val b = packets(11, body(), 700)
        val mixed = a.zip(b).flatMap { (x, y) -> listOf(x, y) }
        val out = FrameAssembler().feed(mixed)
        assertEquals(2, out.size)
    }

    @Test fun latePacketOfShownFrameIsIgnored() {
        val a = packets(20, body(), 700)
        val b = packets(21, body(), 700)
        val asm = FrameAssembler()
        // Frame 21 completes first; frame 20's packets arriving afterwards must not yield a frame.
        assertEquals(1, asm.feed(b).size)
        assertEquals(0, asm.feed(a).size)
    }

    @Test fun recoversWhenCameraRestartsNumbering() {
        val asm = FrameAssembler()
        assertEquals(1, asm.feed(packets(5_000, body(), 700)).size)
        var shown = 0
        for (id in 1..400) shown += asm.feed(packets(id, body(), 700)).size
        assertEquals(true, shown > 300)
    }
}
