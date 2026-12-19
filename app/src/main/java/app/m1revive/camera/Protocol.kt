package app.m1revive.camera

import java.util.TimeZone
import java.util.UUID
import java.util.zip.CRC32

/**
 * Wire-level facts about the YI M1 (firmware 2.2+ / 3.x), as documented by the community:
 * bullbin/xiaoyi_m1_re_liveview, Qgrade's command notes and protyposis' firmware tools.
 * See docs/PROTOCOL.md.
 */
object M1 {
    const val CAMERA_IP = "192.168.0.10"
    const val LIVE_VIEW_PORT = 54321

    /** Size of the JSON status block that precedes the JPEG in every live-view frame. */
    const val FRAME_HEADER_SIZE = 2048

    private fun uuid(short: String): UUID = UUID.fromString("41106d$short-25ad-477b-a884-5038b6de4649")

    val SERVICE: UUID = uuid("d9")
    val PAIR_REQUEST: UUID = uuid("a0")
    val FIRMWARE_INFO: UUID = uuid("a2")
    val START_SESSION: UUID = uuid("a4")
    val WIFI_SWITCH: UUID = uuid("a5")
    val WIFI_CREDENTIALS: UUID = uuid("a6")
    val PAIR_RESULT: UUID = uuid("a7")
    val SYNC_TIME: UUID = uuid("ac")
    val SESSION_MODE: UUID = uuid("ad")
    val LENS_INFO: UUID = uuid("ae")
    val CAMERA_EVENT: UUID = uuid("af")
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    fun pairRequest(protocol: Int, key: String) = "$protocol,$key,android"

    /** The session proof is CRC32 over "1" + key + token, sent as an unsigned decimal. */
    fun sessionRequest(protocol: Int, key: String, token: String): String {
        val crc = CRC32()
        crc.update(("1$key$token").toByteArray(Charsets.US_ASCII))
        return "$protocol,$key,${crc.value}"
    }

    /** The camera has no time zone setting: it wants local wall-clock seconds. */
    fun localClockSeconds(nowMillis: Long = System.currentTimeMillis(), zone: TimeZone = TimeZone.getDefault()): Long =
        (nowMillis + zone.getOffset(nowMillis)) / 1000

    /** BLE values are ASCII, often padded with NULs. */
    fun ascii(bytes: ByteArray): String = String(bytes, Charsets.US_ASCII).trimEnd('\u0000', ' ', '\n', '\r')
}

data class FirmwareInfo(val protocol: Int, val body: String, val variant: String, val lens: String) {
    val isInternational: Boolean
        get() = (variant.ifEmpty { body }) == "M1INT"

    companion object {
        /** "protocol,body,variant[,lens]", e.g. "1,3.2,M1INT,1.1". */
        fun parse(raw: String): FirmwareInfo {
            val p = raw.split(",")
            return FirmwareInfo(
                protocol = p.getOrNull(0)?.trim()?.toIntOrNull() ?: 1,
                body = p.getOrNull(1)?.trim().orEmpty(),
                variant = p.getOrNull(2)?.trim().orEmpty(),
                lens = p.getOrNull(3)?.trim().orEmpty(),
            )
        }
    }
}

/** Wi-Fi details the camera hands out over BLE: "SSID,passphrase". */
data class WifiCredentials(val ssid: String, val passphrase: String) {
    companion object {
        fun parse(raw: String): WifiCredentials? {
            val p = raw.split(",")
            if (p.size < 2 || p[0].isBlank() || p[1].isBlank()) return null
            return WifiCredentials(p[0].trim(), p[1].trim())
        }
    }
}

/** A camera-initiated BLE event, "ac,<code>". Codes 3, 7, 8, 9 all mean the remote session ended. */
object CameraEvent {
    fun endsSession(raw: String): Boolean {
        val p = raw.split(",")
        return p.size > 1 && p[0] == "ac" && p[1].trim() in setOf("3", "7", "8", "9")
    }
}

/**
 * Remote-control settings: HTTP command, its parameter key, the key in the live-view status block,
 * and the values the camera accepts.
 */
