package cl.inacap.ventiladoriot.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/** Rojo institucional INACAP. */
val InacapRed = Color(0xFFE30613)
val OkGreen = Color(0xFF2E7D32)
val WarnAmber = Color(0xFFF59E0B)
val InfoBlue = Color(0xFF1E6FD9)

private val Light = lightColorScheme(
    primary = InacapRed, onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDAD6), onPrimaryContainer = Color(0xFF410002),
    secondary = Color(0xFF4A4A4F), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE8E8EC), onSecondaryContainer = Color(0xFF1B1B1F),
    background = Color(0xFFFAFAFB), onBackground = Color(0xFF1B1B1F),
    surface = Color.White, onSurface = Color(0xFF1B1B1F),
    surfaceVariant = Color(0xFFF1F1F4), onSurfaceVariant = Color(0xFF5B5B62),
    outline = Color(0xFFC9C9D0), error = Color(0xFFB3261E)
)

private val Dark = darkColorScheme(
    primary = Color(0xFFFF5A5F), onPrimary = Color(0xFF3B0004),
    primaryContainer = Color(0xFF93000F), onPrimaryContainer = Color(0xFFFFDAD6),
    secondary = Color(0xFFC9C9CF), onSecondary = Color(0xFF2F2F34),
    secondaryContainer = Color(0xFF3A3A40), onSecondaryContainer = Color(0xFFE5E5EA),
    background = Color(0xFF121214), onBackground = Color(0xFFE5E5EA),
    surface = Color(0xFF1C1C1F), onSurface = Color(0xFFE5E5EA),
    surfaceVariant = Color(0xFF2A2A2E), onSurfaceVariant = Color(0xFFB4B4BB),
    outline = Color(0xFF4A4A50), error = Color(0xFFFFB4AB)
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(20.dp)
)

@Composable
fun VentiTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, shapes = AppShapes, content = content)
}
