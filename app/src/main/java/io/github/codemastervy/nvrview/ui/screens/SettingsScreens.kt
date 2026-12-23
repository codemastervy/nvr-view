package io.github.codemastervy.nvrview.ui.screens

import io.github.codemastervy.nvrview.ui.count
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.media3.common.util.UnstableApi
import io.github.codemastervy.nvrview.BuildConfig
import io.github.codemastervy.nvrview.NvrViewApp
import io.github.codemastervy.nvrview.data.LayoutOps
import io.github.codemastervy.nvrview.data.NvrOps
import io.github.codemastervy.nvrview.model.Camera
import io.github.codemastervy.nvrview.model.Group
import io.github.codemastervy.nvrview.model.Ids
import io.github.codemastervy.nvrview.model.Quality
import io.github.codemastervy.nvrview.model.Settings
import io.github.codemastervy.nvrview.model.Transport
import io.github.codemastervy.nvrview.ui.ChoiceItem
import io.github.codemastervy.nvrview.ui.ConfirmDialog
import io.github.codemastervy.nvrview.ui.InfoText
import io.github.codemastervy.nvrview.ui.Nav
import io.github.codemastervy.nvrview.ui.NumberItem
import io.github.codemastervy.nvrview.ui.Palette
import io.github.codemastervy.nvrview.ui.Route
import io.github.codemastervy.nvrview.ui.RowItem
import io.github.codemastervy.nvrview.ui.SettingsPage
import io.github.codemastervy.nvrview.ui.TextDialog
import io.github.codemastervy.nvrview.ui.TextItem
import io.github.codemastervy.nvrview.ui.ToggleItem
import io.github.codemastervy.nvrview.ui.section
import kotlinx.coroutines.launch

@UnstableApi
@Composable
fun SettingsScreen(nav: Nav) {
    val app = NvrViewApp.instance
    val cfg by app.config.config.collectAsState()
    SettingsPage("Settings", "${count(cfg.nvrs.size, "recorder")} · ${count(cfg.cameras.size, "camera")} · version ${BuildConfig.VERSION_NAME}") {
        item { RowItem("Set up from my phone", "Easiest: scan a QR code and change everything on your phone") { nav.go(Route.PhoneSetup) } }
        item { RowItem("Recorders", "Add, test or remove a camera recorder") { nav.go(Route.NvrList) } }
        item { RowItem("Cameras and rooms", "Names, order, rooms, saved views") { nav.go(Route.CameraMenu) } }
        item { RowItem("Picture and tour", "Tour, clock and how the picture fills the tile") { nav.go(Route.Display) } }
        item { RowItem("Help", "Status, updates, backups, logs for your helper") { nav.go(Route.Help) } }
    }
}

@UnstableApi
@Composable
fun CameraMenuScreen(nav: Nav) {
    val cfg by NvrViewApp.instance.config.config.collectAsState()
    SettingsPage("Cameras and rooms") {
        item { RowItem("Cameras", "${count(cfg.cameras.size, "camera")}: rename, hide, reorder, favourites, quality") { nav.go(Route.Cameras) } }
        item { RowItem("Rooms", "${count(cfg.groups.size, "room")}") { nav.go(Route.Groups) } }
        item { RowItem("Saved views", "${cfg.layouts.size} saved · opens on: ${LayoutOps.resolve(cfg, cfg.settings.homeLayout).name}") { nav.go(Route.Layouts) } }
    }
}

@UnstableApi
@Composable
fun HelpScreen(nav: Nav) {
    val app = NvrViewApp.instance
    SettingsPage("Help") {
        item { RowItem("Status and support", "Is everything working? Send logs to your helper") { nav.go(Route.Support) } }
        item { RowItem("Dropouts", "When each camera went off and came back") { nav.go(Route.Outages) } }
        item { RowItem("Updates", app.runtime.lastUpdateResult) { nav.go(Route.Updates) } }
        item { RowItem("Backups", "Undo changes: restore an earlier setup") { nav.go(Route.Backups) } }
        section("For your helper")
        item { RowItem("Diagnostics", "Exact addresses tried, errors, codecs") { nav.go(Route.Diagnostics(null)) } }
        item { RowItem("Remote management", "Remote setup file, heartbeat, tokens") { nav.go(Route.Admin) } }
        item { RowItem("Run the welcome guide again", null) { nav.go(Route.Onboarding) } }
    }
}

