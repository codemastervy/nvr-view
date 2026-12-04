package io.github.codemastervy.nvrview.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text

private val Shape = RoundedCornerShape(6.dp)

@Composable
fun FocusSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    container: Color = Palette.surface,
    focusedContainer: Color = Palette.surfaceHi,
    focusedContent: Color = Palette.text,
    shape: androidx.compose.ui.graphics.Shape = Shape,
    focusBorder: Boolean = true,
    content: @Composable () -> Unit,
) {
    val click by androidx.compose.runtime.rememberUpdatedState(onClick)
    val longClick by androidx.compose.runtime.rememberUpdatedState(onLongClick)
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        // tv-material surfaces only react to the remote; add touch for phones and tablets.
        modifier = modifier.pointerInput(Unit) {
            detectTapGestures(onTap = { click() }, onLongPress = { longClick?.invoke() })
        },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = Palette.text,
            focusedContainerColor = focusedContainer,
            focusedContentColor = focusedContent,
            pressedContainerColor = focusedContainer,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = if (focusBorder) Border(BorderStroke(2.dp, Palette.focus), shape = shape) else Border.None,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) { content() }
}

@Composable
fun TvButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
) {
    FocusSurface(
        onClick = { if (enabled) onClick() },
        modifier = modifier,
        // Focused buttons turn white with dark text: the usual Android TV convention.
        container = if (primary) Palette.accent else Palette.surfaceHi,
        focusedContainer = Palette.focus,
        focusedContent = Color.Black,
        focusBorder = false,
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = if (!enabled) Palette.textDim else androidx.compose.ui.graphics.Color.Unspecified,
        )
    }
}

@Composable
fun ScreenTitle(title: String, subtitle: String? = null) {
    Column(Modifier.padding(bottom = 16.dp)) {
        Text(title, fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Palette.text)
        if (subtitle != null) Text(subtitle, fontSize = 17.sp, color = Palette.textDim, modifier = Modifier.padding(top = 4.dp))
    }
}

/** Standard settings page: title + vertically scrolling D-pad list. */
@Composable
fun SettingsPage(
    title: String,
    subtitle: String? = null,
    focusFirst: Boolean = true,
    content: LazyListScope.() -> Unit,
) {
    val first = remember { FocusRequester() }
    Column(
        Modifier.fillMaxSize().background(Palette.bg).padding(horizontal = 48.dp, vertical = 28.dp)
    ) {
        ScreenTitle(title, subtitle)
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 48.dp, top = 4.dp, start = 4.dp, end = 4.dp),
            modifier = Modifier.fillMaxSize().focusRequester(first),
        ) { content() }
    }
    if (focusFirst) LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

fun LazyListScope.section(title: String) {
    item(key = "section-$title") {
        Text(title.uppercase(), fontSize = 14.sp, color = Palette.accent, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 14.dp, bottom = 2.dp, start = 4.dp))
    }
}

@Composable
fun RowItem(
    title: String,
    subtitle: String? = null,
    value: String? = null,
    modifier: Modifier = Modifier,
    valueColor: Color = Palette.textDim,
    onLongClick: (() -> Unit)? = null,
    onKey: ((Key) -> Boolean)? = null,
    onClick: () -> Unit,
) {
    FocusSurface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.fillMaxWidth().heightIn(min = 64.dp).let { m ->
            if (onKey == null) m else m.onPreviewKeyEvent { ev ->
                ev.type == KeyEventType.KeyDown && onKey(ev.key)
            }
        },
    ) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrBlank()) Text(subtitle, fontSize = 15.sp, color = Palette.textDim, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            if (value != null) Text(value, fontSize = 18.sp, color = valueColor, modifier = Modifier.padding(start = 16.dp).widthIn(max = 420.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun ToggleItem(title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    RowItem(title, subtitle, value = if (checked) "On" else "Off", valueColor = if (checked) Palette.accent else Palette.textDim) { onChange(!checked) }
}

/** Number row: Left/Right or OK changes the value. */
@Composable
fun NumberItem(title: String, subtitle: String? = null, value: Int, range: IntRange, step: Int = 1, format: (Int) -> String = { it.toString() }, onChange: (Int) -> Unit) {
    RowItem(title, subtitle, value = "‹  ${format(value)}  ›", onKey = { k ->
        when (k) {
            Key.DirectionLeft -> { onChange((value - step).coerceIn(range)); true }
            Key.DirectionRight -> { onChange((value + step).coerceIn(range)); true }
            else -> false
        }
    }) { onChange(if (value + step > range.last) range.first else value + step) }
}

@Composable
fun <T> ChoiceItem(title: String, subtitle: String? = null, options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    RowItem(title, subtitle, value = label(selected)) { open = true }
    if (open) ChoiceDialog(title, options, selected, label, onDismiss = { open = false }) { open = false; onSelect(it) }
}

@Composable
fun <T> ChoiceDialog(title: String, options: List<T>, selected: T?, label: (T) -> String, onDismiss: () -> Unit, onSelect: (T) -> Unit) {
    TvDialog(onDismiss) {
        Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 12.dp))
        val first = remember { FocusRequester() }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(4.dp)) {
            options.forEachIndexed { i, o ->
                item {
                    RowItem(
                        label(o),
                        value = if (o == selected) "✓" else null,
                        valueColor = Palette.accent,
                        modifier = if (o == selected || (selected == null && i == 0)) Modifier.focusRequester(first) else Modifier,
                    ) { onSelect(o) }
                }
            }
        }
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    }
}

