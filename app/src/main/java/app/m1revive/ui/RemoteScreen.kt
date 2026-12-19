package app.m1revive.ui

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import app.m1revive.camera.LiveFrame
import androidx.compose.runtime.State
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.m1revive.CameraViewModel
import app.m1revive.camera.CameraSetting
import kotlinx.coroutines.delay

private val exposureRow = listOf(CameraSetting.MODE, CameraSetting.SHUTTER, CameraSetting.APERTURE, CameraSetting.ISO, CameraSetting.EV)
private val moreRow = listOf(
    CameraSetting.WB, CameraSetting.FOCUS, CameraSetting.DRIVE, CameraSetting.METERING,
    CameraSetting.FORMAT, CameraSetting.SIZE, CameraSetting.ASPECT, CameraSetting.COLOR,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteScreen(vm: CameraViewModel, onOpenPhotos: () -> Unit = {}) {
    // Live view runs only while this screen is visible and the app is in the foreground.
    LifecycleResumeEffect(Unit) {
        vm.setRemoteWanted(true)
        onPauseOrDispose { vm.setRemoteWanted(false) }
    }

    // The live frame is read only inside the small composables below, so a new frame redraws the
    // picture and the fps counter instead of recomposing the whole screen.
    val frameState = vm.frame.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val shooting by vm.shooting.collectAsStateWithLifecycle()
    val sequence by vm.sequence.collectAsStateWithLifecycle()
    val lastShot by vm.lastShot.collectAsStateWithLifecycle()
    val showGrid by vm.prefs.grid.flow.collectAsStateWithLifecycle()
    val showHistogram by vm.prefs.histogram.flow.collectAsStateWithLifecycle()
    val autoSave by vm.prefs.autoSave.flow.collectAsStateWithLifecycle()
    val selfTimer by vm.prefs.selfTimer.flow.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    var picking by remember { mutableStateOf<CameraSetting?>(null) }
    var tool by remember { mutableStateOf<Tool?>(null) }
    var focusMark by remember { mutableStateOf<Offset?>(null) }
    val mode = status["ExposureMode"]

    // Keep the screen awake while framing or running a time-lapse.
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    LaunchedEffect(focusMark) {
        if (focusMark != null) {
            delay(1_200)
            focusMark = null
        }
    }

    Column(Modifier.fillMaxSize()) {
        // ---- Live view ----
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 3f)
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectTapGestures { p ->
                        focusMark = p
                        vm.focusAt(p.x / size.width, p.y / size.height)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            LiveImage(frameState)
            if (showGrid) GridOverlay()
            if (showHistogram) LiveHistogram(
                frameState, Modifier.align(Alignment.BottomEnd).padding(8.dp).size(width = 128.dp, height = 56.dp),
            )
            sequence?.let { seq ->
                SequenceBanner(seq, Modifier.align(Alignment.BottomStart).padding(8.dp))
            }
            focusMark?.let { p ->
                Canvas(Modifier.fillMaxSize()) {
                    val s = 72.dp.toPx()
                    drawRect(
                        Amber, topLeft = Offset(p.x - s / 2, p.y - s / 2), size = Size(s, s),
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            }
            StatusOverlay(
                battery = status["BatteryLevel"],
                shotsLeft = status["SurplusPhotoCnts"],
                fps = { frameState.value?.fps },
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }

        // ---- Exposure readouts ----
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            exposureRow.forEach { s ->
                val shown = when (s) {
                    CameraSetting.ISO -> {
                        val v = status[s.statusKey]
                        if (v == "Auto") "Auto ${status["ISOAutoValue"].orEmpty()}".trim() else v
                    }
                    else -> status[s.statusKey]
                }
                Readout(
                    label = s.label,
                    value = if (s == CameraSetting.ISO) shown ?: "–" else s.pretty(shown),
                    enabled = s.editableIn(mode),
                    onClick = { picking = s },
                )
            }
        }

        // ---- Other settings ----
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            moreRow.forEach { s ->
                SettingChip(s.label, s.pretty(status[s.statusKey]), enabled = s.editableIn(mode)) { picking = s }
            }
        }

        // ---- Tools ----
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(selected = showGrid, onClick = { vm.prefs.grid.value = !showGrid }, label = { Text("Grid") })
            FilterChip(selected = showHistogram, onClick = { vm.setHistogram(!showHistogram) }, label = { Text("Histogram") })
            FilterChip(selected = autoSave, onClick = { vm.prefs.autoSave.value = !autoSave }, label = { Text("Auto-save to phone") })
            FilterChip(
                selected = selfTimer > 0,
                onClick = { vm.prefs.selfTimer.value = when (selfTimer) { 0 -> 2; 2 -> 10; else -> 0 } },
                label = { Text(if (selfTimer == 0) "Timer off" else "Timer ${selfTimer}s") },
            )
            AssistChip(onClick = { tool = Tool.TIMELAPSE }, label = { Text("Time-lapse") }, enabled = sequence == null)
            AssistChip(onClick = { tool = Tool.BRACKET }, label = { Text("Bracket") }, enabled = sequence == null)
        }

        Spacer(Modifier.weight(1f))

        // ---- Shutter ----
        Box(Modifier.fillMaxWidth().padding(bottom = 20.dp), contentAlignment = Alignment.Center) {
            OutlinedButton(
                onClick = vm::autoFocus,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 28.dp),
            ) { Text("AF") }
            if (sequence != null) StopButton(onClick = vm::stopSequence)
            else ShutterButton(busy = shooting, onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                vm.shoot()
            })
            lastShot?.let { (file, bmp) ->
                Box(
                    Modifier.align(Alignment.CenterEnd).padding(end = 28.dp).size(56.dp)
                        .clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable(onClick = onOpenPhotos),
                    contentAlignment = Alignment.Center,
                ) {
                    if (bmp != null) Image(bmp.asImageBitmap(), file.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    else CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }
        }
    }

    when (tool) {
        Tool.TIMELAPSE -> TimeLapseSheet(vm, onDismiss = { tool = null })
        Tool.BRACKET -> BracketSheet(vm, mode, onDismiss = { tool = null })
        null -> {}
    }

    picking?.let { setting ->
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = false)
        ModalBottomSheet(onDismissRequest = { picking = null }, sheetState = sheet) {
            val options = setting.optionsFor(status)
            val current = status[setting.statusKey]
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = (options.indexOf(current) - 3).coerceAtLeast(0))
            Text(
                setting.label,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            LazyColumn(state = listState, modifier = Modifier.navigationBarsPadding()) {
                items(options) { option ->
                    val selected = option == current
                    Text(
                        setting.pretty(option),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (selected) Amber else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                vm.set(setting, option)
                                picking = null
                            }
                            .padding(horizontal = 24.dp, vertical = 14.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusOverlay(battery: String?, shotsLeft: String?, fps: () -> Float?, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.35f)).padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val style = MaterialTheme.typography.labelMedium
        if (battery != null) StatChip("Battery ", "$battery%", "", NeonGreen) else Spacer(Modifier)
        if (shotsLeft != null) StatChip("", shotsLeft, " shots left", Amber) else Spacer(Modifier)
        Text(fps()?.takeIf { it > 0 }?.let { "%.0f fps".format(it) } ?: "", style = style, color = Color.White.copy(alpha = 0.6f))
    }
}

/** A readout on a dark chip: the words in white, the number in [color] and bold, so it stands out. */
@Composable
private fun StatChip(before: String, value: String, after: String, color: Color) {
    Text(
        buildAnnotatedString {
            append(before)
            withStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold)) { append(value) }
            append(after)
        },
        style = MaterialTheme.typography.labelMedium,
        color = Color.White,
        modifier = Modifier.background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun Readout(label: String, value: String, enabled: Boolean, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.45f)
            .padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SettingChip(label: String, value: String, enabled: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant), RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.45f)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ShutterButton(busy: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(84.dp)
            .clip(CircleShape)
            .border(4.dp, Color.White, CircleShape)
            .clickable(enabled = !busy, onClick = onClick)
            .padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.fillMaxSize().clip(CircleShape).background(if (busy) Color.Gray else Amber))
        if (busy) CircularProgressIndicator(Modifier.width(36.dp).height(36.dp), color = Color.White, strokeWidth = 3.dp)
    }
}