@UnstableApi
@Composable
fun DisplayScreen() {
    val app = NvrViewApp.instance
    val cfg by app.config.config.collectAsState()
    val s = cfg.settings
    val scope = rememberCoroutineScope()
    fun set(f: (Settings) -> Settings) = scope.launch { app.config.update { it.copy(settings = f(it.settings)) } }
    SettingsPage("Picture and tour") {
        section("Home screen")
        item {
            val sources = LayoutOps.sources(cfg)
            ChoiceItem("Home layout (shown when the app opens)", null, sources, LayoutOps.resolve(cfg, s.homeLayout), { it.name }) { src -> set { it.copy(homeLayout = src.key) } }
        }
        item { ToggleItem("Fill the tile (crop)", "Off = show the whole picture with black bars", s.crop) { v -> set { it.copy(crop = v) } } }
        section("Tour mode")
        item { ToggleItem("Start with tour on", "Pages through cameras automatically. Play/Pause on the remote toggles it.", s.tourEnabled) { v -> set { it.copy(tourEnabled = v) } } }
        item { NumberItem("Tour interval", null, s.tourSeconds, 5..300, 5, { "$it s" }) { v -> set { it.copy(tourSeconds = v) } } }
        section("Overlays")
        item { ToggleItem("Clock", null, s.showClock) { v -> set { it.copy(showClock = v) } } }
        item { ToggleItem("Camera names", null, s.showNames) { v -> set { it.copy(showNames = v) } } }
        item { ToggleItem("Network info on each camera", "Resolution, codec, frame rate, bitrate", s.showStats) { v -> set { it.copy(showStats = v) } } }
        item { ToggleItem("Status banner", "\"All cameras online\" / which camera is offline", s.showStatusBanner) { v -> set { it.copy(showStatusBanner = v) } } }
        section("Night")
        item { NumberItem("Dim the screen at night", "For a TV that stays on in a bedroom or hallway", s.nightDim, 0..90, 10, { if (it == 0) "Off" else "$it% darker" }) { v -> set { it.copy(nightDim = v) } } }
        if (s.nightDim > 0) {
            item { NumberItem("From", null, s.nightFrom, 0..23, 1, ::hourLabel) { v -> set { it.copy(nightFrom = v) } } }
            item { NumberItem("Until", null, s.nightTo, 0..23, 1, ::hourLabel) { v -> set { it.copy(nightTo = v) } } }
        }
        section("Performance")
        item { NumberItem("Most cameras playing at once", "Lower this if the TV struggles. Others show a still picture.", s.decoderCap, 1..16) { v -> set { it.copy(decoderCap = v) }; app.streams.restartAll() } }
    }
}

@UnstableApi
@Composable
fun CamerasScreen(nav: Nav) {
    val app = NvrViewApp.instance
    val cfg by app.config.config.collectAsState()
    val scope = rememberCoroutineScope()
    SettingsPage("Cameras", "OK = edit. Left/Right = move up/down in the order.") {
        if (cfg.cameras.isEmpty()) item { InfoText("No cameras yet. Add a recorder first.") }
        cfg.cameras.sortedBy { it.order }.forEach { c ->
            item(key = c.id) {
                val nvr = cfg.nvr(c.nvrId)
                val group = cfg.groups.firstOrNull { it.id == c.groupId }?.name
                RowItem(
                    (if (c.favourite) "★ " else "") + c.name,
                    listOfNotNull(nvr?.name?.let { "$it ch ${c.channel}" }, group, if (c.hidden) "hidden" else null,
                        c.quality.takeIf { it != Quality.AUTO }?.label, c.transport.takeIf { it != Transport.TCP }?.name).joinToString(" · "),
                    value = "‹ move ›",
                    onKey = { k ->
                        when (k) {
                            androidx.compose.ui.input.key.Key.DirectionLeft -> { scope.launch { app.config.update { NvrOps.move(it, c.id, -1) } }; true }
                            androidx.compose.ui.input.key.Key.DirectionRight -> { scope.launch { app.config.update { NvrOps.move(it, c.id, 1) } }; true }
                            else -> false
                        }
                    },
                ) { nav.go(Route.CameraEdit(c.id)) }
            }
        }
    }
}

