package com.cr.tunnel.ui.compose

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.cr.tunnel.AppConfig
import com.cr.tunnel.handler.MmkvManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private val LightColor = lightColorScheme(
    primary = Color(0xFF00A8C4), // Neon Cyan
    onPrimary = Color(0xFFFFFFFF), // White
    primaryContainer = Color(0xFFB3F5FF), // Light Cyan
    onPrimaryContainer = Color(0xFF00262C), // Dark Cyan
    secondary = Color(0xFF7C4DFF), // Purple
    onSecondary = Color(0xFFFFFFFF), // White
    secondaryContainer = Color(0xFFEDE1FF), // Light Purple
    onSecondaryContainer = Color(0xFF1E0055), // Dark Purple
    tertiary = Color(0xFF00B86B), // Green
    onTertiary = Color(0xFFFFFFFF), // White
    tertiaryContainer = Color(0xFFA0F2D0), // Light Green
    onTertiaryContainer = Color(0xFF00201A), // Dark Teal
    error = Color(0xFFBA1A1A), // Red
    errorContainer = Color(0xFFFFDAD6), // Light Red
    onError = Color(0xFFFFFFFF), // White
    onErrorContainer = Color(0xFF410002), // Dark Red
    background = Color(0xFFF5FAFC), // Off White
    onBackground = Color(0xFF0A0F1E), // Dark Navy
    surface = Color(0xFFFFFFFF), // White
    onSurface = Color(0xFF0A0F1E), // Dark Navy
    surfaceVariant = Color(0xFFE4ECF2), // Light Gray Blue
    onSurfaceVariant = Color(0xFF3B4650), // Dark Gray
    outline = Color(0xFF00E5FF), // Cyan outline
    outlineVariant = Color(0xFFC8D6E0), // Light Gray
    inverseSurface = Color(0xFF1C2A3A), // Dark Navy
    inverseOnSurface = Color(0xFFF0F8FC), // Very Light Cyan
    inversePrimary = Color(0xFF00E5FF), // Neon Cyan
    scrim = Color(0xFF000000), // Black
    surfaceTint = Color(0xFF00A8C4), // Cyan
    surfaceContainerLowest = Color(0xFFFFFFFF), // White
    surfaceContainerLow = Color(0xFFF5FAFC), // Off White
    surfaceContainer = Color(0xFFEFF6FA), // Light Blue Gray
    surfaceContainerHigh = Color(0xFFE9F1F6), // Light Blue Gray
    surfaceContainerHighest = Color(0xFFE2EBF2), // Light Blue Gray
)

private val DarkColor = darkColorScheme(
    primary = Color(0xFF00E5FF), // Neon Cyan
    onPrimary = Color(0xFF00262C), // Dark Cyan
    primaryContainer = Color(0xFF0B3A45), // Deep Cyan
    onPrimaryContainer = Color(0xFFB3F5FF), // Light Cyan
    secondary = Color(0xFFE5C07B), // Amber Gold
    onSecondary = Color(0xFF1E0055), // Dark Purple
    secondaryContainer = Color(0xFF3D1B66), // Deep Purple
    onSecondaryContainer = Color(0xFFEDE1FF), // Light Purple
    tertiary = Color(0xFF00D68F), // Mint Green
    onTertiary = Color(0xFF00382E), // Dark Teal
    tertiaryContainer = Color(0xFF005143), // Teal
    onTertiaryContainer = Color(0xFFA0F2D0), // Light Green
    error = Color(0xFFFFB4AB), // Light Red
    errorContainer = Color(0xFF93000A), // Dark Red
    onError = Color(0xFF690005), // Deep Red
    onErrorContainer = Color(0xFFFFDAD6), // Light Red
    background = Color(0xFF0A0E27), // Deep Midnight Blue (OLED)
    onBackground = Color(0xFFE8EFFF), // Light Cyan Blue
    surface = Color(0xFF0F1530), // Midnight Blue Surface
    onSurface = Color(0xFFE8EFFF), // Light Cyan Blue
    surfaceVariant = Color(0xFF1C2445), // Dark Blue Gray
    onSurfaceVariant = Color(0xFFA8B8D0), // Light Gray Blue
    outline = Color(0xFF00E5FF), // Neon Cyan
    outlineVariant = Color(0xFF26305A), // Dark Blue
    inverseSurface = Color(0xFFE0F0FF), // Light Cyan Blue
    inverseOnSurface = Color(0xFF1C2A3A), // Dark Navy
    inversePrimary = Color(0xFF00A8C4), // Cyan
    scrim = Color(0xFF000000), // Black
    surfaceTint = Color(0xFF00E5FF), // Neon Cyan
    surfaceContainerLowest = Color(0xFF070A1B), // Black Blue
    surfaceContainerLow = Color(0xFF0F1530), // Midnight Blue
    surfaceContainer = Color(0xFF161D3D), // Deep Midnight
    surfaceContainerHigh = Color(0xFF1D2547), // Lighter Midnight
    surfaceContainerHighest = Color(0xFF252E55), // Blue Gray
)

