package com.selfcare.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class SelfCareSemanticColors(
    val hydration: Color,
    val protein: Color,
    val carbs: Color,
    val fat: Color,
    val warning: Color,
    val heroBorder: Color,
    val surfaceQuiet: Color
)

private val LightSemanticColors = SelfCareSemanticColors(
    hydration = HydrationLight,
    protein = ProteinLight,
    carbs = CarbsLight,
    fat = FatLight,
    warning = WarningLight,
    heroBorder = SagePrimaryLight.copy(alpha = 0.30f),
    surfaceQuiet = SurfaceQuietLight
)

private val DarkSemanticColors = SelfCareSemanticColors(
    hydration = HydrationDark,
    protein = ProteinDark,
    carbs = CarbsDark,
    fat = FatDark,
    warning = WarningDark,
    heroBorder = NeonGreen.copy(alpha = 0.38f),
    surfaceQuiet = SurfaceQuietDark
)

private val AmoledSemanticColors = SelfCareSemanticColors(
    hydration = HydrationDark,
    protein = ProteinDark,
    carbs = CarbsDark,
    fat = FatDark,
    warning = WarningDark,
    heroBorder = NeonGreen.copy(alpha = 0.42f),
    surfaceQuiet = SurfaceQuietAmoled
)

val LocalSelfCareColors = staticCompositionLocalOf { AmoledSemanticColors }

object SelfCareThemeTokens {
    val colors: SelfCareSemanticColors
        @Composable
        @ReadOnlyComposable
        get() = LocalSelfCareColors.current
}

private val SelfCareShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

enum class ThemeMode {
    LIGHT,
    DARK,
    AMOLED
}

private val LightColorScheme = lightColorScheme(
    primary = SagePrimaryLight,
    onPrimary = SageOnPrimaryLight,
    primaryContainer = SagePrimaryContainerLight,
    onPrimaryContainer = SageOnPrimaryContainerLight,
    secondary = SageSecondaryLight,
    onSecondary = SageOnSecondaryLight,
    secondaryContainer = SageSecondaryContainerLight,
    onSecondaryContainer = SageOnSecondaryContainerLight,
    tertiary = WarmTertiaryLight,
    onTertiary = WarmOnTertiaryLight,
    tertiaryContainer = WarmTertiaryContainerLight,
    onTertiaryContainer = WarmOnTertiaryContainerLight,
    error = ErrorLight,
    onError = OnErrorLight,
    errorContainer = ErrorContainerLight,
    onErrorContainer = OnErrorContainerLight,
    background = BackgroundLight,
    onBackground = OnBackgroundLight,
    surface = SurfaceLight,
    onSurface = OnSurfaceLight,
    surfaceVariant = SurfaceVariantLight,
    onSurfaceVariant = OnSurfaceVariantLight,
    outline = OutlineLight
)

private val DarkColorScheme = darkColorScheme(
    primary = SagePrimaryDark,
    onPrimary = SageOnPrimaryDark,
    primaryContainer = SagePrimaryContainerDark,
    onPrimaryContainer = SageOnPrimaryContainerDark,
    secondary = SageSecondaryDark,
    onSecondary = SageOnSecondaryDark,
    secondaryContainer = SageSecondaryContainerDark,
    onSecondaryContainer = SageOnSecondaryContainerDark,
    tertiary = WarmTertiaryDark,
    onTertiary = WarmOnTertiaryDark,
    tertiaryContainer = WarmTertiaryContainerDark,
    onTertiaryContainer = WarmOnTertiaryContainerDark,
    error = ErrorDark,
    onError = OnErrorDark,
    errorContainer = ErrorContainerDark,
    onErrorContainer = OnErrorContainerDark,
    background = BackgroundDark,
    onBackground = OnBackgroundDark,
    surface = SurfaceDark,
    onSurface = OnSurfaceDark,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = OnSurfaceVariantDark,
    outline = OutlineDark
)

private val AmoledColorScheme = darkColorScheme(
    primary = SagePrimaryDark,
    onPrimary = SageOnPrimaryDark,
    primaryContainer = SagePrimaryContainerDark,
    onPrimaryContainer = SageOnPrimaryContainerDark,
    secondary = SageSecondaryDark,
    onSecondary = SageOnSecondaryDark,
    secondaryContainer = SageSecondaryContainerDark,
    onSecondaryContainer = SageOnSecondaryContainerDark,
    tertiary = WarmTertiaryDark,
    onTertiary = WarmOnTertiaryDark,
    tertiaryContainer = WarmTertiaryContainerDark,
    onTertiaryContainer = WarmOnTertiaryContainerDark,
    error = ErrorDark,
    onError = OnErrorDark,
    errorContainer = ErrorContainerDark,
    onErrorContainer = OnErrorContainerDark,
    background = BackgroundAmoled,
    onBackground = OnBackgroundDark,
    surface = SurfaceAmoled,
    onSurface = OnSurfaceDark,
    surfaceContainer = SurfaceContainerAmoled,
    surfaceVariant = SurfaceVariantAmoled,
    onSurfaceVariant = OnSurfaceVariantDark,
    outline = OutlineDark
)

@Composable
fun SelfCareTheme(
    themeMode: ThemeMode = ThemeMode.AMOLED,
    content: @Composable () -> Unit
) {
    val colorScheme = when (themeMode) {
        ThemeMode.LIGHT -> LightColorScheme
        ThemeMode.DARK -> DarkColorScheme
        ThemeMode.AMOLED -> AmoledColorScheme
    }
    val semanticColors = when (themeMode) {
        ThemeMode.LIGHT -> LightSemanticColors
        ThemeMode.DARK -> DarkSemanticColors
        ThemeMode.AMOLED -> AmoledSemanticColors
    }

    CompositionLocalProvider(LocalSelfCareColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SelfCareTypography,
            shapes = SelfCareShapes,
            content = content
        )
    }
}
