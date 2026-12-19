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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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

private enum class RemoteSheet { ASSIST, MODES, SCENES, MENU, TIMELAPSE, BRACKET }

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
    val status by vm.status.collectAsStateWithLifecycle()
    val shooting by vm.shooting.collectAsStateWithLifecycle()
    val sequence by vm.sequence.collectAsStateWithLifecycle()
    val gridIndex by vm.prefs.gridStyle.flow.collectAsStateWithLifecycle()
    val histogram by vm.prefs.histogram.flow.collectAsStateWithLifecycle()
    val peaking by vm.prefs.peaking.flow.collectAsStateWithLifecycle()
    val zebra by vm.prefs.zebra.flow.collectAsStateWithLifecycle()
    val peakIndex by vm.prefs.peakColor.flow.collectAsStateWithLifecycle()
    val keepAwake by vm.prefs.keepAwake.flow.collectAsStateWithLifecycle()
    val selfTimer by vm.prefs.selfTimer.flow.collectAsStateWithLifecycle()
    val autoSave by vm.prefs.autoSave.flow.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf<RemoteSheet?>(null) }
    var picking by remember { mutableStateOf<CameraSetting?>(null) }
    val mode = status["ExposureMode"]

    val view = LocalView.current
    DisposableEffect(keepAwake) {
        view.keepScreenOn = keepAwake
        onDispose { view.keepScreenOn = false }
    }

    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val peakColor = Color(CameraViewModel.PEAK_COLORS[peakIndex.coerceIn(CameraViewModel.PEAK_COLORS.indices)])
    val grid = GridStyle.entries.getOrElse(gridIndex) { GridStyle.OFF }

    val live = @Composable { m: Modifier ->
        LivePanel(
            frameState = frameState, status = status, sequence = sequence, gridStyle = grid,
            showHistogram = histogram, peaking = peaking, peakColor = peakColor, zebra = zebra,
            onFocus = vm::focusAt, modifier = m,
        )
    }
    val controls = @Composable { m: Modifier ->
        Controls(
            vm = vm, status = status, mode = mode, shooting = shooting, sequenceActive = sequence != null,
            assistOn = peaking || zebra || histogram || grid != GridStyle.OFF,
            shootingOn = selfTimer > 0 || autoSave,
            landscape = landscape, onOpenPhotos = onOpenPhotos,
            onSheet = { sheet = it }, onPick = { picking = it }, modifier = m,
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
        RemoteSheet.MODES -> ModesSheet(
            vm, busy = sequence != null,
            onTimeLapse = { sheet = RemoteSheet.TIMELAPSE }, onBracket = { sheet = RemoteSheet.BRACKET },
            onDismiss = { sheet = null },
        )
        RemoteSheet.SCENES -> ScenesSheet(vm, onDismiss = { sheet = null })
        RemoteSheet.MENU -> CameraMenuSheet(status, mode, onPick = { sheet = null; picking = it }, onDismiss = { sheet = null })
        RemoteSheet.TIMELAPSE -> TimeLapseSheet(vm, onDismiss = { sheet = null })
        RemoteSheet.BRACKET -> BracketSheet(vm, mode, onDismiss = { sheet = null })
        null -> {}
    }
    picking?.let { setting ->
        OptionSheet(setting, status, onPick = { vm.set(setting, it); picking = null }, onDismiss = { picking = null })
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
    assistOn: Boolean,
    shootingOn: Boolean,
    landscape: Boolean,
    onOpenPhotos: () -> Unit,
    onSheet: (RemoteSheet) -> Unit,
    onPick: (CameraSetting) -> Unit,
    modifier: Modifier,
) {
    val hintSeen by vm.prefs.swipeHintSeen.flow.collectAsStateWithLifecycle()
    Column(
        modifier.padding(horizontal = if (landscape) 8.dp else 12.dp, vertical = if (landscape) 6.dp else 10.dp),
        verticalArrangement = if (landscape) Arrangement.spacedBy(6.dp, Alignment.CenterVertically) else Arrangement.spacedBy(10.dp),
    ) {
        // ---- Exposure tiles: tap for the list, swipe up or down to step ----
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (landscape) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    exposureSettings.forEach { s ->
                        ExposureTile(vm, s, status, mode, onTap = { onPick(s) }, modifier = Modifier.width(80.dp), compact = true)
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    exposureSettings.forEach { s ->
                        ExposureTile(vm, s, status, mode, onTap = { onPick(s) }, modifier = Modifier.weight(1f))
                    }
                }
            }
            if (!hintSeen) {
                Text(
                    "Swipe a value up or down to change it, or tap for the list.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // ---- Tools ----
        val pills = listOf(
            Triple("Assist", assistOn, RemoteSheet.ASSIST), Triple("Shooting", shootingOn, RemoteSheet.MODES),
            Triple("Scenes", false, RemoteSheet.SCENES), Triple("Menu", false, RemoteSheet.MENU),
        )
        // Four across in portrait; two by two in landscape, where the column is narrow.
        pills.chunked(if (landscape) 2 else 4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { (label, on, target) -> PillButton(label, on, { onSheet(target) }, Modifier.weight(1f), height = if (landscape) 38.dp else 44.dp) }
            }
        }

        if (!landscape) Box(Modifier.weight(1f))

        // ---- Shutter ----
        ShutterRow(vm, shooting, sequenceActive, onOpenPhotos, Modifier.fillMaxWidth().padding(bottom = if (landscape) 0.dp else 16.dp))
    }
}

/** One exposure value. Swipe up for the next value, down for the previous one; tap for the list. */
@Composable
private fun ExposureTile(
    vm: CameraViewModel,
    setting: CameraSetting,
    status: Map<String, String>,
    mode: String?,
    onTap: () -> Unit,
    modifier: Modifier,
    compact: Boolean = false,
) {
    val enabled = setting.editableIn(mode)
    val current = status[setting.statusKey]
    val options = setting.optionsFor(status)
    var pending by remember { mutableStateOf<String?>(null) }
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
    val text = when {
        setting == CameraSetting.ISO && shown == "Auto" -> "Auto"
        setting == CameraSetting.ISO -> shown ?: "–"
        else -> setting.pretty(shown)
    }
    val sub = if (setting == CameraSetting.ISO && shown == "Auto") status["ISOAutoValue"] else null

    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(
                BorderStroke(if (pending != null) 1.5.dp else 1.dp, if (pending != null) Amber else MaterialTheme.colorScheme.surfaceVariant),
                RoundedCornerShape(14.dp),
            )
            .clickable(enabled = enabled, onClick = onTap)
            .alpha(if (enabled) 1f else 0.4f)
            .pointerInput(enabled) {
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
            }
            .heightIn(min = if (compact) 62.dp else 76.dp)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(setting.label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(
            text,
            style = MaterialTheme.typography.titleMedium,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            color = if (pending != null) Amber else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
        if (sub != null) Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
