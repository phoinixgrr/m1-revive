package app.m1revive.camera

import android.net.Network
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

private const val TAG = "M1Http"

class CameraError(val code: Int, message: String) : IOException(message)

/** A photo on the camera's card, as listed by GetFileList. */
data class CameraFile(val path: String, val date: String, val type: String) {
    val name: String get() = path.substringAfterLast('/')
    val isRaw: Boolean get() = path.endsWith(".DNG", ignoreCase = true)

    /** JPEG entries shot as RAW+JPG have a sibling .DNG with the same name. */
    val rawSibling: String? get() =
        if (!isRaw && type.contains("raw", ignoreCase = true)) path.substringBeforeLast('.') + ".DNG" else null

    val epochSeconds: Long get() = date.toLongOrNull() ?: 0L
}

/**
 * The camera's HTTP API: GET http://192.168.0.10/?data={json}. The camera's tiny web server
 * handles one request at a time, so all calls are serialized.
 */
class CameraHttp(private val network: Network?) {
    private val lock = Mutex()

    suspend fun command(vararg params: Pair<String, Any>, timeoutMs: Int = 8_000): JSONObject =
        lock.withLock {
            withContext(Dispatchers.IO) {
                val name = params.firstOrNull()?.second
                val started = System.nanoTime()
                val conn = open(Json.obj(*params), timeoutMs)
                try {
                    val body = conn.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
                    val json = JSONObject(body.trim())
                    val code = json.optInt("code", 200)
                    Log.d(TAG, "$name -> $code in ${(System.nanoTime() - started) / 1_000_000} ms")
                    if (code != 200) throw CameraError(code, "Camera said no (code $code)")
                    json
                } catch (e: Exception) {
                    if (e !is CameraError) Log.w(TAG, "$name failed: $e")
                    throw e
                } finally {
                    conn.disconnect()
                }
            }
        }

    /** Streams a file. [sink] gets the body and its length (-1 if unknown). */
    suspend fun <T> download(vararg params: Pair<String, Any>, sink: (InputStream, Long) -> T): T =
        lock.withLock {
            withContext(Dispatchers.IO) {
                val conn = open(Json.obj(*params), 60_000)
                try {
                    if (conn.responseCode != 200) throw CameraError(conn.responseCode, "Download failed (${conn.responseCode})")
                    conn.inputStream.use { sink(it, conn.contentLengthLong) }
                } finally {
                    conn.disconnect()
                }
            }
        }

    private fun open(json: String, timeoutMs: Int): HttpURLConnection {
        val url = URL("http://${M1.CAMERA_IP}/?data=${Json.encodeForQuery(json)}")
        val conn = (network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
        conn.connectTimeout = 5_000
        conn.readTimeout = timeoutMs
        conn.useCaches = false
        conn.setRequestProperty("Connection", "close")
        return conn
    }

    // ---- Commands ----

    suspend fun status(): Map<String, String> = command("command" to "GetCameraStatus").optJSONObject("data").toStringMap()

    suspend fun startRemote() { command("command" to "RCStartRemoteCtl") }
    suspend fun stopRemote() { runCatching { command("command" to "RCStopRemoteCtl", timeoutMs = 3_000) } }
    suspend fun shoot() { command("command" to "RCDoShooting", timeoutMs = 15_000) }

    suspend fun set(setting: CameraSetting, value: String) {
        command("command" to setting.command, setting.param to value)
    }

    /**
     * How many autofocus runs this connection has made. On the M1 an autofocus run leaves the lens ring dead
     * in MF until the camera is restarted, so the app warns when MF follows one.
     */
    @Volatile var focusRuns = 0
        private set

    suspend fun autoFocus() {
        command("command" to "RCDoFocus", "Mode" to "Auto")
        focusRuns++
    }

    /** [x]/[y] are in the camera's 720x480 focus grid. */
    suspend fun focusAt(x: Int, y: Int) {
        command("command" to "RCDoFocus", "Mode" to "Manual", "Posx" to x.toString(), "Posy" to y.toString())
        focusRuns++
    }

    /**
     * Moves the focus by hand: [operation] is NearS, NearF, FarS or FarF (slow or fast step toward the
     * camera or the horizon). The lens is focus-by-wire, so this is how focus moves in MF mode.
     */
    suspend fun adjustManualFocus(operation: String) {
        command("command" to "RCMFAdjust", "Operation" to operation)
    }

    /** One page of the card. Ranges are inclusive. */
    suspend fun listFiles(start: Int, end: Int): List<CameraFile> {
        val json = command(
            "command" to "GetFileList",
            "range_start" to start.toString(),
            "range_end" to end.toString(),
            "filetype" to "all",
            timeoutMs = 30_000,
        )
        val arr = json.optJSONArray("data") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val path = o.optString("path").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            CameraFile(path, o.optString("date"), o.optString("filetype"))
        }
    }

    suspend fun fileInfo(path: String): Map<String, String> =
        command("command" to "GetFileInfo", "path" to path).optJSONObject("data").toStringMap()

    suspend fun delete(paths: List<String>) {
        command("command" to "DeleteFile", "file_list" to paths, timeoutMs = 30_000)
    }

    enum class Size(val wire: String) { THUMB("Thumbnail"), PREVIEW("MidThumb"), ORIGINAL("Original") }

    suspend fun fileBytes(file: CameraFile, size: Size, path: String = file.path): ByteArray =
        download("command" to "GetFile", "path" to path, "date" to file.date, "resulotion" to size.wire) { s, _ ->
            s.readBytes()
        }
}

private fun JSONObject?.toStringMap(): Map<String, String> {
    if (this == null) return emptyMap()
    return keys().asSequence().associateWith { optString(it) }
}

/**
 * Hand-rolled JSON: Android's JSONObject escapes "/" as "\/", which the camera's parser may not
 * understand, and key order matters ("command" first).
 */
object Json {
    fun obj(vararg params: Pair<String, Any>): String =
        params.joinToString(",", "{", "}") { (k, v) -> "${str(k)}:${value(v)}" }

    private fun value(v: Any): String = when (v) {
        is String -> str(v)
        is Number, is Boolean -> v.toString()
        is List<*> -> v.joinToString(",", "[", "]") { value(it ?: "") }
        else -> str(v.toString())
    }

    private fun str(s: String): String = buildString {
        append('"')
        for (ch in s) when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            else -> append(ch)
        }
        append('"')
    }

    /** Same escaping the original app's HTTP stack applied: only these characters are encoded. */
    fun encodeForQuery(json: String): String = buildString {
        for (ch in json) when (ch) {
            '%' -> append("%25")
            ' ' -> append("%20")
            '"' -> append("%22")
            '\'' -> append("%27")
            '<' -> append("%3C")
            '>' -> append("%3E")
            '#' -> append("%23")
            '+' -> append("%2B") // the camera's server reads a bare + as a space
            else -> append(ch)
        }
    }
}
