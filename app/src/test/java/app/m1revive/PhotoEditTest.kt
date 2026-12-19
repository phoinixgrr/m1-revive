package app.m1revive

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class PhotoEditTest {

    @Test fun noEditIsIdentityMatrix() {
        assertArrayEquals(PhotoEdit.identity(), PhotoEdit().colorMatrix(), 1e-6f)
        assertTrue(PhotoEdit().isIdentity)
    }

    @Test fun blackAndWhiteMakesChannelsEqual() {
        val m = PhotoEdit(blackAndWhite = true).colorMatrix()
        // every output row weighs r,g,b identically
        for (row in 0 until 3) assertArrayEquals(m.copyOfRange(0, 3), m.copyOfRange(row * 5, row * 5 + 3), 1e-6f)
    }

    @Test fun brightnessIsAnOffset() {
        val m = PhotoEdit(brightness = 0.5f).colorMatrix()
        assertEquals(40f, m[4], 1e-4f)
        assertEquals(1f, m[0], 1e-6f)
    }

    @Test fun concatAppliesRightThenLeft() {
        val brighten = floatArrayOf(1f, 0f, 0f, 0f, 10f, 0f, 1f, 0f, 0f, 10f, 0f, 0f, 1f, 0f, 10f, 0f, 0f, 0f, 1f, 0f)
        val double = floatArrayOf(2f, 0f, 0f, 0f, 0f, 0f, 2f, 0f, 0f, 0f, 0f, 0f, 2f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
        // brighten first, then double: (x + 10) * 2 = 2x + 20
        val m = PhotoEdit.concat(double, brighten)
        assertEquals(2f, m[0], 1e-6f)
        assertEquals(20f, m[4], 1e-6f)
    }

    @Test fun squareCropOfLandscapeIsCenteredAndMovable() {
        val e = PhotoEdit(crop = CropAspect.SQUARE)
        assertArrayEquals(intArrayOf(800, 0, 3200, 2400), e.cropRect(4000, 2400))
        assertArrayEquals(intArrayOf(0, 0, 2400, 2400), e.copy(cropPosition = 0f).cropRect(4000, 2400))
        assertTrue(e.cropMovesHorizontally(4000, 2400))
        assertFalse(PhotoEdit(crop = CropAspect.WIDE).cropMovesHorizontally(4000, 3000))
    }

    @Test fun cameraTimestampsAreLocalWallClock() {
        val athens = TimeZone.getTimeZone("Europe/Athens") // UTC+2 in December
        // Camera says 12:00 "UTC" meaning 12:00 local -> 10:00Z
        assertEquals(1_766_145_600_000L - 7_200_000L, PhotoStore.cameraToUtcMillis(1_766_145_600L, athens))
    }
}