// Palette copied from the upstream v2rayNG light theme: black primary,
// orange accent (0xFFF97910) and green for connected/ping states.
private val V2rayColor = lightColorScheme(
    primary = Color(0xFF000000), // Black
    onPrimary = Color(0xFFFFFFFF), // White
    primaryContainer = Color(0xFFE7E7E7), // Light Gray
    onPrimaryContainer = Color(0xFF1A1A1A), // Near Black
    secondary = Color(0xFFF97910), // v2rayNG Orange
    onSecondary = Color(0xFFFFFFFF), // White
    secondaryContainer = Color(0xFFFFE4CE), // Light Orange
    onSecondaryContainer = Color(0xFF3A1500), // Dark Orange Brown
    tertiary = Color(0xFF009966), // v2rayNG Green
    onTertiary = Color(0xFFFFFFFF), // White
    tertiaryContainer = Color(0xFFB2F2DA), // Light Green
    onTertiaryContainer = Color(0xFF00211A), // Dark Green
    error = Color(0xFFBA1A1A), // Red
    errorContainer = Color(0xFFFFDAD6), // Light Red
    onError = Color(0xFFFFFFFF), // White
    onErrorContainer = Color(0xFF410002), // Dark Red
    background = Color(0xFFF7F7F7), // Light Gray App Background
    onBackground = Color(0xFF1A1A1A), // Near Black
    surface = Color(0xFFFFFFFF), // White Cards
    onSurface = Color(0xFF1A1A1A), // Near Black
    surfaceVariant = Color(0xFFECECEC), // Light Gray
    onSurfaceVariant = Color(0xFF5F5F5F), // Dark Gray
    outline = Color(0xFF757575), // Gray
    outlineVariant = Color(0xFFE3E3E3), // Divider Gray
    inverseSurface = Color(0xFF2F3033), // Dark Gray
    inverseOnSurface = Color(0xFFF1F0F4), // Light Gray
    inversePrimary = Color(0xFF9E9E9E), // Gray
    scrim = Color(0xFF000000), // Black
    surfaceTint = Color(0xFF000000), // Black
    surfaceContainerLowest = Color(0xFFFFFFFF), // White
    surfaceContainerLow = Color(0xFFF7F7F7), // Light Gray
    surfaceContainer = Color(0xFFF1F1F1), // Light Gray
    surfaceContainerHigh = Color(0xFFEBEBEB), // Light Gray
    surfaceContainerHighest = Color(0xFFE5E5E5), // Light Gray
)

