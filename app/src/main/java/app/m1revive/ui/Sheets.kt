package app.m1revive.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.m1revive.CameraViewModel
import app.m1revive.Scene
import app.m1revive.Scenes
import app.m1revive.camera.CameraSetting

/** Switch on a labelled row, used by the sheets and Settings. */
@Composable
internal fun SwitchRow(title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onChange(!checked) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AssistSheet(vm: CameraViewModel, onDismiss: () -> Unit) {
    val peaking by vm.prefs.peaking.flow.collectAsStateWithLifecycle()
    val zebra by vm.prefs.zebra.flow.collectAsStateWithLifecycle()
    val peakColor by vm.prefs.peakColor.flow.collectAsStateWithLifecycle()
    val histogram by vm.prefs.histogram.flow.collectAsStateWithLifecycle()
    val grid by vm.prefs.gridStyle.flow.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Assist", style = MaterialTheme.typography.titleLarge)
            Text(
                "Pinch the live view to magnify it for a focus check. Double-tap to reset.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            SwitchRow(
                "Focus peaking", "Outlines what is sharp, in the colour below",
                peaking, { vm.prefs.peaking.value = it; vm.applyAssist() },
            )
            if (peaking) {
                Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    CameraViewModel.PEAK_COLORS.forEachIndexed { i, c ->
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(Color(c))
                                .border(if (i == peakColor) BorderStroke(3.dp, Color.White) else BorderStroke(0.dp, Color.Transparent), CircleShape)
                                .clickable { vm.prefs.peakColor.value = i; vm.applyAssist() },
                        )
                    }
                }
            }
            SwitchRow(
                "Zebras", "Dark stripes over highlights that are about to clip",
                zebra, { vm.prefs.zebra.value = it; vm.applyAssist() },
            )
            SwitchRow("Histogram", "Ends turn red or blue when highlights or shadows clip", histogram, { vm.setHistogram(it) })
            Text("Grid", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 16.dp)) {
                GridStyle.entries.forEachIndexed { i, g ->
                    FilterChip(selected = grid == i, onClick = { vm.prefs.gridStyle.value = i }, label = { Text(g.label) })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ModesSheet(vm: CameraViewModel, busy: Boolean, onTimeLapse: () -> Unit, onBracket: () -> Unit, onDismiss: () -> Unit) {
    val selfTimer by vm.prefs.selfTimer.flow.collectAsStateWithLifecycle()
    val autoSave by vm.prefs.autoSave.flow.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Shooting", style = MaterialTheme.typography.titleLarge)
            Text("Self-timer", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0 to "Off", 2 to "2 s", 5 to "5 s", 10 to "10 s").forEach { (s, label) ->
                    FilterChip(selected = selfTimer == s, onClick = { vm.prefs.selfTimer.value = s }, label = { Text(label) })
                }
            }
            SwitchRow(
                "Save to phone after each shot", "New photos are copied to DCIM/M1 Revive",
                autoSave, { vm.prefs.autoSave.value = it },
            )
            Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onTimeLapse, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp)) { Text("Time-lapse") }
                OutlinedButton(onClick = onBracket, enabled = !busy, modifier = Modifier.weight(1f).height(52.dp)) { Text("Bracketing") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ScenesSheet(vm: CameraViewModel, onDismiss: () -> Unit) {
    val custom by vm.scenes.collectAsStateWithLifecycle()
    var naming by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Scenes", style = MaterialTheme.typography.titleLarge)
            Text(
                "One tap sets the mode, exposure and look together.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = 2) {
                Scenes.builtIn.forEach { SceneCard(it, onClick = { vm.applyScene(it); onDismiss() }, onDelete = null) }
                custom.forEach { SceneCard(it, onClick = { vm.applyScene(it); onDismiss() }, onDelete = { vm.deleteScene(it) }) }
            }
            OutlinedButton(onClick = { naming = true }, modifier = Modifier.fillMaxWidth().height(52.dp).padding(bottom = 0.dp)) {
                Text("Save current settings as a scene")
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    if (naming) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text("Name this scene") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it.take(24) }, singleLine = true, label = { Text("e.g. Sunday walk") }) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = { vm.saveScene(name); naming = false }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun FlowRowScope.SceneCard(scene: Scene, onClick: () -> Unit, onDelete: (() -> Unit)?) {
    Column(
        Modifier
            .weight(1f)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(scene.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1)
            if (onDelete != null) {
                Text(
                    "✕", color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clip(CircleShape).clickable(onClick = onDelete).padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        Text(
            scene.summary().ifEmpty { "Camera settings" },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
        )
    }
}

/** Everything that isn't one of the five exposure tiles, as tappable cards. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun CameraMenuSheet(status: Map<String, String>, mode: String?, onPick: (CameraSetting) -> Unit, onDismiss: () -> Unit) {
    val items = listOf(
        CameraSetting.WB, CameraSetting.FOCUS, CameraSetting.METERING, CameraSetting.DRIVE,
        CameraSetting.FORMAT, CameraSetting.SIZE, CameraSetting.ASPECT, CameraSetting.COLOR,
    )
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Camera menu", style = MaterialTheme.typography.titleLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = 2) {
                items.forEach { s ->
                    val enabled = s.editableIn(mode)
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable(enabled = enabled) { onPick(s) }
                            .alpha(if (enabled) 1f else 0.45f)
                            .padding(12.dp),
                    ) {
                        Text(s.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(s.pretty(status[s.statusKey]), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** The list of values for one setting. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OptionSheet(setting: CameraSetting, status: Map<String, String>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        val options = setting.optionsFor(status)
        val current = status[setting.statusKey]
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = (options.indexOf(current) - 3).coerceAtLeast(0))
        Text(setting.label, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        LazyColumn(state = listState, modifier = Modifier.navigationBarsPadding()) {
            items(options) { option ->
                val selected = option == current
                Text(
                    setting.pretty(option),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = if (selected) Amber else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth().clickable { onPick(option) }.padding(horizontal = 24.dp, vertical = 14.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun TimeLapseSheet(vm: CameraViewModel, onDismiss: () -> Unit) {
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
internal fun BracketSheet(vm: CameraViewModel, mode: String?, onDismiss: () -> Unit) {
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

