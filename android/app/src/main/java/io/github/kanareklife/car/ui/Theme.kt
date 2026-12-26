package io.github.kanareklife.car.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.github.kanareklife.car.R

val LocalColors = staticCompositionLocalOf { LightColors }
val colors @Composable get() = LocalColors.current

@OptIn(ExperimentalTextApi::class)
private fun weight(w: Int) = Font(R.font.overpass, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
val Overpass = FontFamily(weight(400), weight(600), weight(700), weight(800))

object Type {
    val body = TextStyle(fontFamily = Overpass, fontSize = 17.sp, lineHeight = 24.sp)
    val small = body.copy(fontSize = 15.sp, lineHeight = 21.sp)
    val strong = body.copy(fontWeight = FontWeight(700))
    val heading = body.copy(fontSize = 19.sp, fontWeight = FontWeight(700))
    val title = body.copy(fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight(800))
    val sign = body.copy(fontSize = 22.sp, lineHeight = 32.sp, fontWeight = FontWeight(700))
    val odometer = body.copy(fontSize = 44.sp, lineHeight = 48.sp, fontWeight = FontWeight(800))
    val field = body.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight(700))
}

@Composable
fun CarTheme(theme: String, content: @Composable () -> Unit) {
    val dark = theme == "dark" || theme != "light" && isSystemInDarkTheme()
    val c = if (dark) DarkColors else LightColors
    // For the pickers, menus and dialogs that come from Material.
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.mark, onPrimary = if (dark) c.page else c.surface, primaryContainer = c.sign, onPrimaryContainer = c.onSign, secondaryContainer = c.quiet, onSecondaryContainer = c.text,
        background = c.page, onBackground = c.text, surface = c.page, onSurface = c.text, onSurfaceVariant = c.muted, surfaceContainer = c.surface,
        surfaceContainerHigh = c.surface, surfaceContainerHighest = c.quiet, outline = c.rule, outlineVariant = c.grid, error = c.danger, tertiaryContainer = c.quiet, onTertiaryContainer = c.text,
    )
    val t = Typography()
    val type = Typography(
        headlineLarge = t.headlineLarge.copy(fontFamily = Overpass), displayLarge = t.displayLarge.copy(fontFamily = Overpass), titleLarge = Type.heading, titleSmall = Type.small,
        bodyLarge = Type.body, bodyMedium = Type.small, labelLarge = Type.strong, labelMedium = Type.small,
    )
    CompositionLocalProvider(LocalColors provides c) { MaterialTheme(scheme, typography = type, content = content) }
}
