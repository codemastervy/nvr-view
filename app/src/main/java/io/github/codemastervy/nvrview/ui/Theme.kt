package io.github.codemastervy.nvrview.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.compose.material3.darkColorScheme as m3Dark

object Palette {
    val bg = Color(0xFF05080D)
    val surface = Color(0xFF111821)
    val surfaceHi = Color(0xFF1B2533)
    val text = Color(0xFFF2F5F8)
    val textDim = Color(0xFFAAB6C4)
    val accent = Color(0xFF5CE3BF)
    val accentDark = Color(0xFF0B5C73)
    val focus = Color(0xFFFFFFFF)
    val ok = Color(0xFF3DDC84)
    val warn = Color(0xFFFFB74D)
    val bad = Color(0xFFFF6B6B)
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
