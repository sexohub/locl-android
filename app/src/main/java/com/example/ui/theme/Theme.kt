package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val LoclDarkColorScheme = darkColorScheme(
    primary = MintPrimary,
    onPrimary = MintOnPrimary,
    primaryContainer = MintContainer,
    onPrimaryContainer = MintOnContainer,
    secondary = AmberSecondary,
    onSecondary = AmberOnSecondary,
    secondaryContainer = AmberContainer,
    onSecondaryContainer = AmberOnContainer,
    tertiary = SteelTertiary,
    onTertiary = SteelOnTertiary,
    tertiaryContainer = SteelContainer,
    onTertiaryContainer = SteelOnContainer,
    background = ObsidianBg,
    onBackground = TextPrimaryDark,
    surface = VaultSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = VaultSurfaceElevated,
    onSurfaceVariant = TextSecondaryDark,
    outline = VaultOutline,
    outlineVariant = VaultOutlineSubtle,
    error = CoralError,
    onError = CoralOnError,
    errorContainer = CoralContainer,
    onErrorContainer = CoralOnContainer,
)

private val LoclLightColorScheme = lightColorScheme(
    primary = MintPrimaryLight,
    onPrimary = MintOnPrimaryLight,
    primaryContainer = MintContainerLight,
    onPrimaryContainer = MintOnContainerLight,
    secondary = AmberSecondaryLight,
    onSecondary = AmberOnSecondaryLight,
    secondaryContainer = AmberContainerLight,
    onSecondaryContainer = AmberOnContainerLight,
    tertiary = SteelTertiaryLight,
    onTertiary = SteelOnTertiaryLight,
    tertiaryContainer = SteelContainerLight,
    onTertiaryContainer = SteelOnContainerLight,
    background = PaperBg,
    onBackground = TextPrimaryLight,
    surface = PaperSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = PaperSurfaceElevated,
    onSurfaceVariant = TextSecondaryLight,
    outline = PaperOutline,
    outlineVariant = PaperSurfaceElevated,
    error = CoralError,
    onError = CoralOnError,
)

val LoclShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun BovedaTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) LoclDarkColorScheme else LoclLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = BovedaTypography,
        shapes = LoclShapes,
        content = content
    )
}
