package app.m1revive.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.m1revive.CameraViewModel
import app.m1revive.CropAspect
import app.m1revive.PhotoEdit
import app.m1revive.camera.CameraFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Quick editor: rotate, crop to social formats, and tune light/colour. Previews on the camera's
 * mid-size thumbnail; the export is rendered from the original at 2560 px, more than any
 * messaging app or social network keeps. The original on the card is untouched.
 */
@Composable
fun EditorScreen(file: CameraFile, vm: CameraViewModel, onClose: () -> Unit) {
    // Edit on the quick preview; the full-size photo is fetched only when saving or sharing.
    val source by produceState<Bitmap?>(null, file.path) { value = vm.preview(file) }
    val busy by vm.busy.collectAsStateWithLifecycle()
    var edit by remember(file.path) { mutableStateOf(PhotoEdit()) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
                Text("Edit", color = Color.White, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { edit = PhotoEdit() }, enabled = !edit.isIdentity) { Text("Reset") }
            }

            Box(Modifier.weight(1f).fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                val src = source
                if (src == null) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Text("Loading…", color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(top = 8.dp))
                    }
                } else {
                    EditPreview(src, edit, onCropPosition = { edit = edit.copy(cropPosition = it) })
                }
            }

            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(onClick = { edit = edit.copy(quarterTurns = (edit.quarterTurns + 1) % 4) }) { Text("Rotate ↻") }
                    CropAspect.entries.forEach { a ->
                        FilterChip(
                            selected = edit.crop == a,
                            onClick = { edit = edit.copy(crop = a, cropPosition = 0.5f) },
                            label = { Text(a.label) },
                        )
                    }
                    FilterChip(
                        selected = edit.blackAndWhite,
                        onClick = { edit = edit.copy(blackAndWhite = !edit.blackAndWhite) },
                        label = { Text("B&W") },
                    )
                }
                Adjust("Brightness", edit.brightness) { edit = edit.copy(brightness = it) }
                Adjust("Contrast", edit.contrast) { edit = edit.copy(contrast = it) }
                if (!edit.blackAndWhite) {
                    Adjust("Saturation", edit.saturation) { edit = edit.copy(saturation = it) }
                    Adjust("Warmth", edit.warmth) { edit = edit.copy(warmth = it) }
                }
            }

            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val src = source
                val ready = src != null && busy == null
                OutlinedButton(
                    onClick = { vm.exportEdit(file, edit, andShare = false) },
                    enabled = ready, modifier = Modifier.weight(1f),
                ) { Text("Save copy") }
                Button(
                    onClick = { vm.exportEdit(file, edit, andShare = true) },
                    enabled = ready, modifier = Modifier.weight(1f),
                ) { Text("Share") }
            }
            busy?.let {
                Text(
                    it, color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun Adjust(label: String, value: Float, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(84.dp))
        Slider(value = value, onValueChange = onChange, valueRange = -1f..1f, modifier = Modifier.weight(1f))
        Text(
            if (value == 0f) "0" else "%+d".format((value * 100).toInt()),
            color = Color.White.copy(alpha = 0.6f),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.width(36.dp),
        )
    }
}

/**
 * Shows the rotated photo with colour applied live by the GPU, and the crop window on top.
 * Drag to move the crop window.
 */
@Composable
private fun EditPreview(src: Bitmap, edit: PhotoEdit, onCropPosition: (Float) -> Unit) {
    // Small rotated copy for the screen; recomputed only when the rotation changes.
    val rotated by produceState<Bitmap?>(null, src, edit.quarterTurns) {
        value = withContext(Dispatchers.Default) {
            val scale = 1440f / maxOf(src.width, src.height)
            val small = if (scale < 1f) Bitmap.createScaledBitmap(src, (src.width * scale).toInt(), (src.height * scale).toInt(), true) else src
            PhotoEdit(quarterTurns = edit.quarterTurns).render(small).also { if (small !== src) small.recycle() }
        }
    }
    val img = rotated ?: return
    val colorFilter = remember(edit.brightness, edit.contrast, edit.saturation, edit.warmth, edit.blackAndWhite) {
        if (edit.copy(quarterTurns = 0, crop = CropAspect.ORIGINAL, cropPosition = 0.5f).isIdentity) null
        else ColorFilter.colorMatrix(ColorMatrix(edit.colorMatrix()))
    }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val ratio = img.width.toFloat() / img.height
        val boxRatio = maxWidth.value / maxHeight.value
        val (w, h) = if (ratio > boxRatio) maxWidth to maxWidth / ratio else maxHeight * ratio to maxHeight
        Box(Modifier.size(w, h)) {
            Image(img.asImageBitmap(), null, contentScale = ContentScale.FillBounds, colorFilter = colorFilter, modifier = Modifier.fillMaxSize())
            if (edit.crop.ratio != null) {
                val horizontal = edit.cropMovesHorizontally(img.width, img.height)
                Canvas(
                    Modifier.fillMaxSize().pointerInput(edit.crop, img) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            val r = edit.cropRect(img.width, img.height)
                            val slack = if (horizontal) img.width - (r[2] - r[0]) else img.height - (r[3] - r[1])
                            if (slack > 0) {
                                val px = if (horizontal) drag.x / size.width * img.width else drag.y / size.height * img.height
                                onCropPosition((edit.cropPosition + px / slack).coerceIn(0f, 1f))
                            }
                        }
                    },
                ) {
                    val r = edit.cropRect(img.width, img.height)
                    val sx = size.width / img.width
                    val sy = size.height / img.height
                    val left = r[0] * sx; val top = r[1] * sy; val right = r[2] * sx; val bottom = r[3] * sy
                    val shade = Color.Black.copy(alpha = 0.6f)
                    drawRect(shade, Offset.Zero, Size(size.width, top))
                    drawRect(shade, Offset(0f, bottom), Size(size.width, size.height - bottom))
                    drawRect(shade, Offset(0f, top), Size(left, bottom - top))
                    drawRect(shade, Offset(right, top), Size(size.width - right, bottom - top))
                    drawRect(Color.White, Offset(left, top), Size(right - left, bottom - top), style = Stroke(1.5.dp.toPx()))
                }
            }
        }
    }
}
