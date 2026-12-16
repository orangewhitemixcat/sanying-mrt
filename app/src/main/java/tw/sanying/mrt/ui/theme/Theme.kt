package tw.sanying.mrt.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val SanyingBlue = Color(0xFF47C1E1)
val SanyingBlueDark = Color(0xFF0277BD)
val DirectionToFudeColor = Color(0xFF0288D1)
val DirectionToDingpuColor = Color(0xFFE65100)
val SurfaceTint = Color(0xFFF4FAFC)

private val LightColors = lightColorScheme(
    primary = SanyingBlueDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6F3FA),
    onPrimaryContainer = Color(0xFF003547),
    secondary = DirectionToDingpuColor,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE5D6),
    onSecondaryContainer = Color(0xFF4D1800),
    background = SurfaceTint,
    surface = Color.White,
    onSurface = Color(0xFF102A43),
    surfaceVariant = Color(0xFFEBF4F7),
    onSurfaceVariant = Color(0xFF486581)
)

@Composable
fun SanyingMrtTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightColors,
        content = content
    )
}
