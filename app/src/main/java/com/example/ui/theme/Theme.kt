package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.ThemeMode

@Immutable
data class VelaSemanticColors(
    val studyAccent: Color,
    val workAccent: Color,
    val strictAccent: Color,
    val strictContainer: Color,
    val safeAccent: Color,
    val safeContainer: Color,
    val cardElevated: Color
)

val LocalVelaColors = staticCompositionLocalOf {
    VelaSemanticColors(
        studyAccent = CyanPrimaryDark,
        workAccent = AmberSecondaryDark,
        strictAccent = StrictRoseDark,
        strictContainer = StrictRoseContainerDark,
        safeAccent = EmeraldTertiaryDark,
        safeContainer = EmeraldContainerDark,
        cardElevated = DarkSurfaceVariant
    )
}

private val VelaDarkColorScheme = darkColorScheme(
    primary = CyanPrimaryDark,
    onPrimary = OnCyanDark,
    primaryContainer = CyanContainerDark,
    onPrimaryContainer = OnCyanContainerDark,
    secondary = AmberSecondaryDark,
    onSecondary = OnAmberDark,
    secondaryContainer = AmberContainerDark,
    onSecondaryContainer = OnAmberContainerDark,
    tertiary = EmeraldTertiaryDark,
    onTertiary = OnEmeraldDark,
    tertiaryContainer = EmeraldContainerDark,
    onTertiaryContainer = OnEmeraldContainerDark,
    error = StrictRoseDark,
    errorContainer = StrictRoseContainerDark,
    background = DarkBg,
    onBackground = DarkOnBg,
    surface = DarkSurface,
    onSurface = DarkOnBg,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    outline = DarkOutline
)

private val VelaLightColorScheme = lightColorScheme(
    primary = CyanPrimaryLight,
    onPrimary = OnCyanLight,
    primaryContainer = CyanContainerLight,
    onPrimaryContainer = OnCyanContainerLight,
    secondary = AmberSecondaryLight,
    onSecondary = OnAmberLight,
    secondaryContainer = AmberContainerLight,
    onSecondaryContainer = OnAmberContainerLight,
    tertiary = EmeraldTertiaryLight,
    onTertiary = OnEmeraldLight,
    tertiaryContainer = EmeraldContainerLight,
    onTertiaryContainer = OnEmeraldContainerLight,
    error = StrictRoseLight,
    errorContainer = StrictRoseContainerLight,
    background = LightBg,
    onBackground = LightOnBg,
    surface = LightSurface,
    onSurface = LightOnBg,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    outline = LightOutline
)

private val VelaShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun VelaFocusTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    val colorScheme = if (useDark) VelaDarkColorScheme else VelaLightColorScheme
    val semantic = if (useDark) {
        VelaSemanticColors(
            studyAccent = CyanPrimaryDark,
            workAccent = AmberSecondaryDark,
            strictAccent = StrictRoseDark,
            strictContainer = StrictRoseContainerDark,
            safeAccent = EmeraldTertiaryDark,
            safeContainer = EmeraldContainerDark,
            cardElevated = DarkSurfaceVariant
        )
    } else {
        VelaSemanticColors(
            studyAccent = CyanPrimaryLight,
            workAccent = AmberSecondaryLight,
            strictAccent = StrictRoseLight,
            strictContainer = StrictRoseContainerLight,
            safeAccent = EmeraldTertiaryLight,
            safeContainer = EmeraldContainerLight,
            cardElevated = LightSurfaceVariant
        )
    }

    CompositionLocalProvider(LocalVelaColors provides semantic) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = VelaShapes,
            content = content
        )
    }
}
