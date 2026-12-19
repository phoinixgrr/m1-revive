package app.m1revive.camera

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val TAG = "M1Ble"

class BleException(message: String) : Exception(message)

data class FoundCamera(val device: BluetoothDevice, val name: String?)

/** Finds an M1 that is switched on and advertising. */
@SuppressLint("MissingPermission")
class CameraScanner(context: Context) {
    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter

    val isBluetoothOn: Boolean get() = adapter?.isEnabled == true

    fun deviceFor(address: String): BluetoothDevice? =
        runCatching { adapter?.getRemoteDevice(address) }.getOrNull()

    suspend fun findCamera(timeoutMs: Long = 20_000): FoundCamera = withTimeout(timeoutMs) {
        val scanner = adapter?.bluetoothLeScanner ?: throw BleException("Bluetooth is off")
        suspendCancellableCoroutine { cont ->
            val callback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    if (!looksLikeM1(result) || !cont.isActive) return
                    runCatching { scanner.stopScan(this) }
                    cont.resume(FoundCamera(result.device, result.scanRecord?.deviceName ?: result.device.name))
                }

                override fun onScanFailed(errorCode: Int) {
                    if (cont.isActive) cont.resumeWithException(BleException("Bluetooth scan failed ($errorCode)"))
                }
            }
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            scanner.startScan(null, settings, callback)
            cont.invokeOnCancellation { runCatching { scanner.stopScan(callback) } }
        }
    }

    /**
     * Suspends until the camera with this Bluetooth address is seen advertising, which it does
     * whenever it is switched on. A filtered, balanced-power scan; cancel to stop it.
     */
    suspend fun waitFor(address: String) {
        val scanner = adapter?.bluetoothLeScanner ?: throw BleException("Bluetooth is off")
        suspendCancellableCoroutine { cont ->
            val callback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    if (!cont.isActive) return
                    runCatching { scanner.stopScan(this) }
                    cont.resume(Unit)
                }

                override fun onScanFailed(errorCode: Int) {
                    if (cont.isActive) cont.resumeWithException(BleException("Bluetooth scan failed ($errorCode)"))
                }
            }
            val filter = ScanFilter.Builder().setDeviceAddress(address).build()
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build()
            scanner.startScan(listOf(filter), settings, callback)
            cont.invokeOnCancellation { runCatching { scanner.stopScan(callback) } }
        }
    }

    private fun looksLikeM1(r: ScanResult): Boolean {
        val record = r.scanRecord ?: return false
        if (record.serviceUuids?.contains(ParcelUuid(M1.SERVICE)) == true) return true
        val name = record.deviceName ?: return false
        return name.contains("M1", ignoreCase = true) && name.contains("YI", ignoreCase = true)
    }
}

/**
 * A minimal coroutine wrapper around BluetoothGatt. Android allows one GATT operation at a time,
 * so every operation goes through [opLock] and waits for its callback.
 */
@SuppressLint("MissingPermission")
class GattLink private constructor(private val device: BluetoothDevice) {

    private lateinit var gatt: BluetoothGatt
    private val opLock = Mutex()

    @Volatile private var pending: CompletableDeferred<Pair<Int, ByteArray>>? = null
    private val connected = CompletableDeferred<Unit>()
    private val servicesReady = CompletableDeferred<Unit>()

    val notifications = MutableSharedFlow<Pair<UUID, ByteArray>>(extraBufferCapacity = 32)
    private val _disconnected = MutableStateFlow(false)
    val disconnected: StateFlow<Boolean> = _disconnected

    val address: String get() = device.address

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            Log.i(TAG, "connection state=$newState status=$status")
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                connected.complete(Unit)
                g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                _disconnected.value = true
                val error = BleException("Camera Bluetooth disconnected (status $status)")
                connected.completeExceptionally(error)
                servicesReady.completeExceptionally(error)
                pending?.completeExceptionally(error)
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) servicesReady.complete(Unit)
            else servicesReady.completeExceptionally(BleException("Service discovery failed ($status)"))
        }

        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            pending?.complete(status to value)
        }

        @Deprecated("Pre-Android 13 callback")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            @Suppress("DEPRECATION")
            pending?.complete(status to (c.value ?: ByteArray(0)))
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            pending?.complete(status to ByteArray(0))
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            pending?.complete(status to ByteArray(0))
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            notifications.tryEmit(c.uuid to value)
        }

        @Deprecated("Pre-Android 13 callback")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            notifications.tryEmit(c.uuid to (c.value ?: ByteArray(0)))
        }
    }

    fun hasCharacteristic(uuid: UUID): Boolean = gatt.getService(M1.SERVICE)?.getCharacteristic(uuid) != null

    private fun characteristic(uuid: UUID): BluetoothGattCharacteristic =
        gatt.getService(M1.SERVICE)?.getCharacteristic(uuid)
            ?: throw BleException("This doesn't look like a YI M1 (missing $uuid)")

    suspend fun read(uuid: UUID): ByteArray {
        val c = characteristic(uuid)
        val (status, value) = op { gatt.readCharacteristic(c) }
        if (status != BluetoothGatt.GATT_SUCCESS) throw BleException("Read failed ($status)")
        return value
    }

    suspend fun readText(uuid: UUID): String = M1.ascii(read(uuid))

    /** Writes with response and returns the GATT status (0 = accepted by the camera). */
    suspend fun write(uuid: UUID, text: String): Int {
        val c = characteristic(uuid)
        val bytes = text.toByteArray(Charsets.US_ASCII)
        return op {
            if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeCharacteristic(c, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                    BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    c.value = bytes
                    gatt.writeCharacteristic(c)
                }
            }
        }.first
    }

    suspend fun enableNotifications(uuid: UUID) {
        val c = characteristic(uuid)
        gatt.setCharacteristicNotification(c, true)
        val d = c.getDescriptor(M1.CCCD) ?: return
        val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        op {
            if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeDescriptor(d, value) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    d.value = value
                    gatt.writeDescriptor(d)
                }
            }
        }
    }

    private suspend fun op(start: () -> Boolean): Pair<Int, ByteArray> = opLock.withLock {
        if (_disconnected.value) throw BleException("Camera Bluetooth disconnected")
        val done = CompletableDeferred<Pair<Int, ByteArray>>()
        pending = done
        try {
            if (!start()) throw BleException("Bluetooth is busy, try again")
            withTimeout(10_000) { done.await() }
        } finally {
            pending = null
        }
    }

    fun close() {
        runCatching { gatt.disconnect() }
        runCatching { gatt.close() }
        _disconnected.value = true
    }

    companion object {
        suspend fun connect(context: Context, device: BluetoothDevice, timeoutMs: Long = 15_000): GattLink {
            val link = GattLink(device)
            link.gatt = device.connectGatt(context, false, link.callback, BluetoothDevice.TRANSPORT_LE)
                ?: throw BleException("Could not open Bluetooth connection")
            try {
                withTimeout(timeoutMs) {
                    link.connected.await()
                    link.servicesReady.await()
                }
            } catch (e: Throwable) {
                link.close()
                throw e
            }
            return link
        }
    }
}