// Dark counterpart of the v2rayNG palette: silver primary on the stock
// 0xFF1C1B1F background, with the same orange accent and green ping color.
private val V2rayColorDark = darkColorScheme(
    primary = Color(0xFFC0C0C0), // Silver
    onPrimary = Color(0xFF000000), // Black
    primaryContainer = Color(0xFF3A3A3E), // Dark Gray
    onPrimaryContainer = Color(0xFFE6E6E6), // Light Gray
    secondary = Color(0xFFF97910), // v2rayNG Orange
    onSecondary = Color(0xFF000000), // Black
    secondaryContainer = Color(0xFF5A2A00), // Dark Orange
    onSecondaryContainer = Color(0xFFFFDBCA), // Light Orange
    tertiary = Color(0xFF009966), // v2rayNG Green
    onTertiary = Color(0xFFFFFFFF), // White
    tertiaryContainer = Color(0xFF00523A), // Dark Green
    onTertiaryContainer = Color(0xFFB2F2DA), // Light Green
    error = Color(0xFFFFB4AB), // Light Red
    errorContainer = Color(0xFF93000A), // Dark Red
    onError = Color(0xFF690005), // Deep Red
    onErrorContainer = Color(0xFFFFDAD6), // Light Red
    background = Color(0xFF1C1B1F), // v2rayNG dark background
    onBackground = Color(0xFFE6E6E6), // Light Gray
    surface = Color(0xFF2A2A2D), // Matches the flat card color
    onSurface = Color(0xFFE6E6E6), // Light Gray
    surfaceVariant = Color(0xFF36363A), // Dark Gray
    onSurfaceVariant = Color(0xFFB5B5BA), // Light Gray
    outline = Color(0xFF8A8A8E), // Gray
    outlineVariant = Color(0xFF3C3C40), // Matches the flat card border
    inverseSurface = Color(0xFFE6E6E6), // Light Gray
    inverseOnSurface = Color(0xFF2A2A2D), // Dark Gray
    inversePrimary = Color(0xFF000000), // Black
    scrim = Color(0xFF000000), // Black
    surfaceTint = Color(0xFFC0C0C0), // Silver
    surfaceContainerLowest = Color(0xFF17161A), // Near Black
    surfaceContainerLow = Color(0xFF1C1B1F), // Background
    surfaceContainer = Color(0xFF212024), // Dark Gray
    surfaceContainerHigh = Color(0xFF2A2A2D), // Card Gray
    surfaceContainerHighest = Color(0xFF323236), // Lighter Gray
)

private val NeonColor = darkColorScheme(
    primary = Color(0xFF00F5FF), // Neon Cyan
    onPrimary = Color(0xFF002026), // Dark Cyan
    primaryContainer = Color(0xFF004A56), // Deep Cyan
    onPrimaryContainer = Color(0xFFB3F9FF), // Light Cyan
    secondary = Color(0xFFB44BFF), // Neon Purple
    onSecondary = Color(0xFF220055), // Dark Purple
    secondaryContainer = Color(0xFF4A1480), // Deep Purple
    onSecondaryContainer = Color(0xFFF0E1FF), // Light Purple
    tertiary = Color(0xFF00FFA8), // Neon Green
    onTertiary = Color(0xFF00382E), // Dark Teal
    tertiaryContainer = Color(0xFF005143), // Teal
    onTertiaryContainer = Color(0xFFA0F2D0), // Light Green
    error = Color(0xFFFF6B8A), // Neon Red
    errorContainer = Color(0xFF93000A), // Dark Red
    onError = Color(0xFF690005), // Deep Red
    onErrorContainer = Color(0xFFFFDAD6), // Light Red
    background = Color(0xFF000000), // Pure Black (OLED)
    onBackground = Color(0xFFE9FBFF), // Light Cyan
    surface = Color(0xFF05070F), // Near Black
    onSurface = Color(0xFFE9FBFF), // Light Cyan
    surfaceVariant = Color(0xFF121A33), // Dark Blue
    onSurfaceVariant = Color(0xFF9FD4E0), // Light Gray Cyan
    outline = Color(0xFF00F5FF), // Neon Cyan
    outlineVariant = Color(0xFF1E2A55), // Dark Blue
    inverseSurface = Color(0xFFE0F7FF), // Light Cyan
    inverseOnSurface = Color(0xFF05070F), // Near Black
    inversePrimary = Color(0xFF00A8C4), // Cyan
    scrim = Color(0xFF000000), // Black
    surfaceTint = Color(0xFF00F5FF), // Neon Cyan
    surfaceContainerLowest = Color(0xFF000000), // Black
    surfaceContainerLow = Color(0xFF05070F), // Near Black
    surfaceContainer = Color(0xFF0A0E1E), // Deep Black Blue
    surfaceContainerHigh = Color(0xFF101529), // Black Blue
    surfaceContainerHighest = Color(0xFF182040), // Dark Blue Gray
)

