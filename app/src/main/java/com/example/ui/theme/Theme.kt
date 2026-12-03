package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class MeshDeskExtendedColors(
    val emerald: Color = EmeraldSignal,
    val emeraldContainer: Color = EmeraldContainer,
    val onEmeraldContainer: Color = EmeraldOnContainer,
    val amber: Color = AmberWarning,
    val amberContainer: Color = AmberContainer,
    val onAmberContainer: Color = AmberOnContainer,
    val cyan: Color = SteelCyan,
    val cyanContainer: Color = SteelCyanContainer,
    val onCyanContainer: Color = SteelCyanOnContainer,
    val hairlineBorder: Color = HairlineGridBorder,
    val panelElevated: Color = ElevatedPanelHigh,
    val textMuted: Color = TextMuted,
)

val LocalMeshDeskColors = staticCompositionLocalOf { MeshDeskExtendedColors() }

private val MeshDeskDarkColorScheme = darkColorScheme(
    primary = CrimsonCoral,
    onPrimary = Color.White,
    primaryContainer = CrimsonContainer,
    onPrimaryContainer = CrimsonOnContainer,
    secondary = SteelCyan,
    onSecondary = ObsidianVoid,
    secondaryContainer = SteelCyanContainer,
    onSecondaryContainer = SteelCyanOnContainer,
    tertiary = EmeraldSignal,
    onTertiary = ObsidianVoid,
    tertiaryContainer = EmeraldContainer,
    onTertiaryContainer = EmeraldOnContainer,
    background = ObsidianVoid,
    onBackground = TextPrimary,
    surface = WorkstationSlate,
    onSurface = TextPrimary,
    surfaceVariant = ElevatedPanel,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = ObsidianVoid,
    surfaceContainerLow = WorkstationSlate,
    surfaceContainer = ElevatedPanel,
    surfaceContainerHigh = ElevatedPanelHigh,
    outline = HairlineGridBorder,
    outlineVariant = HairlineGridBorder.copy(alpha = 0.55f),
    error = ErrorRed,
    onError = Color.White,
    errorContainer = ErrorContainer,
    onErrorContainer = ErrorOnContainer,
)

val MeshDeskShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun MeshDeskTheme(
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalMeshDeskColors provides MeshDeskExtendedColors()) {
        MaterialTheme(
            colorScheme = MeshDeskDarkColorScheme,
            typography = AppTypography,
            shapes = MeshDeskShapes,
            content = content,
        )
    }
}

object MeshDeskThemeTokens {
    val extended: MeshDeskExtendedColors
        @Composable get() = LocalMeshDeskColors.current
}
