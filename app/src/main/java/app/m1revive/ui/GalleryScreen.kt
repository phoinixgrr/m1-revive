package app.m1revive.ui

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import app.m1revive.CreateKind
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.m1revive.CameraViewModel
import app.m1revive.Gallery
import app.m1revive.camera.CameraFile
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private enum class Filter(val label: String) { ALL("All"), JPG("JPG"), RAW("RAW"), NOT_SAVED("Not on phone") }

/** Camera timestamps are local wall-clock time stored as if UTC. */
private fun CameraFile.localDate(): LocalDate? =
    epochSeconds.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it).atZone(ZoneOffset.UTC).toLocalDate() }

private fun CameraFile.localDateTime(): String? = epochSeconds.takeIf { it > 0 }?.let {
    Instant.ofEpochSecond(it).atZone(ZoneOffset.UTC).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))
}

private val dayFormat = DateTimeFormatter.ofPattern("EEE d MMM yyyy")

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryScreen(vm: CameraViewModel) {
    val g by vm.gallery.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var creating by remember { mutableStateOf<List<CameraFile>?>(null) }
    var viewingIndex by remember { mutableStateOf<Int?>(null) }
    var editing by remember { mutableStateOf<CameraFile?>(null) }
    var sharing by remember { mutableStateOf<List<CameraFile>?>(null) }
    var confirmDelete by remember { mutableStateOf<List<CameraFile>?>(null) }
    val selecting = selected.isNotEmpty()

    LaunchedEffect(Unit) { vm.loadFiles() }

    val visible = remember(g.files, g.saved, filter) {
        g.files.filter {
            when (filter) {
                Filter.ALL -> true
                Filter.JPG -> !it.isRaw
                Filter.RAW -> it.isRaw || it.rawSibling != null
                Filter.NOT_SAVED -> it.name !in g.saved
            }
        }
    }
    val days = remember(visible) { visible.groupBy { it.localDate() } }

    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            SelectionBar(
                count = selected.size,
                onClear = { selected = emptySet() },
                onSelectAll = { selected = visible.map { it.path }.toSet() },
            )
        } else {
            Header(g, onRefresh = { vm.loadFiles(force = true) }, onSaveNew = { vm.save(g.files.filter { it.name !in g.saved }, includeRaw = false) })
        }

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Filter.entries.forEach { f ->
                FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
            }
        }

        BusyBar(vm)
        g.saving?.let { p ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    LinearProgressIndicator(progress = { p.done / p.total.toFloat().coerceAtLeast(1f) }, modifier = Modifier.fillMaxWidth())
                    val speed = if (p.megabytesPerSecond > 0f) " · %.1f MB/s".format(p.megabytesPerSecond) else ""
                    Text(
                        "Saving ${p.done + 1} of ${p.total} · ${p.current}$speed",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = vm::cancelSave) { Text("Stop") }
            }
        }

        Box(Modifier.weight(1f)) {
            when {
                (g.loading || !g.loaded) && g.files.isEmpty() && g.error == null ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }

                g.error != null && g.files.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(g.error!!, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { vm.loadFiles(force = true) }) { Text("Try again") }
                    }
                }

                visible.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        if (g.files.isEmpty()) "No photos on the card" else "Nothing matches this filter",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(104.dp),
                    contentPadding = PaddingValues(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    days.forEach { (day, files) ->
                        item(key = "day-$day", span = { GridItemSpan(maxLineSpan) }) {
                            val paths = files.map { it.path }
                            val allSelected = selected.containsAll(paths)
                            Row(
                                Modifier.fillMaxWidth().padding(start = 4.dp, top = 10.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    day?.format(dayFormat) ?: "Unknown date",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    if (allSelected) "Unselect" else "Select ${files.size}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Amber,
                                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                                        selected = if (allSelected) selected - paths.toSet() else selected + paths
                                    }.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                        items(files, key = { it.path }) { file ->
                            val isSelected = file.path in selected
                            Thumb(
                                file = file,
                                vm = vm,
                                saved = file.name in g.saved,
                                selected = isSelected,
                                modifier = Modifier.combinedClickable(
                                    onClick = {
                                        if (selecting) selected = if (isSelected) selected - file.path else selected + file.path
                                        else viewingIndex = visible.indexOf(file)
                                    },
                                    onLongClick = { selected = selected + file.path },
                                ),
                            )
                        }
                    }
                }
            }
        }

        if (selecting) {
            val files = visible.filter { it.path in selected }
            ActionBar(
                onCreate = { creating = files },
                onShare = { sharing = files },
                onSave = { vm.save(files, includeRaw = files.any { it.rawSibling != null }); selected = emptySet() },
                onDelete = { confirmDelete = files },
            )
        }
    }

    viewingIndex?.let { start ->
        if (visible.isNotEmpty()) {
            Viewer(
                files = visible,
                startIndex = start.coerceIn(0, visible.lastIndex),
                vm = vm,
                saved = g.saved,
                onShare = { sharing = listOf(it) },
                onEdit = { editing = it },
                onDelete = { confirmDelete = listOf(it) },
                onClose = { viewingIndex = null },
            )
        }
    }

    editing?.let { file -> EditorScreen(file, vm, onClose = { editing = null }) }

    creating?.let { files ->
        CreateDialog(
            files = files,
            onPick = { kind, fps -> vm.create(files, kind, fps); creating = null; selected = emptySet() },
            onDismiss = { creating = null },
        )
    }

    sharing?.let { files ->
        ShareDialog(
            count = files.size,
            rawOnly = files.all { it.isRaw },
            onQuick = { vm.share(files, quick = true); sharing = null; selected = emptySet() },
            onOriginal = { vm.share(files, quick = false); sharing = null; selected = emptySet() },
            onDismiss = { sharing = null },
        )
    }

    confirmDelete?.let { files ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete from camera?") },
            text = { Text("${files.size} photo(s) will be removed from the camera's card. Copies already on your phone stay. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.delete(files)
                    confirmDelete = null
                    viewingIndex = null
                    selected = emptySet()
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Header(g: Gallery, onRefresh: () -> Unit, onSaveNew: () -> Unit) {
    val unsaved = g.files.count { it.name !in g.saved }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(if (g.loading) "Reading card…" else "${g.files.size} photos", style = MaterialTheme.typography.titleMedium)
            if (g.loaded) {
                Text(
                    if (unsaved == 0) "All on your phone" else "$unsaved not on your phone yet",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        IconButton(onClick = onRefresh, enabled = !g.loading) { Icon(Icons.Filled.Refresh, "Refresh") }
        if (unsaved > 0) {
            Button(onClick = onSaveNew, enabled = g.saving == null) { Text("Save $unsaved new") }
        }
    }
}

@Composable
private fun SelectionBar(count: Int, onClear: () -> Unit, onSelectAll: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClear) { Icon(Icons.Filled.Close, "Clear selection") }
        Text("$count selected", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        TextButton(onClick = onSelectAll) { Text("Select all") }
    }
}

@Composable
private fun ActionBar(onCreate: () -> Unit, onShare: () -> Unit, onSave: () -> Unit, onDelete: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onShare, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.Share, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.size(6.dp)); Text("Share")
            }
            OutlinedButton(onClick = onCreate, modifier = Modifier.weight(1f)) { Text("Create") }
            OutlinedButton(onClick = onSave, modifier = Modifier.weight(1f)) { Text("Save") }
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "Delete from camera") }
        }
    }
}

