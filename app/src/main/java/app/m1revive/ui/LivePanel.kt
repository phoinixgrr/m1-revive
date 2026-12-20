package app.m1revive.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import app.m1revive.camera.FaceBox
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.rememberCoroutineScope
import app.m1revive.camera.TrackState
import kotlinx.coroutines.launch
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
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
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close

/** Composition guides drawn over the live picture. */
enum class GridStyle(val label: String) {
    OFF("Off"), THIRDS("Thirds"), GOLDEN("Golden ratio"), DIAGONAL("Diagonals"), CENTER("Centre"),
}

/** Everything the live view is told to draw besides the picture itself. */
data class AssistUi(
    val peaking: Boolean, val peakColor: Color, val zebra: Boolean, val falseColor: Boolean,
    val scope: Int, val grid: GridStyle, val faces: Boolean, val faceAf: Boolean, val smile: Boolean,
    val motion: Boolean = false, val manualFocus: Boolean = false, val mfButtons: Boolean = false,
)

/** The small switches down the edge of the live view. */
enum class AssistChip(val label: String) {
    PEAK("PEAK"), ZEBRA("ZEBRA"), FALSE("FALSE"), SCOPE("EXPO"), GRID("GRID"), FACE("FACE"),
}

/**
 * The live picture with everything drawn on it: assists, grid, scopes, faces, readouts. Pinch to
 * magnify (to check focus), drag to pan, double-tap to reset, tap to focus.
 */
