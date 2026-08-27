package br.com.riobusrj.ui.theme

import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val LightColors = lightColorScheme(
    primary = RioBusLightTokens.ink,
    onPrimary = RioBusLightTokens.inkOn,
    secondary = RioBusLightTokens.live,
    onSecondary = Color(0xFF062114),
    tertiary = Color(0xFF6A5CCC),
    onTertiary = Color(0xFFF0EEFC),
    background = RioBusLightTokens.surfaceMap,
    onBackground = RioBusLightTokens.ink,
    surface = RioBusLightTokens.sheet,
    onSurface = RioBusLightTokens.ink,
    surfaceVariant = RioBusLightTokens.cardAlt,
    onSurfaceVariant = RioBusLightTokens.textSecondary,
    outline = RioBusLightTokens.borderStrong,
    outlineVariant = RioBusLightTokens.divider,
    scrim = RioBusLightTokens.scrim
)

private val DarkColors = darkColorScheme(
    primary = RioBusDarkTokens.ink,
    onPrimary = RioBusDarkTokens.inkOn,
    secondary = RioBusDarkTokens.live,
    onSecondary = Color(0xFF062114),
    tertiary = Color(0xFF8A7EE0),
    onTertiary = Color(0xFF12102B),
    background = RioBusDarkTokens.surfaceMap,
    onBackground = RioBusDarkTokens.ink,
    surface = RioBusDarkTokens.sheet,
    onSurface = RioBusDarkTokens.ink,
    surfaceVariant = RioBusDarkTokens.cardAlt,
    onSurfaceVariant = RioBusDarkTokens.textSecondary,
    outline = RioBusDarkTokens.borderStrong,
    outlineVariant = RioBusDarkTokens.divider,
    scrim = RioBusDarkTokens.scrim
)

val LocalRioBusTokens = staticCompositionLocalOf { RioBusLightTokens }

/** Tema efetivo desta subárvore — evita inferir o tema comparando cores. */
val LocalRioBusEscuro = staticCompositionLocalOf { false }

val LocalReducedMotion = compositionLocalOf { false }

/** Escala de raios do handoff: 7 · 10 · 14 · 20 · 24. */
private val RioBusShapes = Shapes(
    extraSmall = RoundedCornerShape(7.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

/** Resolve a preferência "auto" | "claro" | "escuro" para o booleano efetivo. */
@Composable
fun temaEscuroEfetivo(tema: String): Boolean = when (tema) {
    "escuro" -> true
    "claro" -> false
    else -> isSystemInDarkTheme()
}

@Composable
fun RioBusTheme(escuro: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val tokens = if (escuro) RioBusDarkTokens else RioBusLightTokens
    val cores = if (escuro) DarkColors else LightColors
    val reduzMovimento = remember {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) == 0f
    }
    CompositionLocalProvider(
        LocalRioBusTokens provides tokens,
        LocalRioBusEscuro provides escuro,
        LocalReducedMotion provides reduzMovimento
    ) {
        MaterialTheme(
            colorScheme = cores,
            typography = Typography,
            shapes = RioBusShapes,
            content = content
        )
    }
}