@UnstableApi
@Composable
fun CameraEditScreen(nav: Nav, id: String) {
    val app = NvrViewApp.instance
    val cfg by app.config.config.collectAsState()
    val scope = rememberCoroutineScope()
    val cam = cfg.camera(id) ?: return
    var test by remember { mutableStateOf(false) }
    fun set(c: Camera, restart: Boolean = false) = scope.launch {
        app.config.update { NvrOps.updateCamera(it, c) }
        if (restart) app.streams.restartAll()
    }
    SettingsPage(cam.name, "${cfg.nvr(cam.nvrId)?.name ?: "?"} · channel ${cam.channel}") {
        item { RowItem("Test this camera", "Checks the address and shows the picture") { test = true } }
        item { TextItem("Name", cam.name) { set(cam.copy(name = it.trim().ifEmpty { cam.name })) } }
        item { ToggleItem("Show this camera", null, !cam.hidden) { set(cam.copy(hidden = !it)) } }
        item { ToggleItem("Favourite", "Shown in the Favourites layout", cam.favourite) { set(cam.copy(favourite = it)) } }
        item {
            val none = Group("", "No room")
            ChoiceItem("Room", null, listOf(none) + cfg.groups.sortedBy { it.order }, cfg.groups.firstOrNull { it.id == cam.groupId } ?: none, { it.name }) {
                set(cam.copy(groupId = it.id.ifEmpty { null }))
            }
        }
        item { ChoiceItem("Stream quality", "Auto = small stream in the grid, full quality when opened", Quality.entries.toList(), cam.quality, { it.label }) { set(cam.copy(quality = it), true) } }
        item { ChoiceItem("Network transport", "TCP is the most reliable on Wi-Fi", Transport.entries.toList(), cam.transport, { it.label }) { set(cam.copy(transport = it), true) } }
        item { ToggleItem("Sound when opened full-screen", "Muted by default", cam.audio) { set(cam.copy(audio = it)) } }
        section("Advanced")
        item { TextItem("ONVIF main stream address (optional)", cam.onvifMainUri ?: "", "Overrides the recorder's template. Leave empty to use the template.") { set(cam.copy(onvifMainUri = it.trim().ifEmpty { null }), true) } }
        item { TextItem("ONVIF sub stream address (optional)", cam.onvifSubUri ?: "") { set(cam.copy(onvifSubUri = it.trim().ifEmpty { null }), true) } }
        item { RowItem("Diagnostics for this camera", null) { nav.go(Route.Diagnostics(cam.id)) } }
    }
    if (test) CameraTestDialog(cam, onDismiss = { test = false }, onDiagnostics = { test = false; nav.go(Route.Diagnostics(cam.id)) })
}

@UnstableApi
@Composable
fun GroupsScreen() {
    val app = NvrViewApp.instance
    val cfg by app.config.config.collectAsState()
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Group?>(null) }
    var deleting by remember { mutableStateOf<Group?>(null) }
    SettingsPage("Rooms (groups)", "Rooms appear in the Cameras ▾ list on the home screen. Assign cameras in Settings › Cameras.") {
        item { RowItem("+ Add a room", "For example Front, Yard, Garage") { adding = true } }
        cfg.groups.sortedBy { it.order }.forEach { g ->
            item(key = g.id) {
                RowItem(g.name, "${count(cfg.cameras.count { it.groupId == g.id }, "camera")} · long-press to delete", onLongClick = { deleting = g }) { editing = g }
            }
        }
    }
    if (adding) TextDialog("Room name", "", onDismiss = { adding = false }) { name ->
        adding = false
        if (name.isNotBlank()) scope.launch { app.config.update { it.copy(groups = it.groups + Group(Ids.new("grp"), name.trim(), it.groups.size)) } }
    }
    editing?.let { g ->
        TextDialog("Rename room", g.name, onDismiss = { editing = null }) { name ->
            editing = null
            scope.launch { app.config.update { c -> c.copy(groups = c.groups.map { if (it.id == g.id) it.copy(name = name.trim().ifEmpty { g.name }) else it }) } }
        }
    }
    deleting?.let { g ->
        ConfirmDialog("Delete room ${g.name}?", "The cameras stay; they just won't be in a room.", "Delete", onDismiss = { deleting = null }) {
            deleting = null
            scope.launch {
                app.config.update { c ->
                    c.copy(groups = c.groups.filterNot { it.id == g.id }, cameras = c.cameras.map { if (it.groupId == g.id) it.copy(groupId = null) else it },
                        layouts = c.layouts.map { if (it.groupId == g.id) it.copy(groupId = null) else it })
                }
            }
        }
    }
}

