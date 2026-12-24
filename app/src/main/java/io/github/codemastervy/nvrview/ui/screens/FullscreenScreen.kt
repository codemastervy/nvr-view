package io.github.codemastervy.nvrview.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Text
import io.github.codemastervy.nvrview.NvrViewApp
import io.github.codemastervy.nvrview.data.NvrOps
import io.github.codemastervy.nvrview.model.StreamKind
import io.github.codemastervy.nvrview.ui.Nav
import io.github.codemastervy.nvrview.ui.Palette
import io.github.codemastervy.nvrview.ui.TvButton
import io.github.codemastervy.nvrview.ui.rememberStream
import io.github.codemastervy.nvrview.util.FrameSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@UnstableApi
@Composable
fun FullscreenScreen(nav: Nav, startId: String, ids: List<String>, session: HomeSession) {
    val app = NvrViewApp.instance
    val cfg by app.config.config.collectAsState()
    val s = cfg.settings
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val list = ids.mapNotNull { cfg.camera(it) }.ifEmpty { cfg.visibleCameras() }
    var index by remember { mutableStateOf(list.indexOfFirst { it.id == startId }.coerceAtLeast(0)) }
    if (list.isEmpty()) { LaunchedEffect(Unit) { nav.back() }; return }
    if (index >= list.size) index = 0
    val cam = list[index]
    var zoom by remember(cam.id) { mutableFloatStateOf(1f) }
    var panX by remember(cam.id) { mutableFloatStateOf(0f) }
    var panY by remember(cam.id) { mutableFloatStateOf(0f) }
    var controls by remember { mutableStateOf(false) }
    val stats = s.showStats
    var toast by remember { mutableStateOf<String?>(null) }
    val tour = session.tour ?: s.tourEnabled
    val rootFocus = remember { FocusRequester() }
    val controlsFocus = remember { FocusRequester() }

    fun step(d: Int) { index = (index + d + list.size) % list.size; controls = false }
    fun resetZoom() { zoom = 1f; panX = 0f; panY = 0f }

    // Counting starts again on every camera, so stepping by hand never gets cut short.
    LaunchedEffect(tour, list.size, s.tourSeconds, index) {
        if (!tour || list.size <= 1) return@LaunchedEffect
        while (true) { delay(s.tourSeconds.coerceAtLeast(5) * 1000L); if (!controls && zoom == 1f) index = (index + 1) % list.size }
    }
    LaunchedEffect(toast) { if (toast != null) { delay(3500); toast = null } }

    // Back closes the small control bar if it's open; otherwise it always goes straight back to the grid.
    BackHandler(enabled = controls) { controls = false }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onPreviewKeyEvent { ev ->
                // Handle Back here, before the focus system can swallow it: one press closes the bar.
                if (ev.key == Key.Back && controls) {
                    if (ev.type == KeyEventType.KeyUp) controls = false
                    return@onPreviewKeyEvent true
                }
                if (ev.type != KeyEventType.KeyDown || controls) return@onPreviewKeyEvent false
                val zoomed = zoom > 1f
                when (ev.key) {
                    Key.DirectionLeft -> { if (zoomed) panX = (panX - 0.2f).coerceIn(-1f, 1f) else step(-1); true }
                    Key.DirectionRight -> { if (zoomed) panX = (panX + 0.2f).coerceIn(-1f, 1f) else step(1); true }
                    Key.DirectionUp -> { if (zoomed) panY = (panY - 0.2f).coerceIn(-1f, 1f); zoomed }
                    Key.DirectionDown -> { if (zoomed) panY = (panY + 0.2f).coerceIn(-1f, 1f) else controls = true; true }
                    Key.ChannelUp, Key.PageDown, Key.MediaNext -> { step(1); true }
                    Key.ChannelDown, Key.PageUp, Key.MediaPrevious -> { step(-1); true }
                    Key.MediaFastForward, Key.Plus, Key.NumPadAdd -> { zoom = (zoom + 0.5f).coerceAtMost(4f); true }
                    Key.MediaRewind, Key.Minus, Key.NumPadSubtract -> { zoom = (zoom - 0.5f).coerceAtLeast(1f); if (zoom == 1f) resetZoom(); true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Menu -> { controls = true; true }
                    Key.MediaPlayPause -> { session.tour = !tour; true }
                    else -> {
                        val n = digit(ev.key)
                        if (n != null && n <= list.size) { index = n - 1; true } else false
                    }
                }
            }
            .focusRequester(rootFocus).focusable()
            .pointerInput(list.size) {
                var dx = 0f
                detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragEnd = {
                    if (zoom == 1f && kotlin.math.abs(dx) > 120f) step(if (dx < 0) 1 else -1)
                }) { _, amount -> dx += amount; if (zoom > 1f) panX = (panX - amount / 600f).coerceIn(-1f, 1f) }
            }
            .pointerInput(Unit) { detectTapGestures(onTap = { controls = !controls }, onDoubleTap = { if (zoom > 1f) resetZoom() else zoom = 2f }) }
    ) {
        key(cam.id) {
            val entry = rememberStream(cam.id, app.streams.effectiveKind(cam, StreamKind.MAIN))
            LaunchedEffect(entry, cam.audio) { app.streams.setAudio(entry, cam.audio) }
            LiveVideo(cam, entry, s, compact = false, zoom = zoom, panX = panX, panY = panY, statsOverride = stats, showName = !controls)

            if (controls) {
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
                        .padding(start = 28.dp, end = 28.dp, top = 40.dp, bottom = 22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(cam.name, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        Text("${index + 1} of ${list.size}  ·  Left/Right for other cameras", fontSize = 13.sp, color = Palette.textDim)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvButton("Zoom +", { zoom = (zoom + 0.5f).coerceAtMost(4f) }, modifier = Modifier.focusRequester(controlsFocus))
                        TvButton("Zoom −", { zoom = (zoom - 0.5f).coerceAtLeast(1f); if (zoom == 1f) resetZoom() })
                        TvButton(if (cam.audio) "Sound on" else "Sound off", {
                            scope.launch { app.config.update { NvrOps.updateCamera(it, cam.copy(audio = !cam.audio)) } }
                        })
                        TvButton("Snapshot", {
                            val bmp = entry.bitmap()
                            if (bmp == null) toast = "No picture to save yet." else scope.launch {
                                toast = withContext(Dispatchers.IO) { FrameSaver.save(ctx, bmp, cam.name) }
                            }
                        })
                    }
                }
                LaunchedEffect(Unit) { runCatching { controlsFocus.requestFocus() } }
            }
        }
        if (s.showClock && !controls) {
            Column(Modifier.align(Alignment.TopEnd).padding(20.dp).background(Color(0x99000000), RoundedCornerShape(4.dp)).padding(horizontal = 10.dp, vertical = 5.dp),
                horizontalAlignment = Alignment.End) {
                Clock(size = 20)
                Clock(size = 12, pattern = "EEE d MMM", color = Palette.textDim)
            }
        }
        if (zoom > 1f && !controls) {
            Text("${"%.1f".format(zoom)}×  ·  arrows move the picture", fontSize = 13.sp, color = Color.White,
                modifier = Modifier.align(Alignment.TopStart).padding(20.dp).background(Color(0x99000000), RoundedCornerShape(4.dp)).padding(horizontal = 10.dp, vertical = 5.dp))
        }
        toast?.let {
            Text(it, fontSize = 15.sp, color = Color.White, modifier = Modifier.align(Alignment.TopCenter).padding(top = 24.dp).background(Color(0xE6000000), RoundedCornerShape(4.dp)).padding(horizontal = 16.dp, vertical = 10.dp))
        }
    }
    LaunchedEffect(controls, cam.id) { if (!controls) runCatching { rootFocus.requestFocus() } }
}

/** Number keys: 1 is the first camera. */
internal fun digit(k: Key): Int? = when (k) {
    Key.One, Key.NumPad1 -> 1; Key.Two, Key.NumPad2 -> 2; Key.Three, Key.NumPad3 -> 3
    Key.Four, Key.NumPad4 -> 4; Key.Five, Key.NumPad5 -> 5; Key.Six, Key.NumPad6 -> 6
    Key.Seven, Key.NumPad7 -> 7; Key.Eight, Key.NumPad8 -> 8; Key.Nine, Key.NumPad9 -> 9
    else -> null
}
