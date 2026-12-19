package app.m1revive.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.m1revive.camera.CameraSetting
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * A slider over the live picture for one ordered setting (shutter, aperture, ISO, EV, colour
 * temperature). Drag and the value changes with a tick; the camera is told once you pause, so you
 * watch the picture change while you adjust.
 */
@Composable
fun DialOverlay(
    setting: CameraSetting,
    options: List<String>,
    current: String?,
    onSet: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (options.isEmpty()) return
    var pending by remember(setting) { mutableStateOf<String?>(null) }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(pending) {
        val value = pending ?: return@LaunchedEffect
        delay(250)
        onSet(value)
        pending = null
    }
    val shown = pending ?: current
    val index = options.indexOf(shown).coerceAtLeast(0)
    val last = options.lastIndex

    fun move(to: Int) {
        val i = to.coerceIn(0, last)
        if (options[i] != shown) {
            pending = options[i]
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black.copy(alpha = 0.72f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.widthIn(min = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(setting.label.uppercase(), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.6f))
            Text(
                if (setting == CameraSetting.ISO) (shown ?: "–") else setting.pretty(shown),
                style = MaterialTheme.typography.titleMedium,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = if (pending != null) Amber else Color.White,
                maxLines = 1,
            )
        }
        Step("−") { move(index - 1) }
        Slider(
            value = index.toFloat(),
            onValueChange = { move(it.roundToInt()) },
            valueRange = 0f..last.toFloat().coerceAtLeast(1f),
            steps = (last - 1).coerceAtLeast(0),
            colors = SliderDefaults.colors(
                thumbColor = Amber, activeTrackColor = Amber,
                inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                activeTickColor = Color.Transparent, inactiveTickColor = Color.White.copy(alpha = if (last <= 40) 0.35f else 0f),
            ),
            modifier = Modifier.weight(1f),
        )
        Step("+") { move(index + 1) }
        if (setting == CameraSetting.EV) Step("0") { move(options.indexOf("0.0")) }
        Step("✕", onClick = onClose)
    }
}

@Composable
private fun Step(text: String, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = Color.White,
        modifier = Modifier
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.14f))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
    )
}