@UnstableApi
@Composable
fun LayoutsScreen(nav: Nav) {
    val app = NvrViewApp.instance
    val cfg by app.config.config.collectAsState()
    val scope = rememberCoroutineScope()
    var deleting by remember { mutableStateOf<String?>(null) }
    SettingsPage("Saved views", "A view is a set of cameras. Turn on \"Show when the app opens\" to use one on the home screen.") {
        item { RowItem("+ New view", null) { nav.go(Route.LayoutEdit(null)) } }
        cfg.layouts.forEach { l ->
            item(key = l.id) {
                val home = cfg.settings.homeLayout == l.id
                RowItem(l.name + if (home) "  (home)" else "", "${if (l.cameraIds.isEmpty()) "all cameras" else "${count(l.cameraIds.size, "camera")}"} · long-press to delete",
                    onLongClick = { deleting = l.id }) { nav.go(Route.LayoutEdit(l.id)) }
            }
        }
    }
    deleting?.let { id ->
        ConfirmDialog("Delete this layout?", "", "Delete", onDismiss = { deleting = null }) {
            deleting = null
            scope.launch { app.config.update { c -> c.copy(layouts = c.layouts.filterNot { it.id == id }, settings = if (c.settings.homeLayout == id) c.settings.copy(homeLayout = "all") else c.settings) } }
        }
    }
}

@UnstableApi
@Composable
fun LayoutEditScreen(nav: Nav, id: String?) {
    val app = NvrViewApp.instance
    val cfg by app.config.config.collectAsState()
    val scope = rememberCoroutineScope()
    var layout by remember(id) { mutableStateOf(cfg.layouts.firstOrNull { it.id == id } ?: io.github.codemastervy.nvrview.model.LayoutPreset(Ids.new("layout"), "New view")) }
    fun persist(l: io.github.codemastervy.nvrview.model.LayoutPreset) {
        layout = l
        scope.launch { app.config.update { c -> c.copy(layouts = if (c.layouts.any { it.id == l.id }) c.layouts.map { if (it.id == l.id) l else it } else c.layouts + l) } }
    }
    SettingsPage(layout.name, "Changes are saved as you go. Ticked cameras are shown in the order you ticked them.") {
        item { TextItem("Name", layout.name) { persist(layout.copy(name = it.trim().ifEmpty { layout.name })) } }
        item {
            ToggleItem("Show when the app opens", "The home screen shows these cameras", cfg.settings.homeLayout == layout.id) { on ->
                persist(layout)
                scope.launch { app.config.update { it.copy(settings = it.settings.copy(homeLayout = if (on) layout.id else "all")) } }
            }
        }
        section("Cameras (none ticked = all cameras)")
        cfg.cameras.sortedBy { it.order }.forEach { c ->
            item(key = c.id) {
                val pos = layout.cameraIds.indexOf(c.id)
                RowItem(c.name, cfg.nvr(c.nvrId)?.name, value = if (pos >= 0) "✓ ${pos + 1}" else "", valueColor = Palette.accent) {
                    persist(layout.copy(cameraIds = if (pos >= 0) layout.cameraIds - c.id else layout.cameraIds + c.id))
                }
            }
        }
    }
}

private fun hourLabel(h: Int) = "%02d:00".format(h)

/** "It keeps going off at night": when cameras dropped out, how long for and why. */
@UnstableApi
@Composable
fun OutagesScreen() {
    val outages = NvrViewApp.instance.streams.outages
    val list by outages.list.collectAsState()
    SettingsPage("Dropouts", "Times a camera was off for a minute or more while this app was open.") {
        if (list.isEmpty()) item { InfoText("None recorded.") }
        list.forEach { o ->
            item(key = o.cameraId + o.start) {
                RowItem(o.name, "${timeOf(o.start)} · ${o.reason}", if (o.end > 0) io.github.codemastervy.nvrview.data.Outages.length(o.end - o.start) else "Still off",
                    valueColor = if (o.end > 0) Palette.textDim else Palette.bad) {}
            }
        }
        if (list.isNotEmpty()) item { RowItem("Clear this list", null) { outages.clear() } }
    }
}
