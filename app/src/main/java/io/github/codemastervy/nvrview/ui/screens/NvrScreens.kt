package io.github.codemastervy.nvrview.ui.screens

import io.github.codemastervy.nvrview.ui.count
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import io.github.codemastervy.nvrview.NvrViewApp
import io.github.codemastervy.nvrview.data.NvrOps
import io.github.codemastervy.nvrview.model.Brand
import io.github.codemastervy.nvrview.model.Camera
import io.github.codemastervy.nvrview.model.Ids
import io.github.codemastervy.nvrview.model.Nvr
import io.github.codemastervy.nvrview.stream.AutoSetup
import io.github.codemastervy.nvrview.stream.Presets
import io.github.codemastervy.nvrview.ui.ChoiceItem
import io.github.codemastervy.nvrview.ui.ConfirmDialog
import io.github.codemastervy.nvrview.ui.InfoText
import io.github.codemastervy.nvrview.ui.Nav
import io.github.codemastervy.nvrview.ui.NumberItem
import io.github.codemastervy.nvrview.ui.Palette
import io.github.codemastervy.nvrview.ui.Route
import io.github.codemastervy.nvrview.ui.RowItem
import io.github.codemastervy.nvrview.ui.SettingsPage
import io.github.codemastervy.nvrview.ui.TextItem
import io.github.codemastervy.nvrview.ui.ToggleItem
import io.github.codemastervy.nvrview.ui.TvButton
import io.github.codemastervy.nvrview.ui.section
import io.github.codemastervy.nvrview.util.WakeOnLan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@UnstableApi
@Composable
fun NvrListScreen(nav: Nav) {
    val cfg by NvrViewApp.instance.config.config.collectAsState()
    val health by NvrViewApp.instance.streams.health.collectAsState()
    SettingsPage("Recorders (NVRs)", "Each recorder's cameras are added automatically, one per channel.") {
        item { RowItem("+ Add a recorder", "Type its address and login; the app finds the cameras") { nav.go(Route.QuickAdd) } }
        item { RowItem("Add from my phone", "Scan a QR code and type on your phone instead") { nav.go(Route.PhoneSetup) } }
        cfg.nvrs.forEach { n ->
            item(key = n.id) {
                val cams = cfg.cameras.filter { it.nvrId == n.id }
                val online = cams.count { health[it.id]?.online == true }
                RowItem(n.name, "${n.brand.label} · ${n.host.ifBlank { "no address" }} · ${count(n.channels, "channel")}",
                    value = if (cams.isEmpty()) null else "$online/${cams.size} seen online") { nav.go(Route.NvrEdit(n.id)) }
            }
        }
    }
}

