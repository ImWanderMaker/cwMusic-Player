package kr.ai.cw.music.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import kr.ai.cw.music.data.AccentPreset
import kr.ai.cw.music.data.ThemeMode

// Spec UI-01/UI-17: black/white themes (or follow system) with an
// accent (point) color, orange by default. A custom picked
// color (customAccentArgb != -1) wins over the preset; whichever
// was applied last is used (spec UI-17). The accent applies to
// primary/highlight elements; semantic colors stay unchanged.
@Composable
fun CwMusicTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    accentPreset: AccentPreset = AccentPreset.ORANGE,
    customAccentArgb: Long = -1L,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.BLACK -> true
        ThemeMode.WHITE -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val accent = Color(
        if (customAccentArgb != -1L) customAccentArgb
        else accentPreset.argb,
    )
    val colors = if (darkTheme) {
        darkColorScheme(
            primary = accent,
            onPrimary = Color.White,
            background = Color(0xFF0E0E11),
            onBackground = Color.White,
            surface = Color(0xFF101014),
            surfaceVariant = Color(0xFF1B1B20),
            onSurfaceVariant = Color(0xFFBCBCC4),
            secondary = accent,
            surfaceTint = Color.Transparent,
            onSurface = Color.White,
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            background = Color.White,
            onBackground = Color.Black,
            surface = Color.White,
            surfaceVariant = Color(0xFFF2F1F0),
            onSurfaceVariant = Color(0xFF59595E),
            secondary = accent,
            surfaceTint = Color.Transparent,
            onSurface = Color.Black,
        )
    }
    MaterialTheme(colorScheme = colors, content = content)
}