private val PremiumColor = darkColorScheme(
    primary = Color(0xFFE5C07B), // Gold
    onPrimary = Color(0xFF0A0B12), // Near-Black
    primaryContainer = Color(0xFF3A3239), // Dark Gold-Gray
    onPrimaryContainer = Color(0xFFF1E9D6), // Cream
    secondary = Color(0xFF9AA7FF), // Slate Blue
    onSecondary = Color(0xFF13131E),
    secondaryContainer = Color(0xFF2C3560),
    onSecondaryContainer = Color(0xFFD1D8FF),
    tertiary = Color(0xFF70E5C4), // Mint Cyan
    onTertiary = Color(0xFF002017),
    tertiaryContainer = Color(0xFF1B4A3F),
    onTertiaryContainer = Color(0xFFC1DEE1),
    error = Color(0xFFD73A2E),
    errorContainer = Color(0xFF5A1E1A),
    onError = Color(0xFFFDF2E0),
    onErrorContainer = Color(0xFFF2C4C0),
    background = Color(0xFF0B0B11), // Deep Space Black
    onBackground = Color(0xFFEEF0F4),
    surface = Color(0xFF0F1119), // Charcoal
    onSurface = Color(0xFFEEF0F4),
    surfaceVariant = Color(0xFF1E2433),
    onSurfaceVariant = Color(0xFF9CA3B4),
    outline = Color(0xFFD49C4B), // Gold Outline
    outlineVariant = Color(0xFF3A3F50),
    inverseSurface = Color(0xFFEEF0F4),
    inverseOnSurface = Color(0xFF0B0B11),
    inversePrimary = Color(0xFF3A3239),
    scrim = Color(0x80000000),
    surfaceTint = Color(0xFFE5C07B),
    surfaceContainerLowest = Color(0xFF08090D),
    surfaceContainerLow = Color(0xFF0B0B11),
    surfaceContainer = Color(0xFF0F1119),
    surfaceContainerHigh = Color(0xFF161A26),
    surfaceContainerHighest = Color(0xFF1F2537),
)

private val EmeraldColor = darkColorScheme(
    primary = Color(0xFF34D399), // Emerald
    onPrimary = Color(0xFF00331F), // Dark Green
    primaryContainer = Color(0xFF0B3D2E), // Deep Emerald
    onPrimaryContainer = Color(0xFFA7F3D0), // Light Mint
    secondary = Color(0xFF6EE7B7), // Soft Mint
    onSecondary = Color(0xFF00331F), // Dark Green
    secondaryContainer = Color(0xFF1B4D3A), // Forest
    onSecondaryContainer = Color(0xFFCFF7E6), // Pale Mint
    tertiary = Color(0xFFA3E635), // Lime
    onTertiary = Color(0xFF1C3400), // Dark Lime
    tertiaryContainer = Color(0xFF2E4D00), // Deep Lime
    onTertiaryContainer = Color(0xFFD9F99D), // Light Lime
    error = Color(0xFFFFB4AB), // Light Red
    errorContainer = Color(0xFF93000A), // Dark Red
    onError = Color(0xFF690005), // Deep Red
    onErrorContainer = Color(0xFFFFDAD6), // Light Red
    background = Color(0xFF04120C), // Deep Green Black
    onBackground = Color(0xFFE0FFF2), // Mint White
    surface = Color(0xFF0A1A13), // Dark Green Surface
    onSurface = Color(0xFFE0FFF2), // Mint White
    surfaceVariant = Color(0xFF12261D), // Dark Forest
    onSurfaceVariant = Color(0xFFB3CFC2), // Gray Mint
    outline = Color(0xFF34D399), // Emerald Outline
    outlineVariant = Color(0xFF1E3A2E), // Deep Forest
    inverseSurface = Color(0xFFE0FFF2), // Mint White
    inverseOnSurface = Color(0xFF04120C), // Deep Green Black
    inversePrimary = Color(0xFF0B6B4B), // Dark Emerald
    scrim = Color(0x80000000), // Black 50%
    surfaceTint = Color(0xFF34D399), // Emerald
    surfaceContainerLowest = Color(0xFF02100B), // Near Black Green
    surfaceContainerLow = Color(0xFF0A1A13), // Dark Green
    surfaceContainer = Color(0xFF0E2119), // Green Surface
    surfaceContainerHigh = Color(0xFF142B21), // Elevated Green
    surfaceContainerHighest = Color(0xFF1B352A), // Lighter Forest
)

