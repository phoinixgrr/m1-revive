package app.m1revive.camera

/** The structure of a baseline JPEG, enough to tell whether a decoder can pick up again after lost data. */
data class JpegLayout(
    val width: Int,
    val height: Int,
    /** Sampling factors per component, as "HxV" strings (e.g. 2x1 for 4:2:2 luma). */
    val sampling: List<String>,
    /** MCUs between restart markers (DRI), or 0 when there are none. */
    val restartInterval: Int,
    /** Restart markers (FFD0-FFD7) found in the entropy-coded data. */
    val restartMarkers: Int,
    /** Offset of the first byte after the SOS header (start of entropy-coded data). */
    val scanStart: Int,
) {
    override fun toString() =
        "${width}x$height sampling=$sampling DRI=$restartInterval RST=$restartMarkers scanStart=$scanStart"

    companion object {
        /** Reads the markers of [jpeg]; null if it is not a JPEG we understand. */
        fun parse(jpeg: ByteArray, length: Int = jpeg.size): JpegLayout? {
            if (length < 4 || jpeg[0] != 0xFF.toByte() || jpeg[1] != 0xD8.toByte()) return null
            var i = 2
            var width = 0
            var height = 0
            var sampling = emptyList<String>()
            var dri = 0
            while (i + 4 <= length) {
                if (jpeg[i] != 0xFF.toByte()) return null
                val marker = jpeg[i + 1].toInt() and 0xFF
                if (marker == 0xFF) { i++; continue } // fill byte
                val segLen = ((jpeg[i + 2].toInt() and 0xFF) shl 8) or (jpeg[i + 3].toInt() and 0xFF)
                val body = i + 4
                when (marker) {
                    0xC0, 0xC1, 0xC2 -> {
                        height = ((jpeg[body + 1].toInt() and 0xFF) shl 8) or (jpeg[body + 2].toInt() and 0xFF)
                        width = ((jpeg[body + 3].toInt() and 0xFF) shl 8) or (jpeg[body + 4].toInt() and 0xFF)
                        val n = jpeg[body + 5].toInt() and 0xFF
                        sampling = (0 until n).map {
                            val f = jpeg[body + 6 + it * 3 + 1].toInt() and 0xFF
                            "${f shr 4}x${f and 0xF}"
                        }
                    }
                    0xDD -> dri = ((jpeg[body].toInt() and 0xFF) shl 8) or (jpeg[body + 1].toInt() and 0xFF)
                    0xDA -> {
                        val scanStart = i + 2 + segLen
                        var rst = 0
                        var j = scanStart
                        while (j + 1 < length) {
                            if (jpeg[j] == 0xFF.toByte()) {
                                val m = jpeg[j + 1].toInt() and 0xFF
                                if (m in 0xD0..0xD7) rst++
                                if (m != 0x00) j++ // skip the marker byte; FF00 is a stuffed data byte
                            }
                            j++
                        }
                        return JpegLayout(width, height, sampling, dri, rst, scanStart)
                    }
                }
                i += 2 + segLen
            }
            return null
        }
    }
}
