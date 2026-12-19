package app.m1revive

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.TimeZone

/** Phone-side storage: the DCIM/M1 Revive album, and temporary copies for sharing. */
class PhotoStore(private val context: Context) {
    private val resolver = context.contentResolver
    private val collection: Uri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    /** Creates a pending gallery entry, lets [write] fill it, then publishes it. Removed again on failure. */
    fun saveToAlbum(name: String, mime: String, takenUtcMillis: Long?, album: String = ALBUM, write: (OutputStream) -> Unit): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, album)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
            takenUtcMillis?.let { put(MediaStore.Images.Media.DATE_TAKEN, it) }
        }
        val uri = resolver.insert(collection, values) ?: throw IllegalStateException("Can't create $name")
        try {
            resolver.openOutputStream(uri)!!.use(write)
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Throwable) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    /** Opens a published item read-write for in-place metadata edits. */
    fun <T> openReadWrite(uri: Uri, block: (java.io.FileDescriptor) -> T): T? =
        runCatching { resolver.openFileDescriptor(uri, "rw")?.use { block(it.fileDescriptor) } }.getOrNull()

    /** Copies a finished video into Movies/M1 Revive. */
    fun saveVideo(name: String, source: File): Uri {
        val videos = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/M1 Revive/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(videos, values) ?: throw IllegalStateException("Can't create $name")
        try {
            resolver.openOutputStream(uri)!!.use { out -> source.inputStream().use { it.copyTo(out) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Throwable) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    fun find(name: String, album: String = ALBUM): Uri? {
        resolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
            arrayOf(album, name),
            null,
        )?.use { c -> if (c.moveToFirst()) return ContentUris.withAppendedId(collection, c.getLong(0)) }
        return null
    }

    fun savedNames(album: String = ALBUM): Set<String> {
        val names = mutableSetOf<String>()
        resolver.query(
            collection, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(album), null,
        )?.use { c -> while (c.moveToNext()) names += c.getString(0) }
        return names
    }

    // ---- Sharing ----

    private val shareDir: File get() = File(context.cacheDir, "share").apply { mkdirs() }

    /** Clears copies from earlier shares (receiving apps have had their chance to read them). */
    fun clearShareCache() {
        shareDir.listFiles()?.forEach { it.delete() }
    }

    fun shareFile(name: String, write: (OutputStream) -> Unit): Uri {
        val f = File(shareDir, name)
        f.outputStream().use(write)
        return FileProvider.getUriForFile(context, "${context.packageName}.files", f)
    }

    fun shareIntent(uris: List<Uri>, mime: String): Intent {
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        send.type = mime
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, null)
    }

    companion object {
        const val ALBUM = "DCIM/M1 Revive/"
        const val EDITED_ALBUM = "DCIM/M1 Revive/Edited/"
        const val CREATED_ALBUM = "DCIM/M1 Revive/Created/"

        /**
         * The camera has no time zone: its timestamps are local wall-clock seconds written as if they
         * were UTC. Convert to a real instant for MediaStore.
         */
        fun cameraToUtcMillis(cameraSeconds: Long, zone: TimeZone = TimeZone.getDefault()): Long {
            val asIfUtc = cameraSeconds * 1000
            return asIfUtc - zone.getOffset(asIfUtc)
        }

        /** Decodes JPEG bytes with the long edge at most [maxEdge] pixels, sampling first to save memory. */
        fun decodeScaled(bytes: ByteArray, maxEdge: Int): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
            if (longEdge <= 0) return null
            var sample = 1
            while (longEdge / (sample * 2) >= maxEdge) sample *= 2
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return null
            val edge = maxOf(decoded.width, decoded.height)
            if (edge <= maxEdge) return decoded
            val scale = maxEdge.toFloat() / edge
            return Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt(), (decoded.height * scale).toInt(), true)
                .also { if (it !== decoded) decoded.recycle() }
        }

        /** Copies with progress; [isCancelled] is polled between chunks. */
        fun copy(input: InputStream, out: OutputStream, onBytes: (Long) -> Unit, isCancelled: () -> Boolean) {
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                if (isCancelled()) throw java.util.concurrent.CancellationException("cancelled")
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                total += n
                onBytes(total)
            }
        }
    }
}