@UnstableApi
@Composable
fun NvrEditScreen(nav: Nav, id: String?) {
    val app = NvrViewApp.instance
    val cfg by app.config.config.collectAsState()
    val scope = rememberCoroutineScope()
    val existing = id?.let { cfg.nvr(it) }
    var draft by remember(id) {
        mutableStateOf(existing ?: Presets.defaultFor(Brand.REOLINK).let { p ->
            Nvr(id = Ids.new("nvr"), name = "Recorder", brand = Brand.REOLINK, presetId = p.id,
                mainTemplate = p.main, subTemplate = p.sub, rtspPort = p.rtspPort, onvifPort = p.onvifPort, channels = 4)
        })
    }
    var newPassword by remember(id) { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var testCam by remember { mutableStateOf<Camera?>(null) }
    val preset = Presets.byId(draft.presetId)
    val saved = cfg.nvr(draft.id) != null

    fun save(then: (() -> Unit)? = null) = scope.launch {
        app.config.update { NvrOps.saveNvr(it, draft, newPassword) }
        newPassword = null
        app.streams.restartAll()
        message = "Saved."
        then?.invoke()
    }

    SettingsPage(if (existing == null) "Add recorder" else draft.name, "Use the arrows to move, OK to change a value.") {
        section("Recorder")
        item { TextItem("Name", draft.name) { draft = draft.copy(name = it) } }
        item {
            ChoiceItem("Brand", null, Brand.entries.toList(), draft.brand, { it.label }) { b ->
                val p = Presets.defaultFor(b)
                draft = draft.copy(brand = b, presetId = p.id, mainTemplate = p.main, subTemplate = p.sub, rtspPort = p.rtspPort, onvifPort = p.onvifPort)
            }
        }
        item { TextItem("IP address or host name", draft.host, "For example 192.168.1.20", keyboard = KeyboardType.Uri) { draft = draft.copy(host = it.trim()) } }
        item { TextItem("Username", draft.username) { draft = draft.copy(username = it.trim()) } }
        item {
            TextItem("Password", newPassword ?: "", password = true,
                display = when { newPassword != null -> "•••••• (not saved yet)"; draft.passwordEnc.isNotEmpty() -> "•••••• (saved, encrypted)"; else -> "Not set" }) { newPassword = it }
        }
        item { NumberItem("Channels (cameras)", "One camera is created per channel", draft.channels, 1..64) { draft = draft.copy(channels = it) } }
        section("Stream addresses")
        item {
            val options = Presets.forBrand(draft.brand) + Presets.all.filter { it.brand != draft.brand }
            ChoiceItem("URL preset", preset?.note, options, preset ?: options.first(), { (if (it.brand != draft.brand) it.brand.label + ": " else "") + it.label }) { p ->
                draft = draft.copy(presetId = p.id, mainTemplate = p.main.ifEmpty { draft.mainTemplate }, subTemplate = p.sub.ifEmpty { draft.subTemplate },
                    rtspPort = p.rtspPort, onvifPort = p.onvifPort)
            }
        }
        item { TextItem("Main stream URL template", draft.mainTemplate, "{user} {pass} {ip} {port} {ch} {ch2} {ch0} {stream} {streamnum} {stream0}") { draft = draft.copy(mainTemplate = it.trim()) } }
        item { TextItem("Sub stream URL template", draft.subTemplate) { draft = draft.copy(subTemplate = it.trim()) } }
        item { NumberItem("RTSP port", null, draft.rtspPort, 1..65535) { draft = draft.copy(rtspPort = it) } }
        item { TextItem("RTSP port (type it)", draft.rtspPort.toString(), keyboard = KeyboardType.Number) { v -> v.toIntOrNull()?.let { draft = draft.copy(rtspPort = it) } } }
        item { TextItem("ONVIF port", draft.onvifPort.toString(), "Reolink 8000, Provision usually 80", keyboard = KeyboardType.Number) { v -> v.toIntOrNull()?.let { draft = draft.copy(onvifPort = it) } } }
        section("Wake-on-LAN (optional)")
        item { ToggleItem("Wake the recorder when it doesn't answer", null, draft.wolEnabled) { draft = draft.copy(wolEnabled = it) } }
        if (draft.wolEnabled) item { TextItem("Recorder MAC address", draft.mac, "AA:BB:CC:DD:EE:FF") { draft = draft.copy(mac = it.trim()) } }
        item {
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvButton("Save", { save() }, primary = true)
                TvButton(if (busy) "Working…" else "Find cameras automatically", {
                    if (busy) return@TvButton
                    busy = true; message = "Looking at the recorder…"
                    scope.launch {
                        app.config.update { NvrOps.saveNvr(it, draft, newPassword) }
                        newPassword = null
                        val n = app.config.current.nvr(draft.id)!!
                        val pw = app.streams.password(n)
                        val out = withContext(Dispatchers.IO) { AutoSetup.run(n, pw) { p -> message = p } }
                        if (out.ok) {
                            app.config.update { AutoSetup.apply(it, out, pw) }
                            draft = app.config.current.nvr(draft.id)!!
                            app.streams.restartAll()
                        }
                        message = out.message
                        busy = false
                    }
                })
                if (draft.wolEnabled && draft.mac.isNotBlank()) TvButton("Wake now", {
                    scope.launch { val ok = withContext(Dispatchers.IO) { WakeOnLan.send(draft.mac, draft.host) }; message = if (ok) "Wake-up packet sent." else "Couldn't send (check the MAC address)." }
                })
                if (saved) TvButton("Delete", { confirmDelete = true })
            }
        }
        message?.let { m -> item { InfoText(m, Palette.accent, 18) } }
        if (saved) {
            section("Cameras on this recorder (OK = Test)")
            cfg.cameras.filter { it.nvrId == draft.id }.sortedBy { it.channel }.forEach { c ->
                item(key = c.id) {
                    RowItem(c.name, "Channel ${c.channel}" + (if (c.onvifMainUri != null) " · from ONVIF" else "") + (if (c.hidden) " · hidden" else ""), value = "Test ›") { testCam = c }
                }
            }
        }
    }
    if (confirmDelete) ConfirmDialog("Delete ${draft.name}?", "Its cameras are removed from all layouts.", "Delete", onDismiss = { confirmDelete = false }) {
        confirmDelete = false
        scope.launch { app.config.update { NvrOps.deleteNvr(it, draft.id) }; nav.back() }
    }
    testCam?.let { c -> CameraTestDialog(c, onDismiss = { testCam = null }, onDiagnostics = { testCam = null; nav.go(Route.Diagnostics(c.id)) }) }
}