enum class CameraSetting(
    val label: String,
    val command: String,
    val param: String,
    val statusKey: String,
    val options: List<String>,
) {
    MODE("Mode", "RCSwitchDialMode", "DialMode", "ExposureMode", listOf("Auto", "P", "A", "S", "M")),
    SHUTTER("Shutter", "RCShutterSpeedSet", "ShutterSpeed", "ShutterSpeed", Values.shutter),
    APERTURE("Aperture", "RCFNSet", "Fnumber", "Fnumber", Values.aperture),
    ISO("ISO", "RCISOSet", "ISO", "ISOSetting",
        listOf("Auto", "100", "200", "400", "800", "1600", "3200", "6400", "12800", "25600")),
    EV("EV", "RCEVSet", "EV", "EV", Values.ev),
    WB("White balance", "RCWBSet", "WB", "WB", Values.whiteBalance),
    FOCUS("Focus", "RCFocusModeSet", "FocusMode", "FocusMode", listOf("S-AF", "C-AF", "MF")),
    DRIVE("Drive", "RCDriveModeSet", "DriveMode", "DriveMode", listOf("Single", "Continuous", "2SDelay", "10SDelay")),
    METERING("Metering", "RCMeteringModeSet", "MeteringMode", "MeteringMode", listOf("Multi", "CenterWeighted", "Spot")),
    FORMAT("Format", "RCFileFormatSet", "FileFormat", "FileFormat",
        listOf("JPG-L", "JPG-M", "JPG-S", "RAWJ-L", "RAWJ-M", "RAWJ-S", "RAW")),
    SIZE("Size", "RCImageQualitySet", "ImageQuality", "ImageQuality", listOf("20", "16", "8", "3", "VGA", "50")),
    ASPECT("Aspect", "RCImageAspect", "ImageAspect", "ImageAspect", listOf("4:3", "3:2", "16:9", "1:1")),
    COLOR("Color", "RCChooseColorMode", "ColorMode", "ColorMode",
        listOf("Standard", "Portrait", "Vivid", "NaturalBW", "HContrastBW"));

    /** Whether the camera lets you change this setting in the given exposure mode. */
    fun editableIn(mode: String?): Boolean = when (this) {
        SHUTTER -> mode == "S" || mode == "M"
        APERTURE -> mode == "A" || mode == "M"
        EV -> mode == "P" || mode == "A" || mode == "S"
        ISO, WB, METERING -> mode != "Auto"
        else -> true
    }

    /** Options for this setting, narrowed by what the mounted lens reports (aperture range). */
    fun optionsFor(status: Map<String, String>): List<String> {
        if (this != APERTURE) return options
        val min = status["FnumberMin"]?.toFloatOrNull() ?: return options
        val max = status["FnumberMax"]?.toFloatOrNull() ?: return options
        if (min <= 0f || max < min) return options
        return options.filter { v -> v.toFloat().let { it >= min - 0.01f && it <= max + 0.01f } }
    }

    /** A shorter form of [pretty] for small tiles. */
    fun short(value: String?): String = when (this) {
        MODE -> when (value) { "A" -> "Aperture"; "S" -> "Shutter"; else -> pretty(value) }
        FORMAT -> pretty(value).replace("RAW+JPG ", "R+J ")
        WB -> if (value == "Incandescent") "Tungsten" else pretty(value)
        else -> pretty(value)
    }

    /** One line saying what a mode does, for the mode menu. */
    fun hint(value: String): String? = if (this != MODE) null else when (value) {
        "Auto" -> "The camera decides everything"
        "P" -> "Camera picks shutter and aperture, you keep control of the rest"
        "A" -> "You pick the aperture (blur), the camera picks the shutter"
        "S" -> "You pick the shutter (motion), the camera picks the aperture"
        "M" -> "You set aperture, shutter and ISO yourself"
        else -> null
    }

    fun pretty(value: String?): String {
        if (value.isNullOrEmpty()) return "–"
        return when (this) {
            MODE -> when (value) {
                "Auto" -> "Auto"; "P" -> "Program"; "A" -> "Aperture priority"
                "S" -> "Shutter priority"; "M" -> "Manual"; else -> value
            }
            APERTURE -> "f/$value"
            EV -> if (value.startsWith("-") || value == "0.0") value else "+$value"
            SIZE -> if (value == "VGA") "VGA" else "$value MP"
            WB -> if (value.all { it.isDigit() }) "${value}K" else value
            DRIVE -> when (value) {
                "2SDelay" -> "2 s timer"; "10SDelay" -> "10 s timer"; else -> value
            }
            METERING -> if (value == "CenterWeighted") "Center" else value
            COLOR -> when (value) {
                "NaturalBW" -> "B&W"; "HContrastBW" -> "B&W contrast"; else -> value
            }
            FORMAT -> value.replace("RAWJ-", "RAW+JPG ").replace("JPG-", "JPG ")
            else -> value
        }
    }
}

private object Values {
    val shutter = listOf(
        "60s", "50s", "40s", "30s", "25s", "20s", "15s", "13s", "10s", "8s", "6s", "5s", "4s", "3.2s", "2.5s",
        "2s", "1.6s", "1.3s", "1s", "1/1.3s", "1/1.6s", "1/2s", "1/2.5s", "1/3s", "1/4s", "1/5s", "1/6s", "1/8s",
        "1/10s", "1/13s", "1/15s", "1/20s", "1/25s", "1/30s", "1/40s", "1/50s", "1/60s", "1/80s", "1/100s",
        "1/125s", "1/160s", "1/200s", "1/250s", "1/320s", "1/400s", "1/500s", "1/640s", "1/800s", "1/1000s",
        "1/1250s", "1/1600s", "1/2000s", "1/2500s", "1/3200s", "1/4000s",
    )
    val aperture = listOf(
        "1.0", "1.2", "1.4", "1.7", "1.8", "2.0", "2.2", "2.5", "2.8", "3.2", "3.5", "4.0", "4.5", "5.0", "5.6",
        "6.3", "7.1", "8.0", "9.0", "10", "11", "13", "14", "16", "18", "20", "22", "25", "29", "32",
    )
    val ev = listOf(
        "-5.0", "-4.7", "-4.3", "-4.0", "-3.7", "-3.3", "-3.0", "-2.7", "-2.3", "-2.0", "-1.7", "-1.3", "-1.0",
        "-0.7", "-0.3", "0.0", "0.3", "0.7", "1.0", "1.3", "1.7", "2.0", "2.3", "2.7", "3.0", "3.3", "3.7", "4.0",
        "4.3", "4.7", "5.0",
    )
    val whiteBalance = listOf("Auto", "Sunny", "Cloudy", "Shadow", "Incandescent") +
        (2000..3000 step 50).map { it.toString() } +
        (3100..4000 step 100).map { it.toString() } +
        (4200..7000 step 200).map { it.toString() } +
        (7500..11500 step 500).map { it.toString() }
}
