package io.github.codemastervy.nvrview.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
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
import io.github.codemastervy.nvrview.ui.ToolButton
import io.github.codemastervy.nvrview.ui.SlidersGlyph
import androidx.compose.ui.focus.onFocusChanged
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
    // No grid sizes: every camera is on screen and the layout scales to how many there are.
    val perPage = LayoutOps.MAX_TILES
    val cams = source.cameras
    val pages = ((cams.size + perPage - 1) / perPage).coerceAtLeast(1)
    var page by rememberSaveable(source.key) { mutableIntStateOf(0) }
    if (page >= pages) page = 0
    val tour = session.tour ?: s.tourEnabled
    val firstTile = remember { FocusRequester() }
    var focusedId by remember { mutableStateOf<String?>(null) }

    // Tour mode: page through the cameras.
    LaunchedEffect(tour, pages, s.tourSeconds) {
        if (!tour || pages <= 1) return@LaunchedEffect
        while (true) { delay(s.tourSeconds.coerceAtLeast(5) * 1000L); page = (page + 1) % pages }
    }

    val pageCams = cams.drop(page * perPage).take(perPage)
    // A TV can only decode a handful of streams at once. When the page has more cameras than that,
    // tiles show still pictures and the live slots cycle through them; the focused tile is always live.
    val cap = s.decoderCap.coerceIn(1, 16)
    val rotating = pageCams.size > cap
    var liveIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val pageKey = pageCams.joinToString(",") { it.id }
    LaunchedEffect(pageKey, rotating, cap) {
        if (!rotating) return@LaunchedEffect
        val batch = (cap - 1).coerceAtLeast(1)
        // Cameras without any picture yet go first so the wall fills quickly.
        val order = pageCams.sortedBy { if (app.streams.thumbFile(it.id).exists()) 1 else 0 }.map { it.id }
        while (true) {
            for (chunk in order.chunked(batch)) { liveIds = chunk.toSet(); delay(5000) }
        }
    }

    fun openFull(cam: Camera) { session.lastOpened = cam.id; nav.go(Route.Fullscreen(cam.id, cams.map { it.id })) }
    // Focus starts on the camera last opened full screen (if it's on this page), otherwise the first one.
    val focusTarget = pageCams.firstOrNull { it.id == session.lastOpened }?.id ?: pageCams.firstOrNull()?.id

    Column(
        Modifier.fillMaxSize().background(Palette.bg).onPreviewKeyEvent { ev ->
            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (ev.key) {
                Key.ChannelUp, Key.PageDown, Key.MediaNext, Key.MediaFastForward -> { page = (page + 1) % pages; true }
                Key.ChannelDown, Key.PageUp, Key.MediaPrevious, Key.MediaRewind -> { page = (page - 1 + pages) % pages; true }
                Key.MediaPlayPause, Key.MediaPlay -> { session.tour = !tour; true }
                Key.Menu -> { nav.go(Route.Settings); true }
                // 1-9 on the remote opens that camera.
                else -> digit(ev.key)?.let { cams.getOrNull(it - 1) }?.let { openFull(it); true } ?: false
            }
        }
    ) {
        val focusedName = cams.firstOrNull { it.id == focusedId }?.name
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(source.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = buildList {
                    add("${cams.size} camera" + if (cams.size == 1) "" else "s")
                    if (pages > 1) add("page ${page + 1} of $pages")
                    if (tour && pages > 1) add("touring")
                    if (pageCams.size > 100 && focusedName != null) add(focusedName)
                }.joinToString("  ·  ")
                Text(sub, fontSize = 13.sp, color = Palette.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ToolButton("Settings", { nav.go(Route.Settings) }) { SlidersGlyph(it) }
                if (s.showClock) Clock(Modifier.padding(start = 12.dp), size = 18)
            }
        }
        if (s.motd.isNotBlank()) {
            Text(s.motd, fontSize = 14.sp, color = Palette.text,
                modifier = Modifier.fillMaxWidth().background(Palette.surfaceHi).padding(horizontal = 20.dp, vertical = 6.dp))
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 8.dp)) {
            if (cams.isEmpty()) {
                EmptyHome(cfg.nvrs.isEmpty(), source, onSetup = { nav.go(if (cfg.nvrs.isEmpty()) Route.Onboarding else Route.Cameras) })
            } else {
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
                    // Only the cameras there are, sized to fill the space.
                    val rows: List<Int> = LayoutOps.fitRows(pageCams.size, maxWidth.value, maxHeight.value)
                    val tileGrid = maxOf(rows.size, rows.maxOrNull() ?: 1)   // text sizes follow the busiest row
                    val gap = if (tileGrid <= 4) 4.dp else 2.dp
                    // Tiles keep the picture's 16:9 shape, so names and the focus outline sit on the video.
                    // Spare space (e.g. 2 or 6 cameras on a 16:9 screen) gathers around the block, not inside every tile.
                    // With "Fill the tile (crop)" on, tiles stretch to fill their share of the screen instead.
                    val aspect = 16f / 9f
                    val areaW = maxWidth
                    val cellH = (maxHeight - gap * (rows.size - 1)) / rows.size
                    Column(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically),
                    ) {
                        var start = 0
                        for (count in rows) {
                            val rowStart = start
                            start += count
                            val cellW = (areaW - gap * (count - 1)) / count
                            val tileW = if (s.crop) cellW else minOf(cellW, cellH * aspect)
                            val tileH = if (s.crop) cellH else tileW / aspect
                            Row(
                                Modifier.fillMaxWidth().height(tileH),
                                horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
                            ) {
                                for (c in 0 until count) {
                                    val cam = pageCams.getOrNull(rowStart + c)
                                    Box(Modifier.width(tileW).fillMaxHeight().background(Color(0xFF050506))) {
                                        if (cam != null) key(cam.id) {
                                            CameraTile(
                                                cam, s, tileGrid,
                                                live = !rotating || cam.id in liveIds || cam.id == focusedId,
                                                quiet = rotating,
                                                modifier = (if (cam.id == focusTarget) Modifier.focusRequester(firstTile) else Modifier)
                                                    .onFocusChanged { if (it.isFocused || it.hasFocus) focusedId = cam.id },
                                                onClick = { openFull(cam) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                // Focus the remembered camera when the page or view changes.
                LaunchedEffect(page, source.key) { runCatching { firstTile.requestFocus() } }
            }
        }
        if (s.showStatusBanner) StatusBanner(cfg)
    }
}

/** Per-visit view state (survives going full-screen and back, reset on app restart). */
class HomeSession {
    var layoutKey by mutableStateOf<String?>(null)
    var tour by mutableStateOf<Boolean?>(null)
    var lastOpened by mutableStateOf<String?>(null)
}

@Composable
private fun EmptyHome(noNvrs: Boolean, source: LayoutSource, onSetup: () -> Unit) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (noNvrs) "No cameras yet" else "No cameras in ${source.name}", fontSize = 24.sp, color = Palette.text, fontWeight = FontWeight.SemiBold)
        Text(if (noNvrs) "Add your camera recorder to get started." else "Choose which cameras to show in Settings.",
            fontSize = 16.sp, color = Palette.textDim, modifier = Modifier.padding(top = 8.dp, bottom = 20.dp))
        val f = remember { FocusRequester() }
        TvButton(if (noNvrs) "Add recorder" else "Open settings", onSetup, primary = true, modifier = Modifier.focusRequester(f))
        LaunchedEffect(Unit) { runCatching { f.requestFocus() } }
    }
}

@UnstableApi
@Composable
fun CameraTile(cam: Camera, s: Settings, grid: Int, live: Boolean, quiet: Boolean, modifier: Modifier, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick, modifier = modifier.fillMaxSize(),
        container = Color.Black, focusedContainer = Color.Black,
        shape = androidx.compose.ui.graphics.RectangleShape,
    ) {
        if (live) {
            val entry = rememberStream(cam.id, NvrViewApp.instance.streams.effectiveKind(cam, StreamKind.SUB))
            LiveVideo(cam, entry, s, compact = grid >= 3, grid = grid, quiet = quiet)
        } else {
            StillTile(cam, s, grid)
        }
    }
}

/** Last saved picture of a camera, refreshed whenever a new one is saved. */
@UnstableApi
@Composable
private fun Still(cam: Camera, s: Settings, alpha: Float = 1f) {
    val app = NvrViewApp.instance
    val thumbs by app.streams.thumbs.collectAsState()
    val file = app.streams.thumbFile(cam.id)
    if (!file.exists()) return
    val key = cam.id + "@" + (thumbs[cam.id] ?: file.lastModified())
    var shown by remember { mutableStateOf<String?>(null) }
    coil3.compose.AsyncImage(
        model = coil3.request.ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current).data(file)
            .memoryCacheKey(key).placeholderMemoryCacheKey(shown)
            .diskCachePolicy(coil3.request.CachePolicy.DISABLED)
            .listener(onSuccess = { _, _ -> shown = key }).build(),
        contentDescription = null,
        modifier = Modifier.fillMaxSize(),
        alpha = alpha,
        contentScale = if (s.crop) androidx.compose.ui.layout.ContentScale.Crop else androidx.compose.ui.layout.ContentScale.Fit,
    )
}

