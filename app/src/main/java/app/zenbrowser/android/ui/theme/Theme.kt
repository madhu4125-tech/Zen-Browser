package app.zenbrowser.android.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import app.zenbrowser.android.data.ThemeMode

private val EditorialLightColorScheme = lightColorScheme(
    primary = EditorialPrimary,
    onPrimary = EditorialOnPrimary,
    primaryContainer = EditorialPrimaryContainer,
    onPrimaryContainer = EditorialOnPrimaryContainer,
    secondary = WarmBronze,
    onSecondary = Color.White,
    secondaryContainer = WarmBronzeContainer,
    onSecondaryContainer = OnWarmBronzeContainer,
    tertiary = SageShield,
    onTertiary = Color.White,
    tertiaryContainer = SageShieldContainer,
    onTertiaryContainer = OnSageShieldContainer,
    background = IvoryBackground,
    onBackground = CharcoalInk,
    surface = IvoryBackground,
    onSurface = CharcoalInk,
    surfaceVariant = PaperSurface,
    onSurfaceVariant = GraphiteMuted,
    surfaceContainerLowest = PaperSurfaceLowest,
    surfaceContainerLow = PaperSurfaceLow,
    surfaceContainer = PaperSurface,
    surfaceContainerHigh = PaperSurfaceHigh,
    surfaceContainerHighest = PaperSurfaceHighest,
    outline = NeutralOutline,
    outlineVariant = HairlineBorder,
    error = TerracottaError,
    onError = Color.White,
    errorContainer = TerracottaErrorContainer,
    onErrorContainer = OnTerracottaErrorContainer
)

private val EditorialDarkColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = DarkOnPrimaryContainer,
    secondary = DarkSand,
    onSecondary = DarkOnPrimary,
    secondaryContainer = DarkSandContainer,
    onSecondaryContainer = DarkOnSandContainer,
    tertiary = DarkSage,
    onTertiary = DarkOnPrimary,
    tertiaryContainer = DarkSageContainer,
    onTertiaryContainer = DarkOnSageContainer,
    background = CharcoalBackground,
    onBackground = SoftParchment,
    surface = CharcoalBackground,
    onSurface = SoftParchment,
    surfaceVariant = CharcoalSurface,
    onSurfaceVariant = MutedStone,
    surfaceContainerLowest = CharcoalSurfaceLowest,
    surfaceContainerLow = CharcoalSurfaceLow,
    surfaceContainer = CharcoalSurface,
    surfaceContainerHigh = CharcoalSurfaceHigh,
    surfaceContainerHighest = CharcoalSurfaceHighest,
    outline = DarkOutline,
    outlineVariant = DarkHairline,
    error = DarkTerracotta,
    onError = Color(0xFF2B0B08),
    errorContainer = DarkTerracottaContainer,
    onErrorContainer = DarkOnTerracottaContainer
)

private val EditorialAmoledColorScheme = EditorialDarkColorScheme.copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0A0A0A),
    surfaceContainer = Color(0xFF121212),
    surfaceContainerHigh = Color(0xFF1A1A1A),
    surfaceContainerHighest = Color(0xFF222222)
)

val BrowserShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun BrowserTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
    }

    val colorScheme = when {
        themeMode == ThemeMode.AMOLED -> EditorialAmoledColorScheme
        darkTheme -> EditorialDarkColorScheme
        else -> EditorialLightColorScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = BrowserTypography,
        shapes = BrowserShapes,
        content = content
    )
}