private enum class Tool { TIMELAPSE, BRACKET }

@Composable
private fun GridOverlay() {
    Canvas(Modifier.fillMaxSize()) {
        val c = Color.White.copy(alpha = 0.35f)
        val w = 1.dp.toPx()
        for (i in 1..2) {
            drawLine(c, Offset(size.width * i / 3, 0f), Offset(size.width * i / 3, size.height), w)
            drawLine(c, Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3), w)
        }
    }
}

@Composable
private fun Histogram(bins: IntArray, modifier: Modifier) {
    Canvas(modifier.background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(6.dp)).padding(4.dp)) {
        val max = (bins.maxOrNull() ?: 1).coerceAtLeast(1).toFloat()
        val bw = size.width / bins.size
        bins.forEachIndexed { i, v ->
            val h = size.height * (v / max)
            drawRect(Color.White.copy(alpha = 0.85f), topLeft = Offset(i * bw, size.height - h), size = Size(bw, h))
        }
    }
}

@Composable
private fun SequenceBanner(seq: app.m1revive.Sequence, modifier: Modifier) {
    val text = when (seq) {
        is app.m1revive.Sequence.TimeLapse -> {
            val of = if (seq.total == 0) "" else " / ${seq.total}"
            val next = if (seq.nextInSeconds > 0) " · next in ${seq.nextInSeconds}s" else " · shooting"
            "Time-lapse ${seq.done}$of$next"
        }
        is app.m1revive.Sequence.Timer -> "Self-timer ${seq.secondsLeft}…"
        is app.m1revive.Sequence.Bracket -> "Bracket ${seq.done + 1} / ${seq.total} · EV ${CameraSetting.EV.pretty(seq.ev)}"
    }
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = Color.Black,
        modifier = modifier.background(Amber, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
private fun StopButton(onClick: () -> Unit) {
    Box(
        Modifier.size(84.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFFFF5252)))
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TimeLapseSheet(vm: CameraViewModel, onDismiss: () -> Unit) {
    val interval by vm.prefs.intervalSeconds.flow.collectAsStateWithLifecycle()
    val count by vm.prefs.intervalCount.flow.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Time-lapse", style = MaterialTheme.typography.titleLarge)
            Text("Every", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(2, 3, 5, 10, 15, 30, 60, 120, 300).forEach { s ->
                    FilterChip(
                        selected = interval == s,
                        onClick = { vm.prefs.intervalSeconds.value = s },
                        label = { Text(if (s < 60) "${s}s" else "${s / 60} min") },
                    )
                }
            }
            Text("Shots", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(10, 30, 60, 100, 300, 600, 0).forEach { n ->
                    FilterChip(
                        selected = count == n,
                        onClick = { vm.prefs.intervalCount.value = n },
                        label = { Text(if (n == 0) "Until stopped" else "$n") },
                    )
                }
            }
            val totalSec = interval * (count - 1).coerceAtLeast(0)
            Text(
                if (count == 0) "Runs until you press stop. Keep the app open."
                else "Takes about ${formatDuration(totalSec)}. Keep the app open; the screen stays on.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = { vm.startTimeLapse(); onDismiss() },
                modifier = Modifier.fillMaxWidth().height(52.dp).padding(bottom = 8.dp),
            ) { Text("Start time-lapse") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun BracketSheet(vm: CameraViewModel, mode: String?, onDismiss: () -> Unit) {
    val shots by vm.prefs.bracketShots.flow.collectAsStateWithLifecycle()
    val step by vm.prefs.bracketStepThirds.flow.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Exposure bracketing", style = MaterialTheme.typography.titleLarge)
            Text(
                "Takes a series at different exposures for HDR merging, then puts your EV back.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("Shots", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(3, 5, 7).forEach { n ->
                    FilterChip(selected = shots == n, onClick = { vm.prefs.bracketShots.value = n }, label = { Text("$n") })
                }
            }
            Text("Step", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1 to "1/3 EV", 2 to "2/3 EV", 3 to "1 EV", 6 to "2 EV").forEach { (t, label) ->
                    FilterChip(selected = step == t, onClick = { vm.prefs.bracketStepThirds.value = t }, label = { Text(label) })
                }
            }
            val ok = CameraSetting.EV.editableIn(mode)
            if (!ok) {
                Text("Switch the camera to P, A or S mode first.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Button(
                onClick = { vm.startBracket(); onDismiss() },
                enabled = ok,
                modifier = Modifier.fillMaxWidth().height(52.dp).padding(bottom = 8.dp),
            ) { Text("Shoot bracket") }
        }
    }
}

private fun formatDuration(seconds: Int): String = when {
    seconds < 60 -> "$seconds s"
    seconds < 3600 -> "${seconds / 60} min ${seconds % 60} s"
    else -> "${seconds / 3600} h ${(seconds % 3600) / 60} min"
}

/** Draws the newest live-view frame; reads the frame state only here and in draw. */
@Composable
private fun LiveImage(frameState: State<LiveFrame?>) {
    val f = frameState.value
    if (f == null) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
            Spacer(Modifier.height(8.dp))
            Text("Starting live view…", color = Color.White.copy(alpha = 0.7f))
        }
        return
    }
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Live view" }) {
        val bmp = frameState.value?.bitmap ?: return@Canvas
        val scale = minOf(size.width / bmp.width, size.height / bmp.height)
        val w = (bmp.width * scale).toInt()
        val h = (bmp.height * scale).toInt()
        drawImage(
            bmp.asImageBitmap(),
            dstOffset = IntOffset(((size.width - w) / 2).toInt(), ((size.height - h) / 2).toInt()),
            dstSize = IntSize(w, h),
            filterQuality = FilterQuality.Low,
        )
    }
}

@Composable
private fun LiveHistogram(frameState: State<LiveFrame?>, modifier: Modifier) {
    frameState.value?.histogram?.let { Histogram(it, modifier) }
}
