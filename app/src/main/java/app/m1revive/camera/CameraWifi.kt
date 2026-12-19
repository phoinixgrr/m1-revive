package app.m1revive.camera

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeout

private const val TAG = "M1Wifi"

/**
 * Joins the camera's access point the way Android 10+ wants local-only device networks joined:
 * a network request with a specifier. Android shows a one-tap "Connect" sheet (remembered after the
 * first time), never asks for a password, and keeps the phone's internet on mobile data.
 *
 * The whole app process is then bound to the camera network, so plain sockets and HTTP reach
 * 192.168.0.10 instead of being routed to mobile data.
 */
class CameraWifi(context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private var callback: ConnectivityManager.NetworkCallback? = null

    private val _lost = MutableStateFlow(false)
    val lost: StateFlow<Boolean> = _lost

    var network: Network? = null
        private set

    suspend fun join(creds: WifiCredentials, timeoutMs: Long = 60_000): Network {
        release()
        _lost.value = false
        val available = CompletableDeferred<Network>()
        val specifier = WifiNetworkSpecifier.Builder()
            .setSsid(creds.ssid)
            .setWpa2Passphrase(creds.passphrase)
            .build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) {
                Log.i(TAG, "camera network available: $n")
                available.complete(n)
            }

            override fun onUnavailable() {
                available.completeExceptionally(IllegalStateException("Couldn't join the camera's Wi-Fi"))
            }

            override fun onLost(n: Network) {
                Log.i(TAG, "camera network lost: $n")
                if (n == network) _lost.value = true
            }
        }
        callback = cb
        cm.requestNetwork(request, cb)
        val n = try {
            withTimeout(timeoutMs) { available.await() }
        } catch (e: Throwable) {
            release()
            throw e
        }
        network = n
        cm.bindProcessToNetwork(n)
        return n
    }

    /** Leaving the request is what disconnects the phone from the camera. */
    fun release() {
        cm.bindProcessToNetwork(null)
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        callback = null
        network = null
    }
}