// Semantic Colors
val colorPing = Color(0xFF00D68F) // Mint Green
val colorPingRed = Color(0xFFFF2D78) // Hot Pink Red
val colorConfigType = Color(0xFF00E5FF) // Neon Cyan
val colorFabActive = Color(0xFFA855F7) // Purple
val colorFabInactiveLight = Color(0xFF9C9C9C) // Gray
val colorFabInactiveDark = Color(0xFF646464) // Dark Gray
val dividerColorLight = Color(0xFFE0E0E0) // Light Gray
val dividerColorDark = Color(0xFF233052) // Dark Blue
val v2rayOrange = Color(0xFFF97910) // v2rayNG accent orange

// Toast Colors 70%
val toastNormalBgLight = Color(0xB3353A3E) // Dark Gray
val toastNormalBgDark = Color(0xB34A4F54) // Darker Gray
val toastSuccessBg = Color(0xB300D68F) // Mint Green
val toastErrorBg = Color(0xB3D50000) // Red
val toastInfoBg = Color(0xB300E5FF) // Neon Cyan
val toastIconCircleBg = Color(0x33FFFFFF) // Semi-transparent White
val toastTextColor = Color.White // White

object ThemeManager {
    private val _themeMode = MutableStateFlow(
        MmkvManager.decodeSettingsString(AppConfig.PREF_UI_MODE_NIGHT, "0") ?: "0"
    )
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    fun setThemeMode(mode: String) {
        MmkvManager.encodeSettings(AppConfig.PREF_UI_MODE_NIGHT, mode)
        _themeMode.value = mode
    }

    fun refresh() {
        _themeMode.value =
            MmkvManager.decodeSettingsString(AppConfig.PREF_UI_MODE_NIGHT, "0") ?: "0"
    }
}

@Composable
fun resolveDarkTheme(): Boolean {
    val mode by ThemeManager.themeMode.collectAsState()
    return when (mode) {
        "1", "5" -> false
        "2", "3", "4", "6", "7" -> true
        else -> isSystemInDarkTheme()
    }
}

val LocalDarkTheme = compositionLocalOf { false }
val LocalNeonTheme = compositionLocalOf { false }
val LocalEmeraldTheme = compositionLocalOf { false }
val LocalV2rayTheme = compositionLocalOf { false }

@Composable
fun AppTheme(
    darkTheme: Boolean = resolveDarkTheme(),
    content: @Composable () -> Unit
) {
    val themeMode by ThemeManager.themeMode.collectAsState()
    val premiumMode = themeMode == "4"
    val neonMode = themeMode == "3"
    val v2rayMode = themeMode == "5" || themeMode == "7"
    val emeraldMode = themeMode == "6"
    val colorScheme = when {
        v2rayMode -> if (darkTheme) V2rayColorDark else V2rayColor
        emeraldMode -> EmeraldColor
        premiumMode -> PremiumColor
        neonMode -> NeonColor
        darkTheme -> DarkColor
        else -> LightColor
    }
    val snackbarController = rememberAppSnackbarController()

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context as? Activity ?: return@SideEffect
            val window = activity.window
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(
        LocalDarkTheme provides darkTheme,
        LocalNeonTheme provides neonMode,
        LocalEmeraldTheme provides emeraldMode,
        LocalV2rayTheme provides v2rayMode,
        LocalAppSnackbar provides snackbarController
    ) {
        MaterialTheme(
            colorScheme = colorScheme
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (neonMode) {
                    NeonAuroraBackground(darkTheme = true) {
                        AppSnackbarBridge(controller = snackbarController)
                        content()
                        AppSnackbarHost(hostState = snackbarController.hostState)
                    }
                } else {
                    GlassBackground(darkTheme = darkTheme) {
                        AppSnackbarBridge(controller = snackbarController)
                        content()
                        AppSnackbarHost(hostState = snackbarController.hostState)
                    }
                }
            }
        }
    }
}
