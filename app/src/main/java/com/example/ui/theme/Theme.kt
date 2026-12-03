package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

private val FouadDarkColorScheme = darkColorScheme(
    primary = PrimaryCyan,
    onPrimary = Color(0xFF042133),
    primaryContainer = PrimaryContainerDark,
    onPrimaryContainer = TextPrimary,
    secondary = SecondaryEmerald,
    onSecondary = Color(0xFF032318),
    secondaryContainer = SecondaryContainerDark,
    onSecondaryContainer = ObservationText,
    tertiary = TertiaryAmber,
    onTertiary = Color(0xFF281800),
    background = BgDeep,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceElevated,
    onSurfaceVariant = TextMuted,
    surfaceContainerLowest = SurfaceCode,
    surfaceContainerLow = SurfaceInput,
    surfaceContainer = SurfaceDark,
    surfaceContainerHigh = SurfaceElevated,
    outline = BorderSubtle,
    outlineVariant = BorderSubtle,
    error = ErrorRed,
    onError = Color.White,
    errorContainer = ErrorContainerDark,
    onErrorContainer = Color(0xFFFCA5A5)
)

@Composable
fun FouadAgentTheme(
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(
            colorScheme = FouadDarkColorScheme,
            typography = Typography,
            content = content
        )
    }
}