/** Choose what to make from the selected photos. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CreateDialog(files: List<CameraFile>, onPick: (CreateKind, Int) -> Unit, onDismiss: () -> Unit) {
    val jpgs = files.count { !it.isRaw }
    var fps by remember { mutableStateOf(12) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create from $jpgs photo${if (jpgs == 1) "" else "s"}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (files.size != jpgs) {
                    Text("RAW files are skipped; only the JPG photos are used.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                CreateKind.entries.forEach { kind ->
                    val ok = jpgs in kind.minPhotos..kind.maxPhotos
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable(enabled = ok) { onPick(kind, fps) }
                            .alpha(if (ok) 1f else 0.45f).padding(12.dp),
                    ) {
                        Text(kind.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(kind.blurb, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!ok) {
                            Text(
                                if (jpgs < kind.minPhotos) "Pick at least ${kind.minPhotos}" else "Up to ${kind.maxPhotos} at a time",
                                style = MaterialTheme.typography.labelSmall, color = Amber,
                            )
                        }
                    }
                }
                Text("Video speed", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(6, 12, 24).forEach { f ->
                        FilterChip(selected = fps == f, onClick = { fps = f }, label = { Text("$f photos/s") })
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ShareDialog(count: Int, rawOnly: Boolean, onQuick: () -> Unit, onOriginal: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (count == 1) "Share photo" else "Share $count photos") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!rawOnly) {
                    ShareOption(
                        "Quick share",
                        "2048 px JPEG, about 10× smaller. Best for Viber, Messenger, WhatsApp, Facebook. Camera details removed.",
                        onQuick,
                    )
                }
                ShareOption(
                    "Original",
                    "Full-size file straight from the camera (also saved to DCIM/M1 Revive). For editing apps, email, cloud.",
                    onOriginal,
                )
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ShareOption(title: String, subtitle: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick).padding(14.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Thumb(file: CameraFile, vm: CameraViewModel, saved: Boolean, selected: Boolean, modifier: Modifier) {
    val bitmap by produceState<Bitmap?>(null, file.path) { value = vm.thumbnail(file) }
    Box(
        modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surface)
            .then(if (selected) Modifier.border(3.dp, Amber, RoundedCornerShape(6.dp)) else Modifier),
    ) {
        bitmap?.let {
            Image(it.asImageBitmap(), contentDescription = file.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        val badge = when {
            file.isRaw -> "RAW"
            file.rawSibling != null -> "RAW+JPG"
            else -> null
        }
        badge?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
            )
        }
        if (saved || selected) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp).clip(CircleShape)
                    .background(if (selected) Amber else Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Check, null, tint = if (selected) Color.Black else Color.White, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun Viewer(
    files: List<CameraFile>,
    startIndex: Int,
    vm: CameraViewModel,
    saved: Set<String>,
    onShare: (CameraFile) -> Unit,
    onEdit: (CameraFile) -> Unit,
    onDelete: (CameraFile) -> Unit,
    onClose: () -> Unit,
) {
    val pager = rememberPagerState(initialPage = startIndex) { files.size }
    val file = files[pager.currentPage.coerceIn(0, files.lastIndex)]
    val info by produceState<Map<String, String>>(emptyMap(), file.path) { value = vm.info(file) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(file.name, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${pager.currentPage + 1} / ${files.size}", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall)
                }
                IconButton(onClick = { onDelete(file) }) { Icon(Icons.Filled.Delete, "Delete", tint = Color.White) }
            }

            HorizontalPager(state = pager, modifier = Modifier.weight(1f).fillMaxWidth(), beyondViewportPageCount = 1) { page ->
                ZoomablePreview(files[page], vm)
            }

            val line = listOfNotNull(
                info["shutter_speed"], info["FNumber"]?.let { "f/$it" }, info["ISO"]?.let { "ISO $it" },
                info["FocalLength"]?.let { "${it}mm" }, file.localDateTime(),
            ).joinToString("  ·  ")
            BusyBar(vm)
            Text(line, color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val isSaved = file.name in saved
                OutlinedButton(onClick = { vm.save(listOf(file), includeRaw = file.rawSibling != null) }, modifier = Modifier.weight(1f), enabled = !isSaved) {
                    Text(if (isSaved) "On phone ✓" else "Save")
                }
                Button(onClick = { onShare(file) }, modifier = Modifier.weight(1f)) { Text("Share") }
                if (!file.isRaw) {
                    OutlinedButton(onClick = { onEdit(file) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.Edit, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.size(4.dp)); Text("Edit")
                    }
                }
            }
        }
    }
}

/** Preview that zooms with pinch or double tap; swipes go to the pager while not zoomed. */
@Composable
private fun ZoomablePreview(file: CameraFile, vm: CameraViewModel) {
    val preview by produceState<Bitmap?>(null, file.path) { value = vm.preview(file) }
    var scale by remember(file.path) { mutableFloatStateOf(1f) }
    var offset by remember(file.path) { mutableStateOf(Offset.Zero) }
    val state = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 6f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(file.path) {
                detectTapGestures(onDoubleTap = {
                    if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                })
            }
            .transformable(state, canPan = { scale > 1f }),
        contentAlignment = Alignment.Center,
    ) {
        val p = preview
        if (p != null) {
            Image(
                p.asImageBitmap(), contentDescription = file.name, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
                },
            )
        } else {
            CircularProgressIndicator()
        }
    }
}

@Composable
private fun BusyBar(vm: CameraViewModel) {
    val busy by vm.busy.collectAsStateWithLifecycle()
    busy?.let {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.size(10.dp))
            Text(it, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.85f))
        }
    }
}
