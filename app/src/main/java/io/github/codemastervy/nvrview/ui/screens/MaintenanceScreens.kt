package io.github.codemastervy.nvrview.ui.screens

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Text
import io.github.codemastervy.nvrview.BuildConfig
import io.github.codemastervy.nvrview.NvrViewApp
import io.github.codemastervy.nvrview.data.AppLog
import io.github.codemastervy.nvrview.data.LogLine
import io.github.codemastervy.nvrview.model.Settings
import io.github.codemastervy.nvrview.stream.RtspProbe
import io.github.codemastervy.nvrview.support.LogUploader
import io.github.codemastervy.nvrview.support.Schedules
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
import io.github.codemastervy.nvrview.ui.TvDialog
import io.github.codemastervy.nvrview.ui.section
import io.github.codemastervy.nvrview.update.UpdateState
import io.github.codemastervy.nvrview.util.NetInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@UnstableApi
@Composable
fun UpdatesScreen() {
    val app = NvrViewApp.instance
    val cfg by app.config.config.collectAsState()
    val st by app.updater.state.collectAsState()
    val s = cfg.settings
    val scope = rememberCoroutineScope()
    val activity = androidx.activity.compose.LocalActivity.current ?: return
    var msg by remember { mutableStateOf<String?>(null) }
    fun set(f: (Settings) -> Settings) = scope.launch { app.config.update { it.copy(settings = f(it.settings)) } }
    SettingsPage("Updates", "Installed: ${BuildConfig.VERSION_NAME}. Last check: ${app.runtime.lastUpdateResult}") {
        item {
            RowItem("Check for updates now", when (val x = st) {
                UpdateState.Checking -> "Checking…"
                is UpdateState.UpToDate -> "You have the latest version."
                is UpdateState.Available -> "Version ${x.info.tag} is available."
                is UpdateState.Downloading -> "Downloading ${x.info.tag}: ${x.percent}%"
                is UpdateState.Ready -> "Version ${x.info.tag} is ready to install."
                is UpdateState.Failed -> x.message
                else -> null
            }) { scope.launch { app.updater.check() } }
        }
        when (val x = st) {
            is UpdateState.Available -> item { RowItem("Download and install ${x.info.tag}", x.info.notes.take(300)) { scope.launch { (app.updater.download(x.info) as? UpdateState.Ready)?.let { msg = app.updater.install(activity, it) } } } }
            is UpdateState.Ready -> item { RowItem("Install ${x.info.tag} now", "Android asks you to confirm with one press.") { msg = app.updater.install(activity, x) } }
            else -> {}
        }
        msg?.let { item { InfoText(it, Palette.warn, 18) } }
        section("Options")
        item { ToggleItem("Check when the app opens", null, s.checkUpdatesOnLaunch) { v -> set { it.copy(checkUpdatesOnLaunch = v) } } }
        item { ToggleItem("Download updates automatically", "You still press Install; Android always asks.", s.autoUpdate) { v -> set { it.copy(autoUpdate = v) } } }
        item { ToggleItem("Include test versions (pre-releases)", null, s.includePrereleases) { v -> set { it.copy(includePrereleases = v) } } }
        item { TextItem("GitHub owner", s.updateOwner, "Blank = ${BuildConfig.DEFAULT_UPDATE_OWNER}", display = s.updateOwner.ifBlank { BuildConfig.DEFAULT_UPDATE_OWNER }) { v -> set { it.copy(updateOwner = v.trim()) } } }
        item { TextItem("GitHub repository", s.updateRepo, "Blank = ${BuildConfig.DEFAULT_UPDATE_REPO}", display = s.updateRepo.ifBlank { BuildConfig.DEFAULT_UPDATE_REPO }) { v -> set { it.copy(updateRepo = v.trim()) } } }
    }
}

/** Shown once per launch when a newer release exists. */
@UnstableApi
@Composable
fun UpdateDialog(onDismiss: () -> Unit) {
    val app = NvrViewApp.instance
    val st by app.updater.state.collectAsState()
    val scope = rememberCoroutineScope()
    val activity = androidx.activity.compose.LocalActivity.current ?: return
    var msg by remember { mutableStateOf<String?>(null) }
    val info = when (val x = st) { is UpdateState.Available -> x.info; is UpdateState.Ready -> x.info; is UpdateState.Downloading -> x.info; else -> null } ?: return
    TvDialog(onDismiss, width = 760.dp) {
        Text("Update available: ${info.tag}", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("You have ${BuildConfig.VERSION_NAME}.", fontSize = 16.sp, color = Palette.textDim)
        Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
            Text(info.notes.ifBlank { "No release notes." }, fontSize = 17.sp, color = Palette.text)
        }
        (st as? UpdateState.Downloading)?.let { Text("Downloading… ${it.percent}%", fontSize = 18.sp, color = Palette.accent) }
        msg?.let { Text(it, fontSize = 17.sp, color = Palette.warn) }
        val f = remember { FocusRequester() }
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton("Update now", {
                scope.launch {
                    val ready = (st as? UpdateState.Ready) ?: (app.updater.download(info) as? UpdateState.Ready)
                    msg = if (ready != null) app.updater.install(activity, ready) else (app.updater.state.value as? UpdateState.Failed)?.message
                }
            }, primary = true, modifier = Modifier.focusRequester(f))
            TvButton("Later", onDismiss)
        }
        LaunchedEffect(Unit) { runCatching { f.requestFocus() } }
    }
}