@Composable
fun TvDialog(onDismiss: () -> Unit, width: Dp = 640.dp, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.width(width).heightIn(max = 620.dp).background(Palette.surface, RoundedCornerShape(18.dp))
                .border(1.dp, Palette.surfaceHi, RoundedCornerShape(18.dp)).padding(24.dp)
        ) { content() }
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String = "OK", dismiss: String? = "Cancel", onDismiss: () -> Unit, onConfirm: () -> Unit) {
    TvDialog(onDismiss) {
        Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(text, fontSize = 18.sp, color = Palette.textDim, modifier = Modifier.padding(vertical = 14.dp))
        val f = remember { FocusRequester() }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton(confirm, onConfirm, primary = true, modifier = Modifier.focusRequester(f))
            if (dismiss != null) TvButton(dismiss, onDismiss)
        }
        LaunchedEffect(Unit) { runCatching { f.requestFocus() } }
    }
}

/** Text entry row: opens a dialog with a text field (the TV keyboard appears on OK). */
@Composable
fun TextItem(
    title: String,
    value: String,
    subtitle: String? = null,
    password: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    display: String? = null,
    onChange: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    RowItem(title, subtitle, value = display ?: if (password) (if (value.isEmpty()) "Not set" else "••••••") else value.ifEmpty { "—" }) { open = true }
    if (open) TextDialog(title, if (password) "" else value, password, keyboard, onDismiss = { open = false }) { open = false; onChange(it) }
}

@Composable
fun TextDialog(title: String, initial: String, password: Boolean = false, keyboard: KeyboardType = KeyboardType.Text, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    var show by remember { mutableStateOf(!password) }
    TvDialog(onDismiss, width = 760.dp) {
        Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 12.dp))
        val f = remember { FocusRequester() }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 22.sp, color = Palette.text),
            visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboard, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onDone = { onDone(text) }),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.accent, unfocusedBorderColor = Palette.textDim),
            modifier = Modifier.fillMaxWidth().focusRequester(f),
        )
        Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton("Save", { onDone(text) }, primary = true)
            if (password) TvButton(if (show) "Hide" else "Show", { show = !show })
            TvButton("Cancel", onDismiss)
        }
        LaunchedEffect(Unit) { runCatching { f.requestFocus() } }
    }
}

@Composable
fun StatusDot(color: Color, size: Dp = 12.dp) {
    Box(Modifier.size(size).background(color, CircleShape))
}

@Composable
fun InfoText(text: String, color: Color = Palette.textDim, size: Int = 16) {
    Text(text, fontSize = size.sp, color = color, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
}

@Composable
fun HSpace(w: Dp) = Spacer(Modifier.width(w))

/** Compact toolbar button: small glyph + label. White when focused. */
@Composable
fun ToolButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (Color) -> Unit,
) {
    var focused by remember { androidx.compose.runtime.mutableStateOf(false) }
    val fg = if (focused) Color.Black else Palette.text
    FocusSurface(
        onClick = onClick,
        modifier = modifier.onFocusChanged { focused = it.isFocused || it.hasFocus },
        container = Palette.surface,
        focusedContainer = Palette.focus,
        focusedContent = Color.Black,
        focusBorder = false,
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(18.dp)) { icon(fg) }
            Text(label, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = fg, modifier = Modifier.padding(start = 10.dp))
        }
    }
}

/** n×n grid glyph (capped at 4 cells per side so it stays legible). */
@Composable
fun GridGlyph(n: Int, color: Color) {
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val cells = n.coerceIn(1, 4)
        val gap = size.width * 0.12f
        val cell = (size.width - gap * (cells - 1)) / cells
        for (r in 0 until cells) for (c in 0 until cells) {
            drawRect(color, topLeft = androidx.compose.ui.geometry.Offset(c * (cell + gap), r * (cell + gap)),
                size = androidx.compose.ui.geometry.Size(cell, cell))
        }
    }
}

/** Three-slider settings glyph. */
@Composable
fun SlidersGlyph(color: Color) {
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val stroke = size.width * 0.1f
        val knobs = listOf(0.7f, 0.3f, 0.55f)
        for (i in 0..2) {
            val y = size.height * (0.2f + i * 0.3f)
            drawLine(color, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), stroke)
            drawCircle(color, radius = size.width * 0.13f, center = androidx.compose.ui.geometry.Offset(size.width * knobs[i], y))
        }
    }
}

/** "1 camera", "3 cameras". */
fun count(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"
