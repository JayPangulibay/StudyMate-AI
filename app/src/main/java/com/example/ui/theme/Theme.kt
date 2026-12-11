package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val StudyMateLightColorScheme = lightColorScheme(
    primary = CobaltBlue,
    onPrimary = CrispWhite,
    primaryContainer = IceBlueContainer,
    onPrimaryContainer = DeepNavyBlue,
    secondary = SkyBlue,
    onSecondary = CrispWhite,
    secondaryContainer = LightSkyContainer,
    onSecondaryContainer = DeepCyanBlue,
    tertiary = ElectricRoyalBlue,
    onTertiary = CrispWhite,
    tertiaryContainer = SoftIndigoContainer,
    onTertiaryContainer = DeepNavyBlue,
    background = CoolCloudWhite,
    onBackground = InkNavy,
    surface = CrispWhite,
    onSurface = InkNavy,
    surfaceVariant = BlueTintSurface,
    onSurfaceVariant = SlateText,
    surfaceContainerLowest = CrispWhite,
    surfaceContainerLow = SlateSurfaceLow,
    surfaceContainer = BlueTintSurface,
    surfaceContainerHigh = BlueTintSurfaceHigh,
    outline = SubtleBorder,
    outlineVariant = HairlineDivider,
    error = ErrorRed,
    onError = CrispWhite,
    errorContainer = ErrorContainerLight,
    onErrorContainer = OnErrorContainerLight
)

private val StudyMateDarkColorScheme = darkColorScheme(
    primary = DarkSkyPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = DarkOnPrimaryContainer,
    secondary = DarkSecondary,
    onSecondary = DarkOnPrimary,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = DarkOnPrimaryContainer,
    tertiary = DarkSkyPrimary,
    onTertiary = DarkOnPrimary,
    background = DarkBackground,
    onBackground = DarkOnSurface,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceContainerLowest = DarkBackground,
    surfaceContainerLow = DarkSurface,
    surfaceContainer = DarkSurfaceVariant,
    outline = SlateText,
    outlineVariant = DarkSurfaceVariant
)

val StudyMateShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun StudyMateTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) StudyMateDarkColorScheme else StudyMateLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = StudyMateTypography,
        shapes = StudyMateShapes,
        content = content
    )
}
