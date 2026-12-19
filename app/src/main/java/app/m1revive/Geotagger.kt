package app.m1revive

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.FileDescriptor
import kotlin.coroutines.resume

/** Finds the phone's position and writes it into JPEG metadata. Needs the location permission. */
class Geotagger(private val context: Context) {
    private val manager = context.getSystemService(LocationManager::class.java)
    private var cached: Location? = null
    private var cachedAt = 0L

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** A recent fix, reused for a minute so saving a batch asks the system once. */
    suspend fun fix(): Location? {
        if (!hasPermission()) return null
        cached?.let { if (SystemClock.elapsedRealtime() - cachedAt < 60_000) return it }
        val found = lastKnown(maxAgeMs = 10 * 60_000) ?: current() ?: lastKnown(maxAgeMs = 6 * 3600_000)
        if (found != null) {
            cached = found
            cachedAt = SystemClock.elapsedRealtime()
        }
        return found
    }

    @Suppress("MissingPermission")
    private fun lastKnown(maxAgeMs: Long): Location? {
        val m = manager ?: return null
        val now = System.currentTimeMillis()
        return runCatching {
            m.getProviders(true).mapNotNull { m.getLastKnownLocation(it) }
                .filter { now - it.time <= maxAgeMs }
                .minByOrNull { it.accuracy.takeIf { a -> a > 0f } ?: Float.MAX_VALUE }
        }.getOrNull()
    }

    @Suppress("MissingPermission")
    private suspend fun current(): Location? {
        val m = manager ?: return null
        if (Build.VERSION.SDK_INT < 30) return null
        val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .firstOrNull { runCatching { m.isProviderEnabled(it) }.getOrDefault(false) } ?: return null
        return withTimeoutOrNull(6_000) {
            suspendCancellableCoroutine { cont ->
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                runCatching {
                    m.getCurrentLocation(provider, signal, ContextCompat.getMainExecutor(context)) { cont.resume(it) }
                }.onFailure { cont.resume(null) }
            }
        }
    }

    /** Writes [fix] into the JPEG behind [fd] (opened read-write). Returns false if it couldn't. */
    fun writeTo(fd: FileDescriptor, fix: Location): Boolean = runCatching {
        val exif = android.media.ExifInterface(fd)
        exif.setAttribute(android.media.ExifInterface.TAG_GPS_LATITUDE, dms(fix.latitude))
        exif.setAttribute(android.media.ExifInterface.TAG_GPS_LATITUDE_REF, if (fix.latitude >= 0) "N" else "S")
        exif.setAttribute(android.media.ExifInterface.TAG_GPS_LONGITUDE, dms(fix.longitude))
        exif.setAttribute(android.media.ExifInterface.TAG_GPS_LONGITUDE_REF, if (fix.longitude >= 0) "E" else "W")
        if (fix.hasAltitude()) {
            exif.setAttribute(android.media.ExifInterface.TAG_GPS_ALTITUDE, "${(kotlin.math.abs(fix.altitude) * 100).toLong()}/100")
            exif.setAttribute(android.media.ExifInterface.TAG_GPS_ALTITUDE_REF, if (fix.altitude >= 0) "0" else "1")
        }
        exif.saveAttributes()
        true
    }.onFailure { Log.w("M1Geo", "couldn't write location", it) }.getOrDefault(false)

    /** EXIF rational form of a coordinate: "deg/1,min/1,sec*1000/1000". */
    private fun dms(value: Double): String {
        val v = kotlin.math.abs(value)
        val deg = v.toInt()
        val minutes = ((v - deg) * 60).toInt()
        val seconds = (v - deg - minutes / 60.0) * 3600
        return "$deg/1,$minutes/1,${(seconds * 1000).toLong()}/1000"
    }
}
