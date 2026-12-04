package io.github.codemastervy.nvrview.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.compose.material3.darkColorScheme as m3Dark

object Palette {
    // Neutral graphite with one restrained blue accent, like dedicated NVR viewers.
    val bg = Color(0xFF0A0B0D)
    val surface = Color(0xFF16181C)
    val surfaceHi = Color(0xFF22252B)
    val text = Color(0xFFECEDEF)
    val textDim = Color(0xFF8E939B)
    val accent = Color(0xFF3B82F6)
    val accentDark = Color(0xFF1E3A66)
    val focus = Color(0xFFFFFFFF)
    val ok = Color(0xFF30C26B)
    val warn = Color(0xFFF2A93B)
    val bad = Color(0xFFE5484D)
}

@Composable
fun NvrTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.accent,
            onPrimary = Color.Black,
            background = Palette.bg,
            onBackground = Palette.text,
            surface = Palette.surface,
            onSurface = Palette.text,
            surfaceVariant = Palette.surfaceHi,
            onSurfaceVariant = Palette.textDim,
            border = Palette.focus,
        )
    ) {
        M3Theme(
            colorScheme = m3Dark(
                primary = Palette.accent,
                onPrimary = Color.Black,
                background = Palette.bg,
                surface = Palette.surface,
                onSurface = Palette.text,
                onSurfaceVariant = Palette.textDim,
            ),
            content = content,
        )
    }
}
