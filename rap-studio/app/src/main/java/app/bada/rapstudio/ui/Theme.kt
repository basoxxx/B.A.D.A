package app.bada.rapstudio.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Accent = Color(0xFFB388FF)
val Hot = Color(0xFFFF4D6D)
val Ok = Color(0xFF5BE49B)
val Warn = Color(0xFFFFC857)

private val scheme = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF1A0F2E),
    secondary = Color(0xFF7DD3FC),
    tertiary = Hot,
    background = Color(0xFF0E0B14),
    surface = Color(0xFF17131F),
    surfaceVariant = Color(0xFF231D2E),
    surfaceContainer = Color(0xFF1C1726),
    surfaceContainerHigh = Color(0xFF241E30),
    onSurfaceVariant = Color(0xFFBDB4CC),
)

@Composable
fun RapTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, content = content)

fun formatTime(seconds: Double): String {
    val s = seconds.toInt().coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}