@UnstableApi
@Composable
fun BackupsScreen() {
    val app = NvrViewApp.instance
    val list by app.backups.list.collectAsState()
    val cfg by app.config.config.collectAsState()
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<String?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    SettingsPage("Backups", "Saved automatically every 15th time the app opens, before updates and before remote changes. Download or upload them from the phone setup page.") {
        item { RowItem("Save a backup now", null) { app.backups.take("saved by hand", "manual"); msg = "Backup saved." } }
        item { NumberItem("Automatic backups to keep", null, cfg.settings.snapshotLimit, 3..50) { v -> scope.launch { app.config.update { it.copy(settings = it.settings.copy(snapshotLimit = v)) } }; app.backups.limit = v } }
        msg?.let { m -> item { InfoText(m, Palette.accent, 18) } }
        section("Backups (newest first) — OK to restore")
        if (list.isEmpty()) item { InfoText("No backups yet.") }
        list.forEach { m ->
            item(key = m.id) { RowItem(LogLine.fmt(m.time).substring(0, 16), "${m.reason} · app ${m.appVersion}", value = "Restore") { confirm = m.id } }
        }
    }
    confirm?.let { id ->
        ConfirmDialog("Restore this backup?", "Your current setup is saved first, so you can undo this.", "Restore", onDismiss = { confirm = null }) {
            confirm = null
            scope.launch { val ok = app.backups.restore(id); app.streams.restartAll(); msg = if (ok) "Restored." else "That backup couldn't be read." }
        }
    }
}

@UnstableApi
@Composable
fun SupportScreen(nav: Nav) {
    val app = NvrViewApp.instance
    val cfg by app.config.config.collectAsState()
    val health by app.streams.health.collectAsState()
    val errors by AppLog.errors.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val reach = remember { mutableStateMapOf<String, Boolean?>() }
    var sendMsg by remember { mutableStateOf<String?>(null) }
    var resetConfirm by remember { mutableStateOf(false) }
    LaunchedEffect(cfg.nvrs) {
        cfg.nvrs.forEach { n -> reach[n.id] = null; reach[n.id] = withContext(Dispatchers.IO) { RtspProbe.reachable(n.host, n.rtspPort) } }
    }
    SettingsPage("Support", "Read these out to your helper if something isn't working.") {
        item { RowItem("Send logs to my helper", sendMsg ?: "Sends a report (no passwords) so your helper can see what's wrong") {
            sendMsg = "Sending…"
            scope.launch {
                sendMsg = when (val r = LogUploader.send(app)) {
                    is LogUploader.Result.Uploaded -> r.where
                    is LogUploader.Result.Email -> { runCatching { ctx.startActivity(r.intent) }; "Opened the email app." }
                    is LogUploader.Result.Failed -> r.message
                }
            }
        } }
        item { RowItem("Reset to known-good setup", "Downloads the setup file from your helper again and restarts the cameras") { resetConfirm = true } }
        section("This TV")
        item { RowItem("App version", null, "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})") {} }
        item { RowItem("TV's network address", null, NetInfo.localIp(ctx) ?: "not connected") {} }
        item { RowItem("Last update check", null, app.runtime.lastUpdateResult) { nav.go(Route.Updates) } }
        item { RowItem("Remote setup file", null, app.runtime.lastRemoteCheck) {} }
        item { RowItem("Heartbeat", null, if (cfg.settings.heartbeatEnabled) app.runtime.lastHeartbeat else "off") {} }
        section("Recorders")
        cfg.nvrs.forEach { n ->
            item(key = n.id) {
                val r = reach[n.id]
                RowItem(n.name, "${n.host}:${n.rtspPort}", when (r) { true -> "Reachable"; false -> "NOT reachable"; null -> "Checking…" },
                    valueColor = when (r) { true -> Palette.ok; false -> Palette.bad; null -> Palette.textDim }) {}
            }
        }
        section("Cameras")
        cfg.cameras.sortedBy { it.order }.forEach { c ->
            item(key = c.id) {
                val h = health[c.id]
                RowItem(c.name, h?.lastError?.let { "Last error: $it" } ?: "No errors",
                    when (h?.online) { true -> "Online"; false -> "Offline since ${timeOf(h.since)}"; null -> "Not checked" },
                    valueColor = when (h?.online) { true -> Palette.ok; false -> Palette.bad; null -> Palette.textDim }) { nav.go(Route.Diagnostics(c.id)) }
            }
        }
        section("Recent errors (${errors.size})")
        item { RowItem("Clear the error list", null) { AppLog.clearErrors() } }
        errors.reversed().take(40).forEachIndexed { i, e -> item(key = "err$i") { InfoText("${LogLine.fmt(e.time).substring(5, 16)}  ${e.tag}: ${e.msg}", Palette.textDim, 14) } }
    }
    if (resetConfirm) ConfirmDialog("Reset to known-good?", "The setup is downloaded again from your helper's file. A backup is taken first.", "Reset", onDismiss = { resetConfirm = false }) {
        resetConfirm = false
        scope.launch {
            sendMsg = "Resetting: " + app.remote.sync(force = true)
            app.streams.releaseAll()
            (ctx as? Activity)?.recreate()
        }
    }
}

