package io.github.codemastervy.nvrview.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.util.UnstableApi
import io.github.codemastervy.nvrview.NvrViewApp
import io.github.codemastervy.nvrview.data.AppLog
import io.github.codemastervy.nvrview.data.Mask
import io.github.codemastervy.nvrview.model.StreamKind
import io.github.codemastervy.nvrview.stream.RtspProbe
import io.github.codemastervy.nvrview.ui.InfoText
import io.github.codemastervy.nvrview.ui.Nav
import io.github.codemastervy.nvrview.ui.Palette
import io.github.codemastervy.nvrview.ui.RowItem
import io.github.codemastervy.nvrview.ui.SettingsPage
import io.github.codemastervy.nvrview.ui.section
import io.github.codemastervy.nvrview.support.Diagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@UnstableApi
@Composable
fun DiagnosticsScreen(nav: Nav, cameraId: String?) {
    val app = NvrViewApp.instance
    val cfg by app.config.config.collectAsState()
    val health by app.streams.health.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val probes = remember { mutableStateMapOf<String, RtspProbe.Result>() }
    var copied by remember { mutableStateOf<String?>(null) }
    val cams = cfg.cameras.sortedBy { it.order }.filter { cameraId == null || it.id == cameraId }

    suspend fun probe(id: String, kind: StreamKind) {
        val cam = cfg.camera(id) ?: return
        val url = app.streams.urlFor(cfg, cam, kind) ?: return
        probes["$id/$kind"] = withContext(Dispatchers.IO) { val nvr = cfg.nvr(cam.nvrId)!!; app.streams.logins.check(nvr.id, nvr.passwordEnc) { RtspProbe.describe(url) } }
    }
    LaunchedEffect(cameraId) { if (cameraId != null) { probe(cameraId, StreamKind.MAIN); probe(cameraId, StreamKind.SUB) } }

    SettingsPage("Diagnostics", "For setting up a new recorder. Passwords are always hidden.") {
        item {
            RowItem("Copy full log", "Copies the log (passwords hidden). It's also on the phone setup page.", value = copied) {
                val text = Diagnostics.report(app)
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("NVR View log", text))
                copied = "Copied"
            }
        }
        item { RowItem("Check every camera now", "Tries main and sub stream of each camera below") { scope.launch { cams.forEach { probe(it.id, StreamKind.SUB); probe(it.id, StreamKind.MAIN) } } } }
        cams.forEach { cam ->
            val nvr = cfg.nvr(cam.nvrId)
            section(cam.name + (nvr?.let { " — ${it.name}, channel ${cam.channel}" } ?: ""), key = cam.id)
            for (kind in StreamKind.entries) {
                item(key = "${cam.id}/$kind") {
                    val url = app.streams.urlFor(cfg, cam, kind)
                    val p = probes["${cam.id}/$kind"]
                    val live = app.streams.allEntries().firstOrNull { it.cameraId == cam.id && it.kind == kind }?.status?.collectAsState()?.value
                    RowItem(
                        "${kind.name.lowercase()} stream: " + (p?.let { if (it.ok) "OK" else "FAILED" } ?: "not checked"),
                        buildString {
                            append(Mask.text(url ?: "(no URL)"))
                            p?.let { append("\nRTSP: ${if (it.status > 0) it.status.toString() + " · " else ""}${it.message}${it.codec?.let { c -> " · codec $c" } ?: ""}") }
                            live?.let { append("\nPlayer: ${it.state}, ${it.width}x${it.height} ${it.codec ?: ""} ${it.transport}${it.technical?.let { t -> " · $t" } ?: ""}") }
                        },
                        value = "Check",
                        valueColor = when (p?.ok) { true -> Palette.ok; false -> Palette.bad; null -> Palette.textDim },
                    ) { scope.launch { probe(cam.id, kind) } }
                }
            }
            item(key = "${cam.id}/h") {
                val h = health[cam.id]
                InfoText("Transport: ${cam.transport} (forced RTP over TCP = ${cam.transport.name == "TCP"}) · " +
                    "Last error: ${h?.lastError ?: "none"}${h?.lastTechnical?.let { "\n$it" } ?: ""}" +
                    (h?.resolution?.let { " · $it" } ?: "") + (h?.codec?.let { " · $it" } ?: ""))
            }
        }
        section("Recent log")
        AppLog.snapshot().takeLast(60).reversed().forEachIndexed { i, l ->
            item(key = "log$i") { InfoText(l.toString(), if (l.level == 'E') Palette.bad else Palette.textDim, 13) }
        }
    }
}
