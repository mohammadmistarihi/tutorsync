package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val LightColorScheme = lightColorScheme(
    primary = DeepForest,
    onPrimary = Color.White,
    primaryContainer = DeepForestContainer,
    onPrimaryContainer = OnDeepForestContainer,
    secondary = Terracotta,
    onSecondary = Color.White,
    secondaryContainer = TerracottaContainer,
    onSecondaryContainer = OnTerracottaContainer,
    tertiary = SageEmerald,
    onTertiary = Color.White,
    tertiaryContainer = SageEmeraldContainer,
    onTertiaryContainer = OnSageEmeraldContainer,
    background = ParchmentBg,
    onBackground = InkSlate,
    surface = LinenSurface,
    onSurface = InkSlate,
    surfaceVariant = WarmStone,
    onSurfaceVariant = MutedGraphite,
    surfaceContainerLow = WarmStone,
    surfaceContainerHigh = WarmStoneHigh,
    outline = HairlineOutline,
    error = Color(0xFFB3261E),
    onError = Color.White
)

private val DarkColorScheme = darkColorScheme(
    primary = MintPrimary,
    onPrimary = OnMintPrimary,
    primaryContainer = DeepForest,
    onPrimaryContainer = DeepForestContainer,
    secondary = CoralSecondary,
    onSecondary = Color(0xFF3E1205),
    secondaryContainer = Color(0xFF5D2614),
    onSecondaryContainer = TerracottaContainer,
    tertiary = SoftGold,
    onTertiary = Color(0xFF2D1E02),
    background = DarkBg,
    onBackground = DarkText,
    surface = DarkSurface,
    onSurface = DarkText,
    surfaceVariant = DarkSurfaceHigh,
    onSurfaceVariant = DarkMutedText,
    surfaceContainerLow = DarkSurface,
    surfaceContainerHigh = DarkSurfaceHigh,
    outline = DarkOutline,
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410)
)

val TutorSyncShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp)
)

@Composable
fun TutorSyncTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = TutorSyncShapes,
        content = content
    )
}
