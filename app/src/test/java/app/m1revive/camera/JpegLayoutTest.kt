package app.m1revive.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Fixtures: a 64x32 gradient made with `cjpeg -sample 2x1`, with and without `-restart 1` (one MCU row). */
class JpegLayoutTest {
    private fun fixture(name: String) = javaClass.classLoader!!.getResourceAsStream("jpeg/$name")!!.readBytes()

    @Test fun readsRestartInterval() {
        val l = JpegLayout.parse(fixture("restart_rows.jpg"))!!
        assertEquals(64, l.width)
        assertEquals(32, l.height)
        assertEquals(listOf("2x1", "1x1", "1x1"), l.sampling)
        assertEquals(4, l.restartInterval) // 64 px / 16 px MCUs = 4 MCUs per row
        assertEquals(3, l.restartMarkers) // 4 MCU rows of 8 px, a marker between each
    }

    @Test fun noRestartMarkers() {
        val l = JpegLayout.parse(fixture("no_restart.jpg"))!!
        assertEquals(0, l.restartInterval)
        assertEquals(0, l.restartMarkers)
    }

    @Test fun rejectsNonJpeg() {
        assertNull(JpegLayout.parse(byteArrayOf(1, 2, 3, 4, 5)))
    }
}
