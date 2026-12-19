package app.m1revive.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

val Amber = Color(0xFFFFB020)

/** Fluorescent (phosphor) green, used for the battery readout so it stands out. */
val NeonGreen = Color(0xFF39FF14)

private val scheme = darkColorScheme(
    primary = Amber,
    onPrimary = Color(0xFF1A1200),
    secondary = Color(0xFFB8B8C0),
    background = Color(0xFF0E0E10),
    surface = Color(0xFF16161A),
    surfaceVariant = Color(0xFF232328),
    surfaceContainer = Color(0xFF1B1B20),
    onBackground = Color(0xFFF2F2F2),
    onSurface = Color(0xFFF2F2F2),
    onSurfaceVariant = Color(0xFFB8B8C0),
    error = Color(0xFFFF6B6B),
)

@Composable
fun M1Theme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}

/** Two tiny icons so we don't pull in the whole extended icon set. */
object M1Icons {
    val Camera: ImageVector = ImageVector.Builder("camera", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.White), pathFillType = PathFillType.EvenOdd) {
            moveTo(9f, 3f); lineTo(7.2f, 5f); horizontalLineTo(4f)
            curveTo(2.9f, 5f, 2f, 5.9f, 2f, 7f); verticalLineTo(19f)
            curveTo(2f, 20.1f, 2.9f, 21f, 4f, 21f); horizontalLineTo(20f)
            curveTo(21.1f, 21f, 22f, 20.1f, 22f, 19f); verticalLineTo(7f)
            curveTo(22f, 5.9f, 21.1f, 5f, 20f, 5f); horizontalLineTo(16.8f)
            lineTo(15f, 3f); close()
            moveTo(12f, 8f)
            arcTo(5f, 5f, 0f, true, true, 12f, 18f)
            arcTo(5f, 5f, 0f, true, true, 12f, 8f); close()
        }
    }.build()

    val Photos: ImageVector = ImageVector.Builder("photos", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.White)) {
            moveTo(3f, 3f); horizontalLineTo(10f); verticalLineTo(10f); horizontalLineTo(3f); close()
            moveTo(14f, 3f); horizontalLineTo(21f); verticalLineTo(10f); horizontalLineTo(14f); close()
            moveTo(3f, 14f); horizontalLineTo(10f); verticalLineTo(21f); horizontalLineTo(3f); close()
            moveTo(14f, 14f); horizontalLineTo(21f); verticalLineTo(21f); horizontalLineTo(14f); close()
        }
    }.build()
}
