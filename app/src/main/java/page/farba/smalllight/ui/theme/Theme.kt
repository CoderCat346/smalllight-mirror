package page.farba.smalllight.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val DarkScheme = darkColorScheme(
    primary = Amber,
    onPrimary = Ink,
    primaryContainer = AmberDeep,
    onPrimaryContainer = Ink,
    secondary = AmberSoft,
    onSecondary = Ink,
    background = Ink,
    onBackground = Paper,
    surface = Surface,
    onSurface = Paper,
    surfaceVariant = SurfaceRaised,
    onSurfaceVariant = PaperMuted,
    outline = Outline,
    outlineVariant = Outline,
    error = Danger,
    onError = Ink,
)

/**
 * Small Light is dark-only on purpose: the product is about the phone at rest,
 * and a white flash from a utility app is exactly the surprise we promise not
 * to give. Dynamic colour is off so the brand stays recognisable.
 */
@Composable
fun SmallLightTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkScheme,
        typography = SmallLightTypography,
        content = content,
    )
}
