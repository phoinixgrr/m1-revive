package app.m1revive.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.m1revive.Sequence
import app.m1revive.camera.CameraSetting
import app.m1revive.camera.LiveFrame
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Composition guides drawn over the live picture. */
enum class GridStyle(val label: String) {
    OFF("Off"), THIRDS("Thirds"), GOLDEN("Golden ratio"), DIAGONAL("Diagonals"), CENTER("Centre"),
}

/**
 * The live picture with everything drawn on it: assists, grid, histogram, readouts. Pinch to
 * magnify (to check focus), drag to pan, double-tap to reset, tap to focus.
 */
@Composable
fun LivePanel(
    frameState: State<LiveFrame?>,
    status: Map<String, String>,
    sequence: Sequence?,
    gridStyle: GridStyle,
    showHistogram: Boolean,
    peaking: Boolean,
    peakColor: Color,
    zebra: Boolean,
    onFocus: (nx: Float, ny: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var focusMark by remember { mutableStateOf<Offset?>(null) }

    LaunchedEffect(focusMark) {
        if (focusMark != null) {
            delay(1_200)
            focusMark = null
        }
    }

    Box(
        modifier
            .background(Color.Black)
            .clipToBounds()
            .pointerInput(Unit) {
                detectTransformGestures { _, panChange, zoomChange, _ ->
                    val z = (zoom * zoomChange).coerceIn(1f, 6f)
                    zoom = z
                    val maxX = size.width * (z - 1) / 2f
                    val maxY = size.height * (z - 1) / 2f
                    pan = if (z <= 1f) Offset.Zero
                    else Offset((pan.x + panChange.x).coerceIn(-maxX, maxX), (pan.y + panChange.y).coerceIn(-maxY, maxY))
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { zoom = 1f; pan = Offset.Zero },
                    onTap = { p ->
                        focusMark = p
                        // Undo the zoom: the picture is drawn at c + (x - c) * zoom + pan.
                        val c = Offset(size.width / 2f, size.height / 2f)
                        val x = c.x + (p.x - c.x - pan.x) / zoom
                        val y = c.y + (p.y - c.y - pan.y) / zoom
                        onFocus((x / size.width).coerceIn(0f, 1f), (y / size.height).coerceIn(0f, 1f))
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                scaleX = zoom; scaleY = zoom
                translationX = pan.x; translationY = pan.y
            },
        ) {
            LiveImage(frameState, showOverlay = peaking || zebra)
            if (gridStyle != GridStyle.OFF) GridOverlay(gridStyle)
        }

        // ---- readouts ----
        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.35f)).padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val battery = status["BatteryLevel"]
                val shots = status["SurplusPhotoCnts"]
                if (battery != null) StatChip("Battery ", "$battery%", "", NeonGreen) else Spacer(Modifier)
                if (shots != null) StatChip("", shots, " shots left", Amber) else Spacer(Modifier)
                FpsText(frameState)
            }
            if ((status["BatteryLevel"]?.toIntOrNull() ?: 100) <= 15) {
                Text(
                    "Battery low: the camera may switch off",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp)
                        .background(Color(0xFFD32F2F), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }

        Column(Modifier.align(Alignment.BottomStart).padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            sequence?.let { SequenceBanner(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (peaking) Tag("PEAK", peakColor)
                if (zebra) Tag("ZEBRA", Color.White)
                if (zoom > 1.05f) Tag("%.1f×".format(zoom), Amber)
            }
        }
        if (showHistogram) {
            LiveHistogram(frameState, Modifier.align(Alignment.BottomEnd).padding(8.dp).size(width = 128.dp, height = 56.dp))
        }
        focusMark?.let { p ->
            Canvas(Modifier.fillMaxSize()) {
                val s = 72.dp.toPx()
                drawRect(Amber, topLeft = Offset(p.x - s / 2, p.y - s / 2), size = Size(s, s), style = Stroke(width = 2.dp.toPx()))
            }
        }
    }
}

/** Draws the newest frame and its assist overlay; the frame is read only in draw, not in composition. */
@Composable
private fun LiveImage(frameState: State<LiveFrame?>, showOverlay: Boolean) {
    val hasFrame by remember { derivedStateOf { frameState.value != null } }
    if (!hasFrame) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                Spacer(Modifier.height(8.dp))
                Text("Starting live view…", color = Color.White.copy(alpha = 0.7f))
            }
        }
        return
    }
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Live view" }) {
        val frame = frameState.value ?: return@Canvas
        val bmp = frame.bitmap
        val scale = minOf(size.width / bmp.width, size.height / bmp.height)
        val w = (bmp.width * scale).toInt()
        val h = (bmp.height * scale).toInt()
        val at = IntOffset(((size.width - w) / 2).toInt(), ((size.height - h) / 2).toInt())
        drawImage(bmp.asImageBitmap(), dstOffset = at, dstSize = IntSize(w, h), filterQuality = FilterQuality.Low)
        if (showOverlay) frame.overlay?.let {
            drawImage(it.asImageBitmap(), dstOffset = at, dstSize = IntSize(w, h), filterQuality = FilterQuality.None)
        }
    }
}

