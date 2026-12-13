package ru.obmer.sketch.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import ru.obmer.sketch.ui.settings.FieldTheme

private val Navy = Color(0xFF1F3A5F)
private val Amber = Color(0xFFFFB300)

/** «Солнце»: максимальный контраст, белый фон, чёрные линии. */
private val SunColors = lightColorScheme(
    primary = Navy,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E3F5),
    onPrimaryContainer = Color(0xFF0A1A2E),
    secondary = Color(0xFF8A5A00),
    secondaryContainer = Color(0xFFFFE0A3),
    onSecondaryContainer = Color(0xFF2A1A00),
    background = Color(0xFFF7F8FA),
    surface = Color.White,
    surfaceVariant = Color(0xFFE8ECF2),
    onSurface = Color(0xFF0E1116),
    onSurfaceVariant = Color(0xFF2E3640),
    error = Color(0xFFC62828),
    outline = Color(0xFF5A6572),
)

/** «Подвал»: тёмный фон без чисто-белых заливок, чтобы не слепить. */
private val BasementColors = darkColorScheme(
    primary = Color(0xFF9EC2F0),
    onPrimary = Color(0xFF0A1A2E),
    primaryContainer = Color(0xFF29425F),
    onPrimaryContainer = Color(0xFFDCE7F5),
    secondary = Amber,
    secondaryContainer = Color(0xFF5A4300),
    onSecondaryContainer = Color(0xFFFFE0A3),
    background = Color(0xFF121212),
    surface = Color(0xFF1C1C1E),
    surfaceVariant = Color(0xFF2A2D31),
    onSurface = Color(0xFFD8DADD),
    onSurfaceVariant = Color(0xFFB9BDC3),
    error = Color(0xFFFF8A80),
    outline = Color(0xFF8C939C),
)

private val AppTypography = Typography().let { t ->
    t.copy(
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = t.bodyLarge.copy(fontSize = 17.sp),
        labelLarge = t.labelLarge.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
    )
}

val KeypadDigitStyle = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.SemiBold)

@Composable
fun ObmerTheme(theme: FieldTheme = FieldTheme.SUN, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (theme == FieldTheme.BASEMENT) BasementColors else SunColors,
        typography = AppTypography,
        content = content,
    )
}