@UnstableApi
@Composable
fun AdminScreen() {
    val app = NvrViewApp.instance
    val cfg by app.config.config.collectAsState()
    val s = cfg.settings
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    fun set(f: (Settings) -> Settings) = scope.launch { app.config.update { it.copy(settings = f(it.settings)) }; Schedules.apply(app) }
    SettingsPage("Remote management", "For the person who looks after this TV. Easier to fill in from the phone setup page.") {
        section("Remote setup file (config.json)")
        item { ToggleItem("Use the remote setup file", "Checked when the app opens and once a day", s.remoteConfigEnabled) { v -> set { it.copy(remoteConfigEnabled = v) } } }
        item { TextItem("Setup file address", s.remoteConfigUrl, "Blank = config.json in the update repository", display = s.remoteConfigUrl.ifBlank { app.remote.url() }) { v -> set { it.copy(remoteConfigUrl = v.trim()) } } }
        item { RowItem("Check the setup file now", status ?: app.runtime.lastRemoteCheck) { scope.launch { status = "Checking…"; status = app.remote.sync(force = false) } } }
        section("Heartbeat and logs")
        item { TextItem("TV name", s.deviceName) { v -> set { it.copy(deviceName = v.trim().ifEmpty { s.deviceName }) } } }
        item { ToggleItem("Heartbeat", "Regularly reports which cameras are online", s.heartbeatEnabled) { v -> set { it.copy(heartbeatEnabled = v) } } }
        item { NumberItem("Heartbeat every", null, s.heartbeatMinutes, 15..1440, 15, { "$it min" }) { v -> set { it.copy(heartbeatMinutes = v) } } }
        item { TextItem("Heartbeat Gist ID", s.heartbeatGistId, "A secret Gist the token can edit") { v -> set { it.copy(heartbeatGistId = v.trim()) } } }
        item { TextItem("Webhook URL (heartbeat + logs)", s.heartbeatUrl) { v -> set { it.copy(heartbeatUrl = v.trim()) } } }
        item { TextItem("Helper's email (fallback for logs)", s.adminEmail) { v -> set { it.copy(adminEmail = v.trim()) } } }
        item { TextItem("GitHub token", "", "For logs/heartbeat Gists or a private repo. Stored encrypted.", password = true,
            display = if (cfg.secretsEnc.containsKey("githubToken")) "•••••• saved" else "Not set") { v ->
            scope.launch { app.config.update { c -> c.copy(secretsEnc = if (v.isBlank()) c.secretsEnc - "githubToken" else c.secretsEnc + ("githubToken" to io.github.codemastervy.nvrview.data.SecretBox.encrypt(v.trim()))) } }
        } }
        item { RowItem("Send a heartbeat now", app.runtime.lastHeartbeat) { scope.launch { status = io.github.codemastervy.nvrview.support.Heartbeat.send(app) } } }
        item { TextItem("Message on the home screen", s.motd, "Shown in a bar at the top. Usually set from config.json.") { v -> set { it.copy(motd = v) } } }
    }
}

@UnstableApi
@Composable
fun OnboardingScreen(nav: Nav) {
    val f = remember { FocusRequester() }
    Column(Modifier.fillMaxWidth().padding(64.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Welcome to Cameras", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Palette.text)
        Text("Let's connect your camera recorder. It takes about two minutes.\nYou'll need the recorder's IP address, username and password.",
            fontSize = 22.sp, color = Palette.textDim)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(top = 24.dp)) {
            TvButton("Set up with my phone (easiest)", { nav.replace(Route.PhoneSetup) }, primary = true, modifier = Modifier.focusRequester(f))
            TvButton("Set up with the remote", { nav.replace(Route.QuickAdd) })
            TvButton("Skip for now", { nav.home() })
        }
        Text("You can change everything later in Settings.", fontSize = 17.sp, color = Palette.textDim, modifier = Modifier.padding(top = 24.dp))
    }
    LaunchedEffect(Unit) { runCatching { f.requestFocus() } }
}
