package app.m1revive.camera

import android.content.Context
import android.net.Network
import android.util.Log
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlin.random.Random

private const val TAG = "M1Connect"

enum class ConnectStep(val text: String) {
    SEARCHING("Looking for your camera…"),
    BLUETOOTH("Connecting over Bluetooth…"),
    ACCEPT_ON_CAMERA("Press Accept on the camera screen"),
    AUTHENTICATING("Unlocking the camera…"),
    WIFI_ON("Turning on the camera's Wi-Fi…"),
    JOINING_WIFI("Joining the camera's Wi-Fi… tap Connect if Android asks"),
    STARTING("Almost there…"),
}

class PairingDeniedException : Exception("Pairing was declined on the camera")

/** Everything that stays open while you are connected. */
class CameraConnection(
    val link: GattLink,
    val wifi: CameraWifi,
    val network: Network,
    val http: CameraHttp,
    val firmware: FirmwareInfo,
    val lens: String?,
    val ssid: String,
    val cameraName: String?,
) {
    fun close() {
        link.close()
        wifi.release()
    }
}

class CameraConnector(private val context: Context, private val store: PairingStore) {
    private val scanner = CameraScanner(context)

    val isBluetoothOn: Boolean get() = scanner.isBluetoothOn

    suspend fun connect(onStep: (ConnectStep) -> Unit): CameraConnection {
        val saved = store.load()
        var link = openLink(saved, onStep)
        try {
            val firmware = FirmwareInfo.parse(link.readText(M1.FIRMWARE_INFO))
            Log.i(TAG, "firmware $firmware")
            val name = saved?.takeIf { it.address == link.address }?.name

            onStep(ConnectStep.AUTHENTICATING)
            var pairing = saved?.takeIf { it.address == link.address }
            if (pairing != null && !startSession(link, firmware, pairing)) {
                // Someone else (e.g. the old YI app) paired since: the camera keeps only one phone.
                Log.i(TAG, "saved pairing rejected, pairing again")
                pairing = null
                store.clear()
                delay(300)
                if (link.disconnected.value) {
                    link.close()
                    link = openLink(saved, onStep)
                }
            }
            if (pairing == null) {
                pairing = pair(link, firmware, name, onStep)
                onStep(ConnectStep.AUTHENTICATING)
                if (!startSession(link, firmware, pairing)) throw BleException("The camera rejected the new pairing")
            }

            var lens: String? = null
            if (link.hasCharacteristic(M1.CAMERA_EVENT)) {
                link.enableNotifications(M1.CAMERA_EVENT)
                if (link.hasCharacteristic(M1.LENS_INFO)) link.enableNotifications(M1.LENS_INFO)
                val lensInfo = coroutineScope {
                    val waiter = async(start = CoroutineStart.UNDISPATCHED) {
                        runCatching {
                            withTimeout(1_500) { link.notifications.first { it.first == M1.LENS_INFO } }
                        }.getOrNull()
                    }
                    link.write(M1.SESSION_MODE, "3")
                    waiter.await()
                }
                // "3,1,1.1,LUMIX G 25/F1.7": status, AF flag, lens firmware, lens name
                lens = lensInfo?.let { M1.ascii(it.second).split(",").getOrNull(3)?.trim() }?.takeIf { it.isNotEmpty() }
            }

            val creds = WifiCredentials.parse(link.readText(M1.WIFI_CREDENTIALS))
                ?: throw BleException("The camera didn't share its Wi-Fi details")

            onStep(ConnectStep.WIFI_ON)
            if (link.write(M1.WIFI_SWITCH, "ON") != 0) throw BleException("The camera refused to turn on Wi-Fi")
            runCatching { link.write(M1.SYNC_TIME, M1.localClockSeconds().toString()) }

            onStep(ConnectStep.JOINING_WIFI)
            val wifi = CameraWifi(context)
            val network = joinWithRetry(wifi, creds)

            onStep(ConnectStep.STARTING)
            val http = CameraHttp(network)
            waitForHttp(http)
            // Bluetooth and the camera's 2.4 GHz Wi-Fi share a radio: with the BLE link open, live
            // view stalled to 1-2 fps every few seconds. The camera keeps Wi-Fi up without it, and
            // the session ending is noticed as the camera's Wi-Fi going away.
            link.close()
            return CameraConnection(link, wifi, network, http, firmware, lens, creds.ssid, pairing.name)
        } catch (e: Throwable) {
            link.close()
            throw e
        }
    }

    fun forget() = store.clear()

    /** Waits until the paired camera is switched on nearby. Returns at once if none is paired. */
    suspend fun waitForSavedCamera() {
        val saved = store.load() ?: return
        scanner.waitFor(saved.address)
    }

    private suspend fun openLink(saved: Pairing?, onStep: (ConnectStep) -> Unit): GattLink {
        var lastError: Throwable? = null
        // Known camera: connect straight to its address, no scan needed.
        saved?.let { p ->
            scanner.deviceFor(p.address)?.let { device ->
                onStep(ConnectStep.BLUETOOTH)
                repeat(2) {
                    try {
                        return GattLink.connect(context, device, timeoutMs = 8_000)
                    } catch (e: Throwable) {
                        lastError = e
                        delay(400)
                    }
                }
            }
        }
        onStep(ConnectStep.SEARCHING)
        val found = scanner.findCamera()
        onStep(ConnectStep.BLUETOOTH)
        repeat(3) {
            try {
                return GattLink.connect(context, found.device)
            } catch (e: Throwable) {
                lastError = e
                delay(600) // GATT error 133 is common on the first try
            }
        }
        throw lastError ?: BleException("Couldn't connect over Bluetooth")
    }

    private suspend fun pair(
        link: GattLink,
        firmware: FirmwareInfo,
        name: String?,
        onStep: (ConnectStep) -> Unit,
    ): Pairing = coroutineScope {
        link.enableNotifications(M1.PAIR_RESULT)
        val key = Random.nextInt(0, 99_999).toString()
        val answer = async(start = CoroutineStart.UNDISPATCHED) {
            link.notifications.first { it.first == M1.PAIR_RESULT }
        }
        onStep(ConnectStep.ACCEPT_ON_CAMERA)
        link.write(M1.PAIR_REQUEST, M1.pairRequest(firmware.protocol, key))
        val token = M1.ascii(withTimeout(90_000) { answer.await() }.second)
        if (token.isEmpty()) throw PairingDeniedException()
        Pairing(link.address, name, key, token).also(store::save)
    }

    private suspend fun startSession(link: GattLink, firmware: FirmwareInfo, p: Pairing): Boolean =
        link.write(M1.START_SESSION, M1.sessionRequest(firmware.protocol, p.key, p.token)) == 0

    private suspend fun joinWithRetry(wifi: CameraWifi, creds: WifiCredentials): Network {
        try {
            return wifi.join(creds, timeoutMs = 45_000)
        } catch (e: Throwable) {
            Log.w(TAG, "first Wi-Fi attempt failed, retrying", e)
        }
        delay(1_000)
        return wifi.join(creds, timeoutMs = 45_000)
    }

    /** The camera's web server needs a moment after its access point comes up. */
    private suspend fun waitForHttp(http: CameraHttp) {
        var last: Throwable? = null
        repeat(10) {
            try {
                http.status()
                return
            } catch (e: Throwable) {
                last = e
                delay(700)
            }
        }
        throw last ?: IllegalStateException("The camera isn't answering on Wi-Fi")
    }
}
