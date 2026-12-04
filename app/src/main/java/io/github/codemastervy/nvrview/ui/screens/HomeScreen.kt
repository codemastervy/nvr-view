package io.github.codemastervy.nvrview.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Text
import io.github.codemastervy.nvrview.NvrViewApp
import io.github.codemastervy.nvrview.data.LayoutOps
import io.github.codemastervy.nvrview.data.LayoutSource
import io.github.codemastervy.nvrview.model.Camera
import io.github.codemastervy.nvrview.model.Ids
import io.github.codemastervy.nvrview.model.LayoutPreset
import io.github.codemastervy.nvrview.model.Settings
import io.github.codemastervy.nvrview.model.StreamKind
import io.github.codemastervy.nvrview.ui.ChoiceDialog
import io.github.codemastervy.nvrview.ui.FocusSurface
import io.github.codemastervy.nvrview.ui.Nav
import io.github.codemastervy.nvrview.ui.Palette
import io.github.codemastervy.nvrview.ui.Route
import io.github.codemastervy.nvrview.ui.TextDialog
import io.github.codemastervy.nvrview.ui.TvButton
import io.github.codemastervy.nvrview.ui.rememberStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@UnstableApi
@Composable
fun HomeScreen(nav: Nav, session: HomeSession) {
    val app = NvrViewApp.instance
    val cfg by app.config.config.collectAsState()
    val s = cfg.settings
    val scope = rememberCoroutineScope()
    val source = LayoutOps.resolve(cfg, session.layoutKey ?: s.homeLayout)
    val grid = (session.grid ?: source.grid ?: s.homeGrid).coerceIn(1, 4)
    val perPage = grid * grid
    val cams = source.cameras
    val pages = ((cams.size + perPage - 1) / perPage).coerceAtLeast(1)
    var page by rememberSaveable(source.key, grid) { mutableIntStateOf(0) }
    if (page >= pages) page = 0
    val tour = session.tour ?: s.tourEnabled
    var showLayouts by remember { mutableStateOf(false) }
    var savePreset by remember { mutableStateOf(false) }
    val firstTile = remember { FocusRequester() }

    // Tour mode: page through the cameras.
    LaunchedEffect(tour, pages, s.tourSeconds) {
        if (!tour || pages <= 1) return@LaunchedEffect
        while (true) { delay(s.tourSeconds.coerceAtLeast(5) * 1000L); page = (page + 1) % pages }
    }

    fun openFull(cam: Camera) = nav.go(Route.Fullscreen(cam.id, cams.map { it.id }))

    Column(
        Modifier.fillMaxSize().background(Palette.bg).onPreviewKeyEvent { ev ->
            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (ev.key) {
                Key.One, Key.NumPad1 -> { session.grid = 1; true }
                Key.Two, Key.NumPad2 -> { session.grid = 2; true }
                Key.Three, Key.NumPad3 -> { session.grid = 3; true }
                Key.Four, Key.NumPad4 -> { session.grid = 4; true }
                Key.ChannelUp, Key.PageDown, Key.MediaNext, Key.MediaFastForward -> { page = (page + 1) % pages; true }
                Key.ChannelDown, Key.PageUp, Key.MediaPrevious, Key.MediaRewind -> { page = (page - 1 + pages) % pages; true }
                Key.Menu, Key.Guide -> { showLayouts = true; true }
                Key.MediaPlayPause, Key.MediaPlay -> { session.tour = !tour; true }
                else -> false
            }
        }
    ) {
        TopBar(
            title = source.name + if (pages > 1) "  ·  page ${page + 1} of $pages" else "",
            settings = s,
            grid = grid,
            tour = tour,
            onLayouts = { showLayouts = true },
            onGrid = { session.grid = if (grid >= 4) 1 else grid + 1 },
            onTour = { session.tour = !tour },
            onPage = if (pages > 1) ({ page = (page + 1) % pages }) else null,
            onSettings = { nav.go(Route.Settings) },
        )
        if (s.motd.isNotBlank()) {
            Text(s.motd, fontSize = 18.sp, color = Color.Black, modifier = Modifier.fillMaxWidth().background(Palette.accent).padding(horizontal = 24.dp, vertical = 6.dp))
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            if (cams.isEmpty()) {
                EmptyHome(cfg.nvrs.isEmpty(), source, onSetup = { nav.go(if (cfg.nvrs.isEmpty()) Route.Onboarding else Route.Cameras) })
            } else {
                val pageCams = cams.drop(page * perPage).take(perPage)
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (r in 0 until grid) {
                        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (c in 0 until grid) {
                                val cam = pageCams.getOrNull(r * grid + c)
                                Box(Modifier.weight(1f).fillMaxSize()) {
                                    if (cam != null) key(cam.id) {
                                        CameraTile(
                                            cam, s, grid,
                                            modifier = if (r == 0 && c == 0) Modifier.focusRequester(firstTile) else Modifier,
                                            onClick = { openFull(cam) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                LaunchedEffect(page, grid, source.key) { runCatching { firstTile.requestFocus() } }
            }
        }
        if (s.showStatusBanner) StatusBanner(cfg)
    }

    if (showLayouts) {
        val sources = LayoutOps.sources(cfg)
        val options = sources + LayoutSource("__save", "+ Save what's on screen as a layout…", null, emptyList())
        ChoiceDialog("Show which cameras?", options, options.firstOrNull { it.key == source.key }, { it.name + if (it.key != "__save") "  (${it.cameras.size})" else "" },
            onDismiss = { showLayouts = false }) { picked ->
            showLayouts = false
            if (picked.key == "__save") savePreset = true else { session.layoutKey = picked.key; session.grid = null }
        }
    }
    if (savePreset) TextDialog("Name for this layout", source.name, onDismiss = { savePreset = false }) { name ->
        savePreset = false
        val preset = LayoutPreset(Ids.new("layout"), name.ifBlank { "My layout" }, grid, cams.map { it.id })
        scope.launch { app.config.update { it.copy(layouts = it.layouts + preset) } }
        session.layoutKey = preset.id
    }
}

/** Per-visit view state (survives going full-screen and back, reset on app restart). */
class HomeSession {
    var layoutKey by mutableStateOf<String?>(null)
    var grid by mutableStateOf<Int?>(null)
    var tour by mutableStateOf<Boolean?>(null)
}

@Composable
private fun TopBar(
    title: String, settings: Settings, grid: Int, tour: Boolean,
    onLayouts: () -> Unit, onGrid: () -> Unit, onTour: () -> Unit, onPage: (() -> Unit)?, onSettings: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            TvButton("Cameras ▾", onLayouts)
            TvButton(LayoutOps.gridLabel(grid), onGrid)
            if (onPage != null) TvButton("Next page", onPage)
            TvButton(if (tour) "Tour: on" else "Tour: off", onTour)
            TvButton("Settings", onSettings)
            if (settings.showClock) Clock(Modifier.padding(start = 12.dp))
        }
    }
}

@Composable
private fun EmptyHome(noNvrs: Boolean, source: LayoutSource, onSetup: () -> Unit) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (noNvrs) "No cameras set up yet" else "No cameras in \"${source.name}\"", fontSize = 30.sp, color = Palette.text, fontWeight = FontWeight.Bold)
        Text(if (noNvrs) "Add your camera recorder to start." else "Pick other cameras with the Cameras button, or change this list in Settings.",
            fontSize = 18.sp, color = Palette.textDim, modifier = Modifier.padding(16.dp))
        val f = remember { FocusRequester() }
        TvButton(if (noNvrs) "Set up cameras" else "Edit cameras", onSetup, primary = true, modifier = Modifier.focusRequester(f))
        LaunchedEffect(Unit) { runCatching { f.requestFocus() } }
    }
}

@UnstableApi
@Composable
fun CameraTile(cam: Camera, s: Settings, grid: Int, modifier: Modifier, onClick: () -> Unit) {
    val app = NvrViewApp.instance
    val entry = rememberStream(cam.id, app.streams.effectiveKind(cam, StreamKind.SUB))
    FocusSurface(onClick = onClick, modifier = modifier.fillMaxSize(), container = Color.Black, focusedContainer = Color.Black) {
        LiveVideo(cam, entry, s, compact = grid >= 3)
    }
}

/** Shared tile/full-screen rendering: video + thumbnail while connecting + status + overlays. */
@UnstableApi
@Composable
fun LiveVideo(
    cam: Camera,
    entry: io.github.codemastervy.nvrview.player.StreamEntry,
    s: Settings,
    compact: Boolean,
    zoom: Float = 1f,
    panX: Float = 0f,
    panY: Float = 0f,
    statsOverride: Boolean? = null,
) {
    val app = NvrViewApp.instance
    val st by entry.status.collectAsState()
    val health by app.streams.health.collectAsState()
    val live = st.state == io.github.codemastervy.nvrview.player.LiveState.LIVE
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (!live) {
            val thumb = app.streams.thumbFile(cam.id)
            if (thumb.exists()) coil3.compose.AsyncImage(
                model = coil3.request.ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current).data(thumb)
                    .memoryCacheKey(cam.id + thumb.lastModified()).build(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                alpha = 0.45f,
                contentScale = if (s.crop) androidx.compose.ui.layout.ContentScale.Crop else androidx.compose.ui.layout.ContentScale.Fit,
            )
        }
        io.github.codemastervy.nvrview.ui.VideoSurface(entry, s.crop, Modifier.fillMaxSize(), zoom, panX, panY)
        if (!live) StatusOverlay(cam, st, health[cam.id], compact)
        if (s.showNames) {
            Text(cam.name, fontSize = if (compact) 14.sp else 18.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp).background(Color(0x99000000), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
        }
        val dotColor = when (st.state) {
            io.github.codemastervy.nvrview.player.LiveState.LIVE -> Palette.ok
            io.github.codemastervy.nvrview.player.LiveState.CONNECTING, io.github.codemastervy.nvrview.player.LiveState.RECONNECTING -> Palette.warn
            io.github.codemastervy.nvrview.player.LiveState.LIMITED -> Palette.textDim
            else -> Palette.bad
        }
        Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) { io.github.codemastervy.nvrview.ui.StatusDot(dotColor) }
        if ((statsOverride ?: s.showStats) && live) {
            Text(
                "${st.width}×${st.height} · ${st.codec ?: "?"} · ${"%.0f".format(st.fps)} fps · " +
                    (if (st.bitrateKbps > 0) "${st.bitrateKbps} kbps" else "bitrate n/a") + " · ${st.transport}",
                fontSize = 12.sp, color = Color.White,
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp).background(Color(0x99000000), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun StatusOverlay(cam: Camera, st: io.github.codemastervy.nvrview.player.StreamStatus, h: io.github.codemastervy.nvrview.player.CameraHealth?, compact: Boolean) {
    val probeOffline = h?.online == false && st.message == null
    val (title, color) = when (st.state) {
        io.github.codemastervy.nvrview.player.LiveState.CONNECTING -> if (probeOffline) "Trying to reach ${cam.name}…" to Palette.warn else "Connecting…" to Palette.text
        io.github.codemastervy.nvrview.player.LiveState.RECONNECTING -> "Reconnecting to ${cam.name}…" to Palette.warn
        io.github.codemastervy.nvrview.player.LiveState.OFFLINE -> "${cam.name} is offline" to Palette.bad
        io.github.codemastervy.nvrview.player.LiveState.LIMITED -> "Paused" to Palette.textDim
        io.github.codemastervy.nvrview.player.LiveState.NO_URL -> "Not set up" to Palette.textDim
        else -> "" to Palette.text
    }
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, fontSize = if (compact) 15.sp else 22.sp, color = color, fontWeight = FontWeight.SemiBold)
        val detail = buildString {
            (st.message ?: h?.lastError?.takeIf { probeOffline })?.let { append(it) }
            val seen = h?.lastSeen ?: 0
            if (st.state == io.github.codemastervy.nvrview.player.LiveState.OFFLINE || st.state == io.github.codemastervy.nvrview.player.LiveState.RECONNECTING) {
                if (seen > 0) append(if (isEmpty()) "" else "\n").append("Last seen ${timeOf(seen)}")
            }
        }
        if (detail.isNotEmpty() && !(compact && st.state == io.github.codemastervy.nvrview.player.LiveState.CONNECTING && !probeOffline)) {
            Text(detail, fontSize = if (compact) 12.sp else 16.sp, color = Palette.textDim, maxLines = if (compact) 3 else 5, overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

fun timeOf(t: Long): String {
    val today = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.getDefault())
    val now = System.currentTimeMillis()
    return if (today.format(java.util.Date(t)) == today.format(java.util.Date(now)))
        java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(t))
    else java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.getDefault()).format(java.util.Date(t))
}

@Composable
fun Clock(modifier: Modifier = Modifier, size: Int = 24) {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000L - now % 1000L) } }
    Text(java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(now)),
        fontSize = size.sp, color = Palette.text, fontWeight = FontWeight.SemiBold, modifier = modifier)
}

/** Big, readable line the viewer can read out over the phone. */
@UnstableApi
@Composable
fun StatusBanner(cfg: io.github.codemastervy.nvrview.model.AppConfig) {
    val health by NvrViewApp.instance.streams.health.collectAsState()
    val cams = cfg.visibleCameras()
    if (cams.isEmpty()) return
    val offline = cams.filter { health[it.id]?.online == false }.sortedBy { health[it.id]?.since ?: 0 }
    val known = cams.count { health[it.id]?.online != null }
    val (text, color) = when {
        offline.isNotEmpty() -> {
            val first = offline.first()
            "${first.name} offline since ${timeOf(health[first.id]!!.since)}" + (if (offline.size > 1) "  (+${offline.size - 1} more)" else "") to Palette.bad
        }
        known == 0 -> "Checking cameras…" to Palette.surfaceHi
        known < cams.size -> "All checked cameras online ($known of ${cams.size} checked)" to Palette.accentDark
        else -> "All cameras online" to Palette.accentDark
    }
    Row(Modifier.fillMaxWidth().background(color).padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text((if (offline.isNotEmpty()) "⚠  " else "●  ") + text, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
    }
}