@UnstableApi
@Composable
private fun StillTile(cam: Camera, s: Settings, grid: Int) {
    val health by NvrViewApp.instance.streams.health.collectAsState()
    val offline = health[cam.id]?.online == false
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Still(cam, s, alpha = if (offline) 0.35f else 1f)
        if (offline) TileState("Offline", Palette.bad, grid)
        NameLabel(cam, s, grid)
    }
}

@Composable
private fun TileState(text: String, color: Color, grid: Int) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            io.github.codemastervy.nvrview.ui.StatusDot(color, if (grid >= 8) 6.dp else 8.dp)
            if (grid < 12) Text(text, fontSize = if (grid >= 6) 10.sp else 13.sp, color = Palette.text, modifier = Modifier.padding(start = 6.dp))
        }
    }
}

/** Camera name on a soft gradient along the bottom edge. Hidden on 12×12 and up (the header shows the focused name). */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.NameLabel(cam: Camera, s: Settings, grid: Int) {
    if (!s.showNames || grid >= 12) return
    val small = grid >= 6
    Box(
        Modifier.align(Alignment.BottomStart).fillMaxWidth()
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000))))
            .padding(start = if (small) 5.dp else 10.dp, end = 6.dp, top = if (small) 8.dp else 18.dp, bottom = if (small) 3.dp else 7.dp)
    ) {
        Text(cam.name, fontSize = when { grid >= 8 -> 9.sp; small -> 11.sp; grid >= 3 -> 13.sp; else -> 15.sp },
            fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    grid: Int = 1,
    /** Big-grid mode: keep showing the still picture while connecting, without status text. */
    quiet: Boolean = false,
    showName: Boolean = true,
) {
    val app = NvrViewApp.instance
    val st by entry.status.collectAsState()
    val health by app.streams.health.collectAsState()
    val live = st.state == io.github.codemastervy.nvrview.player.LiveState.LIVE
    val offline = st.state == io.github.codemastervy.nvrview.player.LiveState.OFFLINE
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (!live) Still(cam, s, alpha = if (quiet && !offline) 1f else 0.35f)
        io.github.codemastervy.nvrview.ui.VideoSurface(entry, s.crop, Modifier.fillMaxSize(), zoom, panX, panY)
        when {
            live -> Unit
            grid >= 6 || (quiet && !offline) -> if (offline) TileState("Offline", Palette.bad, grid)
                else if (!quiet) TileState("Connecting", Palette.warn, grid)
            else -> StatusOverlay(cam, st, health[cam.id], compact)
        }
        if (showName) NameLabel(cam, s, if (compact) grid.coerceAtLeast(3) else grid)
        if ((statsOverride ?: s.showStats) && live) {
            Text(
                "${st.width}×${st.height} · ${st.codec ?: "?"} · ${"%.0f".format(st.fps)} fps · " +
                    (if (st.bitrateKbps > 0) "${st.bitrateKbps} kbps" else "bitrate n/a") + " · ${st.transport}",
                fontSize = 12.sp, color = Color.White,
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp).background(Color(0x99000000), RoundedCornerShape(3.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun StatusOverlay(cam: Camera, st: io.github.codemastervy.nvrview.player.StreamStatus, h: io.github.codemastervy.nvrview.player.CameraHealth?, compact: Boolean) {
    val probeOffline = h?.online == false && st.message == null
    val (title, color) = when (st.state) {
        io.github.codemastervy.nvrview.player.LiveState.CONNECTING -> if (probeOffline) "Trying to reach ${cam.name}…" to Palette.warn else "Connecting…" to Palette.warn
        io.github.codemastervy.nvrview.player.LiveState.RECONNECTING -> "Reconnecting to ${cam.name}…" to Palette.warn
        io.github.codemastervy.nvrview.player.LiveState.OFFLINE -> "${cam.name} is offline" to Palette.bad
        io.github.codemastervy.nvrview.player.LiveState.LIMITED -> "Paused" to Palette.textDim
        io.github.codemastervy.nvrview.player.LiveState.NO_URL -> "Not set up" to Palette.textDim
        else -> "" to Palette.text
    }
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            io.github.codemastervy.nvrview.ui.StatusDot(color, if (compact) 7.dp else 9.dp)
            Text(title, fontSize = if (compact) 13.sp else 18.sp, color = Palette.text, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 8.dp))
        }
        val detail = buildString {
            (st.message ?: h?.lastError?.takeIf { probeOffline })?.let { append(it) }
            val seen = h?.lastSeen ?: 0
            if (st.state == io.github.codemastervy.nvrview.player.LiveState.OFFLINE || st.state == io.github.codemastervy.nvrview.player.LiveState.RECONNECTING) {
                if (seen > 0) append(if (isEmpty()) "" else "\n").append("Last seen ${timeOf(seen)}")
            }
        }
        if (detail.isNotEmpty() && !(compact && st.state == io.github.codemastervy.nvrview.player.LiveState.CONNECTING && !probeOffline)) {
            Text(detail, fontSize = if (compact) 11.sp else 14.sp, color = Palette.textDim, maxLines = if (compact) 2 else 4, overflow = TextOverflow.Ellipsis,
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
fun Clock(modifier: Modifier = Modifier, size: Int = 24, pattern: String = "HH:mm", color: Color = Palette.text) {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000L - now % 1000L) } }
    Text(java.text.SimpleDateFormat(pattern, locale).format(java.util.Date(now)),
        fontSize = size.sp, color = color, fontWeight = FontWeight.Medium, style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"), modifier = modifier)
}

/** Slim bar that only appears when a camera is offline; plain enough to read out over the phone. */
@UnstableApi
@Composable
fun StatusBanner(cfg: io.github.codemastervy.nvrview.model.AppConfig) {
    val health by NvrViewApp.instance.streams.health.collectAsState()
    val cams = cfg.visibleCameras()
    val offline = cams.filter { health[it.id]?.online == false }.sortedBy { health[it.id]?.since ?: 0 }
    if (offline.isEmpty()) return
    val first = offline.first()
    val text = if (offline.size == 1) "${first.name} is offline since ${timeOf(health[first.id]!!.since)}"
        else "${offline.size} cameras offline  ·  ${first.name} since ${timeOf(health[first.id]!!.since)}"
    Row(Modifier.fillMaxWidth().background(Color(0xFF2A1215)).padding(horizontal = 20.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        io.github.codemastervy.nvrview.ui.StatusDot(Palette.bad, 8.dp)
        Text(text, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Palette.text, modifier = Modifier.padding(start = 10.dp))
    }
}