@Composable
fun LivePanel(
    frameState: State<LiveFrame?>,
    facesState: State<List<FaceBox>>,
    trackState: State<TrackState?>,
    status: Map<String, String>,
    sequence: Sequence?,
    linkBusy: Boolean,
    onDisconnect: (() -> Unit)?,
    assist: AssistUi,
    onChip: (AssistChip) -> Unit,
    onMore: () -> Unit,
    onFocus: (nx: Float, ny: Float) -> Unit,
    onTrack: (nx: Float, ny: Float) -> Unit,
    onStopTrack: () -> Unit,
    onMfStep: (far: Boolean) -> Unit,
    onMfHoldStart: (far: Boolean) -> Unit,
    onMfHoldEnd: () -> Unit,
    modifier: Modifier = Modifier,
    liftBottom: Dp = 0.dp,
    bottomOverlay: @Composable BoxScope.() -> Unit = {},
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
                // Undo the zoom: the picture is drawn at c + (x - c) * zoom + pan.
                fun toPicture(p: Offset): Offset {
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val x = c.x + (p.x - c.x - pan.x) / zoom
                    val y = c.y + (p.y - c.y - pan.y) / zoom
                    return Offset((x / size.width).coerceIn(0f, 1f), (y / size.height).coerceIn(0f, 1f))
                }
                detectTapGestures(
                    onDoubleTap = { zoom = 1f; pan = Offset.Zero },
                    onLongPress = { p ->
                        val n = toPicture(p)
                        focusMark = p
                        onTrack(n.x, n.y)
                    },
                    onTap = { p ->
                        focusMark = p
                        // A tap ends tracking and focuses where you tapped.
                        if (trackState.value != null) onStopTrack()
                        val n = toPicture(p)
                        onFocus(n.x, n.y)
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
            LiveImage(frameState, showOverlay = assist.peaking || assist.zebra || assist.falseColor)
            if (assist.grid != GridStyle.OFF) GridOverlay(assist.grid)
            if (assist.faces) FacesOverlay(frameState, facesState)
            TrackOverlay(frameState, trackState)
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
                // Battery and shots left side by side on the left, the frame rate on the right.
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (battery != null) StatChip("Battery ", "$battery%", "", NeonGreen)
                    if (shots != null) StatChip("", shots, " shots left", Amber)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    FpsText(frameState)
                    if (onDisconnect != null) {
                        IconButton(onClick = onDisconnect, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = "Disconnect", tint = Color.White)
                        }
                    }
                }
            }
            if (linkBusy) {
                Text(
                    "Wi-Fi busy: live view is slow, shooting still works",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.Black,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp)
                        .background(Amber, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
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

        // ---- the small assist switches ----
        Column(
            Modifier.align(Alignment.TopEnd).padding(top = 34.dp, end = 6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
            horizontalAlignment = Alignment.End,
        ) {
            val on = mapOf(
                AssistChip.PEAK to assist.peaking, AssistChip.ZEBRA to assist.zebra, AssistChip.FALSE to assist.falseColor,
                AssistChip.SCOPE to (assist.scope != 0), AssistChip.GRID to (assist.grid != GridStyle.OFF), AssistChip.FACE to assist.faces,
            )
            AssistChip.entries.forEach { chip ->
                val label = when (chip) {
                    AssistChip.SCOPE -> "EXPO"
                    else -> chip.label
                }
                SwitchChip(label, on.getValue(chip)) { onChip(chip) }
            }
            SwitchChip("⋯", false, onClick = onMore)
        }

        Column(Modifier.align(Alignment.BottomStart).padding(start = 8.dp, end = 8.dp, bottom = 8.dp + liftBottom), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            sequence?.let { SequenceBanner(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (assist.peaking) Tag("PEAK", assist.peakColor)
                if (assist.zebra) Tag("ZEBRA", Color.White)
                if (assist.falseColor) Tag("FALSE COLOUR", Color(0xFFFFE000))
                if (assist.faceAf) Tag("FACE AF", NeonGreen)
                if (assist.smile) Tag("SMILE SHUTTER", NeonGreen)
                if (assist.motion) Tag("MOTION SHUTTER", NeonGreen)
                if (trackState.value != null) Tag("TRACKING", Amber)
                if (assist.manualFocus) Tag("MANUAL FOCUS", Color.White)
                if (zoom > 1.05f) Tag("%.1f×".format(zoom), Amber)
            }
        }
        if (assist.scope != 0) {
            ExposureMeter(frameState, Modifier.align(Alignment.BottomEnd).padding(start = 8.dp, end = 8.dp, bottom = 8.dp + liftBottom).width(150.dp))
        }
        if (assist.manualFocus) {
            FocusMeter(frameState, Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 40.dp + liftBottom).width(132.dp))
        }
        focusMark?.let { p ->
            Canvas(Modifier.fillMaxSize()) {
                val s = 72.dp.toPx()
                drawRect(Amber, topLeft = Offset(p.x - s / 2, p.y - s / 2), size = Size(s, s), style = Stroke(width = 2.dp.toPx()))
            }
        }
        if (assist.mfButtons) {
            Column(
                Modifier.align(Alignment.CenterStart).padding(start = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MfButton("FAR", true, onMfStep, onMfHoldStart, onMfHoldEnd)
                MfButton("NEAR", false, onMfStep, onMfHoldStart, onMfHoldEnd)
            }
        }
        bottomOverlay()
    }
}

/**
 * Manual focus by hand. The lens focuses by wire, so the camera needs to be told to move it: tap
 * for a small step, press and hold to keep going.
 */
@Composable
private fun MfButton(
    label: String, far: Boolean,
    onStep: (Boolean) -> Unit, onHoldStart: (Boolean) -> Unit, onHoldEnd: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    Box(
        Modifier
            .size(width = 64.dp, height = 52.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black.copy(alpha = 0.6f))
            .pointerInput(far) {
                detectTapGestures(onPress = {
                    var holding = false
                    val timer = scope.launch {
                        delay(350)
                        holding = true
                        onHoldStart(far)
                    }
                    val released = tryAwaitRelease()
                    timer.cancel()
                    if (holding) onHoldEnd() else if (released) onStep(far)
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
    }
}

/** A box that follows the tracked subject. */
@Composable
private fun TrackOverlay(frameState: State<LiveFrame?>, trackState: State<TrackState?>) {
    Canvas(Modifier.fillMaxSize()) {
        val t = trackState.value ?: return@Canvas
        val bmp = frameState.value?.bitmap ?: return@Canvas
        val scale = minOf(size.width / bmp.width, size.height / bmp.height)
        val w = bmp.width * scale
        val h = bmp.height * scale
        val x0 = (size.width - w) / 2f
        val y0 = (size.height - h) / 2f
        val side = t.size * w
        val color = if (t.lost) Color(0xFFFF5252) else Amber
        val tl = Offset(x0 + t.x * w - side / 2, y0 + t.y * h - side / 2)
        // Corner brackets, so the box doesn't hide the subject.
        val len = side * 0.3f
        val sw = 3.dp.toPx()
        fun seg(a: Offset, b: Offset) = drawLine(color, a, b, sw)
        val tr = Offset(tl.x + side, tl.y)
        val bl = Offset(tl.x, tl.y + side)
        val br = Offset(tl.x + side, tl.y + side)
        seg(tl, Offset(tl.x + len, tl.y)); seg(tl, Offset(tl.x, tl.y + len))
        seg(tr, Offset(tr.x - len, tr.y)); seg(tr, Offset(tr.x, tr.y + len))
        seg(bl, Offset(bl.x + len, bl.y)); seg(bl, Offset(bl.x, bl.y - len))
        seg(br, Offset(br.x - len, br.y)); seg(br, Offset(br.x, br.y - len))
    }
}

/** A small on/off switch drawn over the picture. */
@Composable
private fun SwitchChip(label: String, on: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = if (on) Color(0xFF1A1200) else Color.White.copy(alpha = 0.9f),
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (on) Amber else Color.Black.copy(alpha = 0.55f))
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 4.dp),
    )
}

/** Boxes around the faces found; green when someone is smiling. */
@Composable
private fun FacesOverlay(frameState: State<LiveFrame?>, facesState: State<List<FaceBox>>) {
    Canvas(Modifier.fillMaxSize()) {
        val bmp = frameState.value?.bitmap ?: return@Canvas
        val scale = minOf(size.width / bmp.width, size.height / bmp.height)
        val w = bmp.width * scale
        val h = bmp.height * scale
        val x0 = (size.width - w) / 2f
        val y0 = (size.height - h) / 2f
        for (f in facesState.value) {
            val color = if ((f.smile ?: 0f) >= 0.8f) NeonGreen else Color.White
            val tl = Offset(x0 + f.left * w, y0 + f.top * h)
            val sz = Size((f.right - f.left) * w, (f.bottom - f.top) * h)
            drawRoundRect(color, tl, sz, androidx.compose.ui.geometry.CornerRadius(8.dp.toPx()), style = Stroke(2.dp.toPx()))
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

/**
 * The exposure of the picture in plain words. The histogram shows how much of the picture sits at each
 * brightness, dark on the left to bright on the right; the line under it says whether that looks right.
 */
@Composable
private fun ExposureMeter(frameState: State<LiveFrame?>, modifier: Modifier) {
    val bins = frameState.value?.histogram ?: return
    val total = bins.sum().coerceAtLeast(1)
    val last = bins.size - 1
    val lostHighlights = (bins[last] + bins[last - 1]) * 100f / total // luma 248 and up: pure white
    val lostShadows = (bins[0] + bins[1]) * 100f / total // luma below 8: pure black
    var mean = 0f
    bins.forEachIndexed { i, v -> mean += i * v }
    mean = mean / total / last * 255f

    val (verdict, tint) = when {
        lostHighlights >= 3f -> "Highlights lost: lower EV" to Color(0xFFFF5252)
        lostShadows >= 15f -> "Shadows lost: raise EV" to Color(0xFF64B5F6)
        mean > 175f -> "Bright: try a lower EV" to Color(0xFFFFB74D)
        mean < 65f -> "Dark: try a higher EV" to Color(0xFFFFB74D)
        else -> "Exposure looks good" to NeonGreen
    }
    Column(
        modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Canvas(Modifier.fillMaxWidth().height(34.dp)) {
            val peak = (bins.maxOrNull() ?: 1).coerceAtLeast(1).toFloat()
            val bw = size.width / bins.size
            bins.forEachIndexed { i, v ->
                val h = size.height * (v / peak).coerceAtMost(1f)
                val color = when {
                    lostHighlights >= 3f && i >= last - 1 -> Color(0xFFFF5252)
                    lostShadows >= 15f && i <= 1 -> Color(0xFF64B5F6)
                    else -> Color.White.copy(alpha = 0.85f)
                }
                drawRect(color, topLeft = Offset(i * bw, size.height - h), size = Size(bw + 0.5f, h))
            }
        }
        // The brightness axis, so left and right mean something.
        Box(
            Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color.Black, Color.White))),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("dark", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.6f))
            Text("bright", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.6f))
        }
        Text(verdict, style = MaterialTheme.typography.labelMedium, color = tint, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * How sharp the picture is around the metering spot (the centre, or where you last tapped) while you focus
 * by hand. The bar is measured against the best it has reached lately, so turn the ring until it is full:
 * the tick marks that best. A tap on the picture moves the spot.
 */
@Composable
private fun FocusMeter(frameState: State<LiveFrame?>, modifier: Modifier) {
    val score = frameState.value?.focus ?: return
    val best = remember { floatArrayOf(0f) }
    best[0] = maxOf(score, best[0] * 0.992f) // forgets slowly, so a changed scene recovers within seconds
    val fill = if (best[0] > 1f) (score / best[0]).coerceIn(0f, 1f) else 0f
    val color = when {
        fill >= 0.9f -> NeonGreen
        fill >= 0.6f -> Amber
        else -> Color.White.copy(alpha = 0.7f)
    }
    Column(
        modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("FOCUS", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.7f))
            Text(
                if (fill >= 0.9f) "sharp" else if (best[0] > 1f) "${(fill * 100).roundToInt()}%" else "…",
                style = MaterialTheme.typography.labelSmall, color = color, fontWeight = FontWeight.SemiBold,
            )
        }
        Canvas(Modifier.fillMaxWidth().height(8.dp)) {
            drawRoundRect(Color.White.copy(alpha = 0.18f), size = size, cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
            if (fill > 0f) drawRoundRect(color, size = Size(size.width * fill, size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
            drawRect(Color.White, topLeft = Offset(size.width - 2.dp.toPx(), 0f), size = Size(2.dp.toPx(), size.height))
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
