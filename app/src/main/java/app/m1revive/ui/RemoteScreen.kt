package app.m1revive.ui

import android.content.res.Configuration
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.m1revive.CameraViewModel
import app.m1revive.camera.CameraSetting
import kotlinx.coroutines.delay
import kotlin.math.abs

private val exposureSettings = listOf(
    CameraSetting.MODE, CameraSetting.SHUTTER, CameraSetting.APERTURE, CameraSetting.ISO, CameraSetting.EV,
)

/** The always-visible picture settings, each a tap away. */
private val quickSettings = listOf(
    CameraSetting.WB, CameraSetting.FOCUS, CameraSetting.DRIVE, CameraSetting.METERING, CameraSetting.FORMAT,
)

private enum class RemoteSheet { ASSIST, MORE, TIMELAPSE, BRACKET }

/** A setting being adjusted on the slider over the picture, with the values it can take. */
private data class DialTarget(val setting: CameraSetting, val options: List<String>? = null)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RemoteScreen(vm: CameraViewModel, onOpenPhotos: () -> Unit = {}) {
    // Live view runs only while this screen is visible and the app is in the foreground.
    LifecycleResumeEffect(Unit) {
        vm.setRemoteWanted(true)
        onPauseOrDispose { vm.setRemoteWanted(false) }
    }

