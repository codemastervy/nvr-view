package io.github.codemastervy.nvrview.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import io.github.codemastervy.nvrview.NvrViewApp
import io.github.codemastervy.nvrview.model.Ids
import io.github.codemastervy.nvrview.model.Nvr
import io.github.codemastervy.nvrview.stream.AutoSetup
import io.github.codemastervy.nvrview.ui.InfoText
import io.github.codemastervy.nvrview.ui.Nav
import io.github.codemastervy.nvrview.ui.Palette
import io.github.codemastervy.nvrview.ui.Route
import io.github.codemastervy.nvrview.ui.RowItem
import io.github.codemastervy.nvrview.ui.SettingsPage
import io.github.codemastervy.nvrview.ui.TextItem
import io.github.codemastervy.nvrview.ui.TvButton
import io.github.codemastervy.nvrview.ui.section
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The easy way in: address, username, password, Add. Everything else is worked out by [AutoSetup]. */
@UnstableApi
@Composable
fun QuickAddScreen(nav: Nav) {
    val app = NvrViewApp.instance
    val cfg by app.config.config.collectAsState()
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("admin") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var added by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<List<AutoSetup.Found>?>(null) }
    val addFocus = remember { FocusRequester() }
    val firstFound = remember { FocusRequester() }
    var focusAdd by remember { mutableStateOf(0) }
    val doneFocus = remember { FocusRequester() }
    LaunchedEffect(added) { if (added != null) { kotlinx.coroutines.delay(150); runCatching { doneFocus.requestFocus() } } }

    LaunchedEffect(Unit) {
        found = withContext(Dispatchers.IO) { AutoSetup.scan() }
        // Start on the first recorder found, so OK picks it.
        if (host.isEmpty() && !found.isNullOrEmpty()) { kotlinx.coroutines.delay(100); runCatching { firstFound.requestFocus() } }
    }
    // After the password is typed, go straight to Add.
    LaunchedEffect(focusAdd) { if (focusAdd > 0) { kotlinx.coroutines.delay(150); runCatching { addFocus.requestFocus() } } }

    fun add() {
        if (busy) return
        busy = true; failed = false; added = null
        scope.launch {
            val base = Nvr(id = Ids.new("nvr"), name = "", host = host, username = user)
            val out = withContext(Dispatchers.IO) { AutoSetup.run(base, password) { p -> message = p } }
            if (out.ok) {
                app.config.update { AutoSetup.apply(it, out, password) }
                app.streams.restartAll()
                added = out.nvr?.name
                host = ""; password = ""
            }
            failed = !out.ok
            message = out.message
            busy = false
        }
    }

    val known = cfg.nvrs.map { it.host }.toSet()
    SettingsPage("Add a recorder", "Type the recorder's address and login. The app works out the brand, the cameras and their names.") {
        if (added != null) {
            item { InfoText(message ?: "", Palette.ok, 20) }
            item {
                Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvButton("Show the cameras", { nav.home() }, primary = true, modifier = Modifier.focusRequester(doneFocus))
                    TvButton("Add another recorder", { added = null; message = null; focusAdd = 0 })
                }
            }
            return@SettingsPage
        }
        section("Recorders on this network")
        when {
            found == null -> item { InfoText("Looking…") }
            found!!.isEmpty() -> item { InfoText("None found automatically. Type the address below (the recorder's own screen shows it under Network).") }
            else -> found!!.forEachIndexed { i, f ->
                item(key = f.ip) {
                    RowItem(f.ip, f.hint + if (f.ip in known) " · already added" else "", value = if (host == f.ip) "Selected" else "Use ›",
                        modifier = if (i == 0) Modifier.focusRequester(firstFound) else Modifier) { host = f.ip }
                }
            }
        }
        section("Login")
        item { TextItem("IP address", host, "For example 192.168.1.20", keyboard = KeyboardType.Uri) { host = it.trim() } }
        item { TextItem("Username", user, "Usually admin") { user = it.trim() } }
        item { TextItem("Password", password, password = true, display = if (password.isEmpty()) "Not set" else "••••••") { password = it; focusAdd++ } }
        item {
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvButton(if (busy) "Working…" else "Add", { add() }, primary = true, enabled = !busy && host.isNotBlank(), modifier = Modifier.focusRequester(addFocus))
            }
        }
        message?.let { m -> item { InfoText(m, if (failed) Palette.bad else Palette.accent, 18) } }
        section("Other ways")
        item { RowItem("Do it from my phone", "Scan a QR code and type on your phone") { nav.go(Route.PhoneSetup) } }
        item { RowItem("Advanced setup", "Pick the brand and stream addresses yourself") { nav.go(Route.NvrEdit(null)) } }
    }
}
