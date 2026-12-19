package app.m1revive.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class ProtocolTest {

    @Test fun sessionProofMatchesZlibCrc32() {
        // python3 -c "import zlib;print(zlib.crc32(b'1'+b'4242'+b'TOKEN123'))" -> 1225525100
        assertEquals("1,4242,1225525100", M1.sessionRequest(1, "4242", "TOKEN123"))
    }

    @Test fun pairRequestFormat() {
        assertEquals("1,777,android", M1.pairRequest(1, "777"))
    }

    @Test fun firmwareInfoParsing() {
        val f = FirmwareInfo.parse("1,3.2,M1INT,1.1")
        assertEquals(1, f.protocol)
        assertEquals("3.2", f.body)
        assertTrue(f.isInternational)
        assertFalse(FirmwareInfo.parse("1,3.2,M1CN").isInternational)
    }

    @Test fun wifiCredentials() {
        assertEquals(WifiCredentials("YI_M1_a1b2c3", "12345678"), WifiCredentials.parse("YI_M1_a1b2c3,12345678"))
        assertNull(WifiCredentials.parse(""))
        assertNull(WifiCredentials.parse("YI_M1_x,"))
    }

    @Test fun asciiTrimsNulPadding() {
        assertEquals("abc", M1.ascii(byteArrayOf(97, 98, 99, 0, 0)))
    }

    @Test fun cameraEvents() {
        assertTrue(CameraEvent.endsSession("ac,7"))
        assertTrue(CameraEvent.endsSession("ac,3"))
        assertFalse(CameraEvent.endsSession("ac,1"))
        assertFalse(CameraEvent.endsSession("3,1,1.1,LUMIX G 25/F1.7"))
    }

    @Test fun localClockAddsZoneOffset() {
        val athens = TimeZone.getTimeZone("Europe/Athens") // UTC+2 in winter
        assertEquals(1_766_102_400L + 7_200, M1.localClockSeconds(1_766_102_400_000L, athens))
    }

    @Test fun jsonKeepsOrderAndDoesNotEscapeSlashes() {
        val json = Json.obj("command" to "GetFile", "path" to "/DCIM/100YICAM/P1.JPG", "resulotion" to "Thumbnail")
        assertEquals("""{"command":"GetFile","path":"/DCIM/100YICAM/P1.JPG","resulotion":"Thumbnail"}""", json)
        assertEquals("""{"command":"DeleteFile","file_list":["/a.JPG","/b.DNG"]}""",
            Json.obj("command" to "DeleteFile", "file_list" to listOf("/a.JPG", "/b.DNG")))
    }

    @Test fun queryEncodingMatchesOriginalApp() {
        assertEquals("{%22command%22:%22RCWBSet%22,%22WB%22:%22Auto%22}", Json.encodeForQuery("""{"command":"RCWBSet","WB":"Auto"}"""))
        assertEquals("%22a%20b%22", Json.encodeForQuery("\"a b\""))
    }

    @Test fun apertureOptionsFollowLens() {
        val opts = CameraSetting.APERTURE.optionsFor(mapOf("FnumberMin" to "1.7", "FnumberMax" to "16"))
        assertEquals("1.7", opts.first())
        assertEquals("16", opts.last())
    }

    @Test fun editableByMode() {
        assertTrue(CameraSetting.SHUTTER.editableIn("M"))
        assertFalse(CameraSetting.SHUTTER.editableIn("A"))
        assertTrue(CameraSetting.APERTURE.editableIn("A"))
        assertFalse(CameraSetting.EV.editableIn("M"))
    }

    @Test fun rawSibling() {
        assertEquals("/DCIM/100YICAM/PB040029.DNG", CameraFile("/DCIM/100YICAM/PB040029.JPG", "1", "rawJpeg").rawSibling)
        assertNull(CameraFile("/DCIM/100YICAM/PB040029.JPG", "1", "jpeg").rawSibling)
        assertNotNull(CameraFile("/x.DNG", "1", "raw").isRaw)
    }
}