@Composable
private fun FpsText(frameState: State<LiveFrame?>) {
    val fps by remember { derivedStateOf { frameState.value?.fps?.roundToInt() ?: 0 } }
    Text(
        if (fps > 0) "$fps fps" else "",
        style = MaterialTheme.typography.labelMedium,
        color = Color.White.copy(alpha = 0.6f),
    )
}

/** A readout on a dark chip: the words in white, the number in [color] and bold, so it stands out. */
@Composable
fun StatChip(before: String, value: String, after: String, color: Color) {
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
private fun Tag(text: String, color: Color) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = color,
        modifier = Modifier.background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

@Composable
private fun GridOverlay(style: GridStyle) {
    Canvas(Modifier.fillMaxSize()) {
        val c = Color.White.copy(alpha = 0.4f)
        val w = 1.dp.toPx()
        fun v(f: Float) = drawLine(c, Offset(size.width * f, 0f), Offset(size.width * f, size.height), w)
        fun h(f: Float) = drawLine(c, Offset(0f, size.height * f), Offset(size.width, size.height * f), w)
        when (style) {
            GridStyle.OFF -> {}
            GridStyle.THIRDS -> { v(1f / 3); v(2f / 3); h(1f / 3); h(2f / 3) }
            GridStyle.GOLDEN -> { v(0.382f); v(0.618f); h(0.382f); h(0.618f) }
            GridStyle.DIAGONAL -> {
                drawLine(c, Offset(0f, 0f), Offset(size.width, size.height), w)
                drawLine(c, Offset(size.width, 0f), Offset(0f, size.height), w)
                v(0.5f); h(0.5f)
            }
            GridStyle.CENTER -> {
                val cx = size.width / 2
                val cy = size.height / 2
                val arm = 18.dp.toPx()
                drawLine(c, Offset(cx - arm, cy), Offset(cx + arm, cy), w * 2)
                drawLine(c, Offset(cx, cy - arm), Offset(cx, cy + arm), w * 2)
                drawRect(c, topLeft = Offset(cx - size.width / 6, cy - size.height / 6), size = Size(size.width / 3, size.height / 3), style = Stroke(w))
            }
        }
    }
}

@Composable
private fun LiveHistogram(frameState: State<LiveFrame?>, modifier: Modifier) {
    val bins = frameState.value?.histogram ?: return
    Canvas(modifier.background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp)).padding(4.dp)) {
        val max = (bins.maxOrNull() ?: 1).coerceAtLeast(1).toFloat()
        val total = bins.sum().coerceAtLeast(1)
        val bw = size.width / bins.size
        // Tint the end bins when a visible share of pixels is clipped to white or black.
        val whiteClipped = (bins[bins.size - 1] + bins[bins.size - 2]) * 100 / total >= 2
        val blackClipped = (bins[0] + bins[1]) * 100 / total >= 5
        bins.forEachIndexed { i, v ->
            val h = size.height * (v / max)
            val color = when {
                whiteClipped && i >= bins.size - 2 -> Color(0xFFFF5252)
                blackClipped && i <= 1 -> Color(0xFF64B5F6)
                else -> Color.White.copy(alpha = 0.85f)
            }
            drawRect(color, topLeft = Offset(i * bw, size.height - h), size = Size(bw, h))
        }
    }
}

@Composable
private fun SequenceBanner(seq: Sequence) {
    val text = when (seq) {
        is Sequence.TimeLapse -> {
            val of = if (seq.total == 0) "" else " / ${seq.total}"
            val next = if (seq.nextInSeconds > 0) " · next in ${seq.nextInSeconds}s" else " · shooting"
            "Time-lapse ${seq.done}$of$next"
        }
        is Sequence.Timer -> "Self-timer ${seq.secondsLeft}…"
        is Sequence.Bracket -> "Bracket ${seq.done + 1} / ${seq.total} · EV ${CameraSetting.EV.pretty(seq.ev)}"
    }
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = Color.Black,
        modifier = Modifier.background(Amber, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}