    // The live frame is read only inside LivePanel's draw code, so a new frame redraws the picture
    // and the fps counter instead of recomposing the whole screen.
    val frameState = vm.frame.collectAsStateWithLifecycle()
    val linkBusy by vm.linkBusy.collectAsStateWithLifecycle()
    val facesState = vm.faces.collectAsStateWithLifecycle()
    val trackState = vm.track.collectAsStateWithLifecycle()
    val motion by vm.motionShutter.collectAsStateWithLifecycle()
    val ringFixOffer by vm.ringFixOffer.collectAsStateWithLifecycle()
    if (ringFixOffer) {
        AlertDialog(
            onDismissRequest = vm::dismissRingFix,
            title = { Text("Unlock the lens ring?") },
            text = {
                Text(
                    "Autofocus has run, and after that the M1 ignores the lens ring in manual focus until it restarts. " +
                        "I can make the camera restart now. The live view drops and comes back in under a minute.",
                )
            },
            confirmButton = { TextButton(onClick = vm::unlockLensRing) { Text("Restart camera") } },
            dismissButton = { TextButton(onClick = vm::dismissRingFix) { Text("Not now") } },
        )
    }
    val status by vm.status.collectAsStateWithLifecycle()
    val shooting by vm.shooting.collectAsStateWithLifecycle()
    val sequence by vm.sequence.collectAsStateWithLifecycle()
    val gridIndex by vm.prefs.gridStyle.flow.collectAsStateWithLifecycle()
    val scope by vm.prefs.scope.flow.collectAsStateWithLifecycle()
    val peaking by vm.prefs.peaking.flow.collectAsStateWithLifecycle()
    val zebra by vm.prefs.zebra.flow.collectAsStateWithLifecycle()
    val falseColor by vm.prefs.falseColor.flow.collectAsStateWithLifecycle()
    val faces by vm.prefs.faces.flow.collectAsStateWithLifecycle()
    val faceAf by vm.faceAf.collectAsStateWithLifecycle()
    val smile by vm.smileShutter.collectAsStateWithLifecycle()
    val peakIndex by vm.prefs.peakColor.flow.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf<RemoteSheet?>(null) }
    var dial by remember { mutableStateOf<DialTarget?>(null) }
    val mode = status["ExposureMode"]

    // A setting the new mode doesn't allow (shutter in A mode, say) can't stay on the slider.
    val dialTarget = dial
    LaunchedEffect(mode, dialTarget) {
        if (dialTarget != null && !dialTarget.setting.editableIn(mode)) dial = null
    }

    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val assist = AssistUi(
        peaking = peaking,
        peakColor = Color(CameraViewModel.PEAK_COLORS[peakIndex.coerceIn(CameraViewModel.PEAK_COLORS.indices)]),
        zebra = zebra, falseColor = falseColor, scope = scope.coerceAtMost(1),
        grid = GridStyle.entries.getOrElse(gridIndex) { GridStyle.OFF },
        faces = faces, faceAf = faceAf, smile = smile,
        motion = motion, manualFocus = mode != null && status["FocusMode"] == "MF",
        // FAR/NEAR are only for lenses with no focus ring (the camera reports FocusSupport 2). On a lens with
        // a ring the camera ignores them, and they may upset the lens.
        mfButtons = mode != null && status["FocusMode"] == "MF" && status["FocusSupport"] == "2",
    )

    val live = @Composable { m: Modifier ->
        LivePanel(
            frameState = frameState, facesState = facesState, trackState = trackState, status = status, sequence = sequence, linkBusy = linkBusy,
            onDisconnect = if (landscape) null else vm::disconnect, assist = assist,
            onChip = { chip ->
                when (chip) {
                    AssistChip.PEAK -> { vm.prefs.peaking.value = !peaking; vm.applyAssist() }
                    AssistChip.ZEBRA -> { vm.prefs.zebra.value = !zebra; vm.applyAssist() }
                    AssistChip.FALSE -> vm.setFalseColor(!falseColor)
                    AssistChip.SCOPE -> vm.setScope(if (scope == 0) 1 else 0)
                    AssistChip.GRID -> vm.prefs.gridStyle.value = (gridIndex + 1) % GridStyle.entries.size
                    AssistChip.FACE -> vm.setFaces(!faces)
                }
            },
            onMore = { sheet = RemoteSheet.ASSIST },
            onFocus = vm::focusAt,
            onTrack = vm::startTracking,
            onStopTrack = vm::stopTracking,
            onMfStep = vm::manualFocusStep,
            onMfHoldStart = vm::startManualFocusHold,
            onMfHoldEnd = vm::stopManualFocusHold,
            modifier = m,
            liftBottom = if (dialTarget != null) 58.dp else 0.dp,
            bottomOverlay = {
                dialTarget?.let { t ->
                    DialOverlay(
                        setting = t.setting,
                        options = t.options ?: t.setting.optionsFor(status),
                        current = status[t.setting.statusKey],
                        onSet = { vm.set(t.setting, it) },
                        onClose = { dial = null },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(6.dp),
                    )
                }
            },
        )
    }
    val controls = @Composable { m: Modifier ->
        Controls(
            vm = vm, status = status, mode = mode, shooting = shooting, sequenceActive = sequence != null,
            dial = dial, landscape = landscape, onOpenPhotos = onOpenPhotos,
            onDial = { dial = if (dial?.setting == it.setting && dial?.options == it.options) null else it },
            onMore = { sheet = RemoteSheet.MORE }, modifier = m,
        )
    }
    if (landscape) {
        Row(Modifier.fillMaxSize()) {
            live(Modifier.fillMaxHeight().aspectRatio(4f / 3f))
            controls(Modifier.weight(1f).fillMaxHeight())
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            live(Modifier.fillMaxWidth().aspectRatio(4f / 3f))
            controls(Modifier.weight(1f).fillMaxWidth())
        }
    }

    when (sheet) {
        RemoteSheet.ASSIST -> AssistSheet(vm, onDismiss = { sheet = null })
        RemoteSheet.MORE -> MoreSheet(
            vm, status, busy = sequence != null,
            onTimeLapse = { sheet = RemoteSheet.TIMELAPSE }, onBracket = { sheet = RemoteSheet.BRACKET },
            onDismiss = { sheet = null },
        )
        RemoteSheet.TIMELAPSE -> TimeLapseSheet(vm, onDismiss = { sheet = null })
        RemoteSheet.BRACKET -> BracketSheet(vm, mode, onDismiss = { sheet = null })
        null -> {}
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Controls(
    vm: CameraViewModel,
    status: Map<String, String>,
    mode: String?,
    shooting: Boolean,
    sequenceActive: Boolean,
    dial: DialTarget?,
    landscape: Boolean,
    onOpenPhotos: () -> Unit,
    onDial: (DialTarget) -> Unit,
    onMore: () -> Unit,
    modifier: Modifier,
) {
    val hintSeen by vm.prefs.swipeHintSeen.flow.collectAsStateWithLifecycle()
    Column(
        modifier.padding(horizontal = if (landscape) 8.dp else 12.dp, vertical = if (landscape) 6.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(if (landscape) 6.dp else 10.dp),
    ) {
        val tiles = @Composable {
            // ---- Exposure: tap for the slider, or swipe a value up or down ----
            val exposure = @Composable { s: CameraSetting, m: Modifier ->
                ExposureTile(
                    vm, s, status, mode, highlighted = dial?.setting == s && dial.options == null,
                    onTap = { onDial(DialTarget(s)) }, modifier = m, compact = landscape,
                )
            }
            val quick = @Composable { s: CameraSetting, m: Modifier ->
                QuickTile(
                    vm, s, status, mode, modifier = m, compact = landscape,
                    highlighted = dial?.setting == s,
                    onKelvin = { onDial(DialTarget(CameraSetting.WB, kelvinOptions())) },
                )
            }
            if (landscape) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    exposureSettings.forEach { exposure(it, Modifier.width(80.dp)) }
                    quickSettings.forEach { quick(it, Modifier.width(80.dp)) }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    exposureSettings.forEach { exposure(it, Modifier.weight(1f)) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    quickSettings.forEach { quick(it, Modifier.weight(1f)) }
                }
                if (!hintSeen) {
                    Text(
                        "Tap a value for a slider, or swipe it up and down.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            PillButton("More: scenes, timer, time-lapse, size…", false, onMore, Modifier.fillMaxWidth(), height = if (landscape) 38.dp else 44.dp)
        }
        if (landscape) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) { tiles() }
        } else {
            tiles()
            Box(Modifier.weight(1f))
        }
        ShutterRow(vm, shooting, sequenceActive, onOpenPhotos, Modifier.fillMaxWidth().padding(bottom = if (landscape) 0.dp else 16.dp))
    }
}

private fun kelvinOptions(): List<String> = CameraSetting.WB.options.filter { o -> o.all { it.isDigit() } }

/**
 * One exposure value. Tap for the slider over the picture; swipe up for the next value, down for
 * the previous one. The mode tile opens a menu that names each mode.
 */
@Composable
private fun ExposureTile(
    vm: CameraViewModel,
    setting: CameraSetting,
    status: Map<String, String>,
    mode: String?,
    highlighted: Boolean,
    onTap: () -> Unit,
    modifier: Modifier,
    compact: Boolean = false,
) {
    val enabled = setting.editableIn(mode)
    val current = status[setting.statusKey]
    val options = setting.optionsFor(status)
    var pending by remember { mutableStateOf<String?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val latestOptions by rememberUpdatedState(options)
    val latestCurrent by rememberUpdatedState(current)

    // Send the value once the finger has stopped moving, so a long swipe is one command.
    LaunchedEffect(pending) {
        val value = pending ?: return@LaunchedEffect
        delay(350)
        vm.set(setting, value)
        pending = null
    }

    val shown = pending ?: current
    val text = when (setting) {
        CameraSetting.ISO -> shown ?: "–"
        CameraSetting.MODE -> if (shown == null) "–" else if (shown == "Auto") "Auto" else shown
        else -> setting.pretty(shown)
    }
    val sub = when {
        setting == CameraSetting.ISO && shown == "Auto" -> status["ISOAutoValue"]
        setting == CameraSetting.MODE -> setting.short(shown).takeIf { it != text }
        else -> null
    }

    Box(modifier) {
        Tile(
            label = setting.label, value = text, sub = sub, enabled = enabled,
            highlighted = highlighted || pending != null, accent = pending != null, compact = compact,
            onClick = { if (setting == CameraSetting.MODE) menuOpen = true else onTap() },
            extra = Modifier.pointerInput(enabled) {
                if (!enabled) return@pointerInput
                var acc = 0f
                val step = 30.dp.toPx()
                detectVerticalDragGestures(onDragStart = { acc = 0f }, onDragEnd = { acc = 0f }, onDragCancel = { acc = 0f }) { change, dy ->
                    change.consume()
                    acc += dy
                    while (abs(acc) >= step) {
                        val dir = if (acc < 0) 1 else -1 // up = next value
                        acc += if (dir > 0) step else -step
                        val opts = latestOptions
                        val base = pending ?: latestCurrent
                        val index = opts.indexOf(base).takeIf { it >= 0 } ?: opts.indexOf(latestCurrent)
                        val next = (index + dir).coerceIn(0, opts.lastIndex)
                        if (index >= 0 && next != index) {
                            pending = opts[next]
                            vm.prefs.swipeHintSeen.value = true
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                }
            },
        )
        if (setting == CameraSetting.MODE) {
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                setting.options.forEach { o ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(
                                    if (o == "Auto") "Auto" else "${setting.pretty(o)}  ($o)",
                                    fontWeight = if (o == current) FontWeight.Bold else FontWeight.Normal,
                                    color = if (o == current) Amber else MaterialTheme.colorScheme.onSurface,
                                )
                                setting.hint(o)?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        },
                        onClick = { menuOpen = false; vm.set(setting, o) },
                    )
                }
            }
        }
    }
}

/** A picture setting that is always on screen: tap to pick from a menu right beside it. */
@Composable
private fun QuickTile(
    vm: CameraViewModel,
    setting: CameraSetting,
    status: Map<String, String>,
    mode: String?,
    highlighted: Boolean,
    modifier: Modifier,
    compact: Boolean,
    onKelvin: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val enabled = setting.editableIn(mode)
    val current = status[setting.statusKey]
    Box(modifier) {
        Tile(
            label = setting.label.replace("White balance", "WB"), value = setting.short(current), sub = null, enabled = enabled,
            highlighted = highlighted || open, accent = false, compact = true, small = true, onClick = { open = true },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val options = if (setting == CameraSetting.WB) setting.options.filter { !it.all { c -> c.isDigit() } } else setting.options
            options.forEach { o ->
                DropdownMenuItem(
                    text = {
                        Text(
                            setting.pretty(o),
                            fontWeight = if (o == current) FontWeight.Bold else FontWeight.Normal,
                            color = if (o == current) Amber else MaterialTheme.colorScheme.onSurface,
                        )
                    },
                    onClick = { open = false; vm.set(setting, o) },
                )
            }
            if (setting == CameraSetting.WB) {
                DropdownMenuItem(
                    text = {
                        Text(
                            if (current?.all { it.isDigit() } == true) "Colour temperature: ${current}K…" else "Colour temperature…",
                            color = if (current?.all { it.isDigit() } == true) Amber else MaterialTheme.colorScheme.onSurface,
                        )
                    },
                    onClick = { open = false; onKelvin() },
                )
            }
        }
    }
}

@Composable
private fun Tile(
    label: String,
    value: String,
    sub: String?,
    enabled: Boolean,
    highlighted: Boolean,
    accent: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
    small: Boolean = false,
    extra: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(BorderStroke(if (highlighted) 1.5.dp else 1.dp, if (highlighted) Amber else MaterialTheme.colorScheme.surfaceVariant), shape)
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.4f)
            .then(extra)
            .heightIn(min = if (small) 52.dp else if (compact) 62.dp else 76.dp)
            .padding(horizontal = 3.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(
            value,
            style = when {
                small -> MaterialTheme.typography.labelLarge
                value.length > 5 -> MaterialTheme.typography.titleSmall
                else -> MaterialTheme.typography.titleMedium
            },
            fontFamily = if (small) FontFamily.Default else FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            color = if (accent) Amber else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
        if (sub != null) Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun PillButton(text: String, active: Boolean, onClick: () -> Unit, modifier: Modifier, height: androidx.compose.ui.unit.Dp = 44.dp) {
    Box(
        modifier
            .height(height)
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            if (active) Box(Modifier.size(7.dp).clip(CircleShape).background(Amber))
        }
    }
}

@Composable
private fun ShutterRow(vm: CameraViewModel, shooting: Boolean, sequenceActive: Boolean, onOpenPhotos: () -> Unit, modifier: Modifier) {
    val lastShot by vm.lastShot.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    Box(modifier.heightIn(min = 90.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.align(Alignment.CenterStart).padding(start = 8.dp).size(56.dp).clip(CircleShape)
                .border(1.5.dp, MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                .clickable(onClick = vm::autoFocus),
            contentAlignment = Alignment.Center,
        ) { Text("AF", style = MaterialTheme.typography.labelLarge) }

        if (sequenceActive) StopButton(onClick = vm::stopSequence)
        else ShutterButton(busy = shooting, onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            vm.shoot()
        })

        lastShot?.let { (file, bmp) ->
            Box(
                Modifier.align(Alignment.CenterEnd).padding(end = 8.dp).size(56.dp)
                    .clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(onClick = onOpenPhotos),
                contentAlignment = Alignment.Center,
            ) {
                if (bmp != null) Image(bmp.asImageBitmap(), file.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
    }
}

@Composable
private fun ShutterButton(busy: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 0.92f else 1f, label = "shutter")
    Box(
        Modifier
            .requiredSize(84.dp)
            .scale(press)
            .clip(CircleShape)
            .border(4.dp, Color.White, CircleShape)
            .clickable(interactionSource = source, indication = null, enabled = !busy, onClick = onClick)
            .padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.fillMaxSize().clip(CircleShape).background(if (busy) Color.Gray else Amber))
        if (busy) CircularProgressIndicator(Modifier.width(36.dp).height(36.dp), color = Color.White, strokeWidth = 3.dp)
    }
}

@Composable
private fun StopButton(onClick: () -> Unit) {
    Box(
        Modifier.requiredSize(84.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFFFF5252)))
    }
}
