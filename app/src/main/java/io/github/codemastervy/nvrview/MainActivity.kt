package io.github.codemastervy.nvrview

import androidx.compose.runtime.remember
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import io.github.codemastervy.nvrview.data.AppLog
import io.github.codemastervy.nvrview.player.HealthMonitor
import io.github.codemastervy.nvrview.ui.Nav
import io.github.codemastervy.nvrview.ui.NvrTheme
import io.github.codemastervy.nvrview.ui.Palette
import io.github.codemastervy.nvrview.ui.Route
import io.github.codemastervy.nvrview.ui.screens.AdminScreen
import io.github.codemastervy.nvrview.ui.screens.CameraMenuScreen
import io.github.codemastervy.nvrview.ui.screens.HelpScreen
import io.github.codemastervy.nvrview.ui.screens.QuickAddScreen
import io.github.codemastervy.nvrview.ui.screens.BackupsScreen
import io.github.codemastervy.nvrview.ui.screens.CameraEditScreen
import io.github.codemastervy.nvrview.ui.screens.CamerasScreen
import io.github.codemastervy.nvrview.ui.screens.DiagnosticsScreen
import io.github.codemastervy.nvrview.ui.screens.DisplayScreen
import io.github.codemastervy.nvrview.ui.screens.FullscreenScreen
import io.github.codemastervy.nvrview.ui.screens.GroupsScreen
import io.github.codemastervy.nvrview.ui.screens.HomeScreen
import io.github.codemastervy.nvrview.ui.screens.HomeSession
import io.github.codemastervy.nvrview.ui.screens.LayoutEditScreen
import io.github.codemastervy.nvrview.ui.screens.LayoutsScreen
import io.github.codemastervy.nvrview.ui.screens.NvrEditScreen
import io.github.codemastervy.nvrview.ui.screens.NvrListScreen
import io.github.codemastervy.nvrview.ui.screens.OnboardingScreen
import io.github.codemastervy.nvrview.ui.screens.PhoneSetupScreen
import io.github.codemastervy.nvrview.ui.screens.SettingsScreen
import io.github.codemastervy.nvrview.ui.screens.SupportScreen
import io.github.codemastervy.nvrview.ui.screens.UpdateDialog
import io.github.codemastervy.nvrview.ui.screens.UpdatesScreen
import io.github.codemastervy.nvrview.update.UpdateState
import io.github.codemastervy.nvrview.update.Updater
import kotlinx.coroutines.launch

private const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

@UnstableApi
class MainActivity : ComponentActivity() {
    private val app get() = application as NvrViewApp
    private lateinit var health: HealthMonitor
    private val nav = Nav()
    private val session = HomeSession()
    private var showUpdate by mutableStateOf(false)
    private var localNetworkDenied by mutableStateOf(false)

    private fun needsLocalNetworkPermission() = android.os.Build.VERSION.SDK_INT >= 37 &&
        checkSelfPermission(LOCAL_NETWORK) != android.content.pm.PackageManager.PERMISSION_GRANTED

    override fun onResume() {
        super.onResume()
        if (localNetworkDenied && !needsLocalNetworkPermission()) { localNetworkDenied = false; app.streams.restartAll() }
    }

    private val askLocalNetwork = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
        localNetworkDenied = !granted
        if (granted) app.streams.restartAll() else AppLog.w("App", "Local network permission refused")
    }

    private fun openAppSettings() = runCatching {
        startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName")))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        health = HealthMonitor(app)
        if (needsLocalNetworkPermission()) askLocalNetwork.launch(LOCAL_NETWORK)
        if (savedInstanceState == null) onFreshOpen()
        setContent { NvrTheme { Root() } }
    }

    private fun onFreshOpen() {
        val rt = app.runtime
        rt.openCount = rt.openCount + 1
        if (rt.openCount % 15 == 0) runCatching { app.backups.take("auto, ${rt.openCount} opens", "auto") }.onFailure { AppLog.e("Backup", "Couldn't save a backup", it) }
        if (intent?.getBooleanExtra("recovered", false) == true) AppLog.w("App", "Reopened after a crash")
        if (app.config.current.nvrs.isEmpty() && app.config.current.cameras.isEmpty()) nav.go(Route.Onboarding)
        lifecycleScope.launch {
            app.remote.sync()
            val s = app.config.current.settings
            if (s.checkUpdatesOnLaunch || Updater.shouldCheckNow(app, rt.lastUpdateCheck)) {
                val st = app.updater.check()
                if (st is UpdateState.Available && s.autoUpdate) app.updater.download(st.info)
                val now = app.updater.state.value
                if (now is UpdateState.Available || now is UpdateState.Ready) showUpdate = true
            }
        }
    }

    override fun onStart() {
        super.onStart()
        health.start(lifecycleScope)
    }

    override fun onStop() {
        super.onStop()
        health.stop()
    }

    @Composable
    private fun NightDim(s: io.github.codemastervy.nvrview.model.Settings) {
        if (s.nightDim <= 0) return
        fun hour() = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        var hour by remember { mutableStateOf(hour()) }
        androidx.compose.runtime.LaunchedEffect(Unit) { while (true) { hour = hour(); kotlinx.coroutines.delay(30_000) } }
        // No click or focus handling, so the remote and touch go straight through.
        if (s.isNight(hour)) Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = s.nightDim / 100f)))
    }

    @Composable
    private fun Root() {
        BackHandler { if (!nav.back()) finish() }
        val cfg by app.config.config.collectAsState()
        Box(Modifier.fillMaxSize().background(Palette.bg)) {
            when (val r = nav.top) {
                Route.Home -> HomeScreen(nav, session)
                is Route.Fullscreen -> FullscreenScreen(nav, r.cameraId, r.ids, session)
                Route.Settings -> SettingsScreen(nav)
                Route.CameraMenu -> CameraMenuScreen(nav)
                Route.Help -> HelpScreen(nav)
                Route.Outages -> io.github.codemastervy.nvrview.ui.screens.OutagesScreen()
                Route.NvrList -> NvrListScreen(nav)
                is Route.NvrEdit -> NvrEditScreen(nav, r.id)
                Route.QuickAdd -> QuickAddScreen(nav)
                Route.Cameras -> CamerasScreen(nav)
                is Route.CameraEdit -> CameraEditScreen(nav, r.id)
                Route.Groups -> GroupsScreen()
                Route.Layouts -> LayoutsScreen(nav)
                is Route.LayoutEdit -> LayoutEditScreen(nav, r.id)
                Route.Display -> DisplayScreen()
                Route.Updates -> UpdatesScreen()
                Route.Backups -> BackupsScreen()
                Route.Support -> SupportScreen(nav)
                is Route.Diagnostics -> DiagnosticsScreen(nav, r.cameraId)
                Route.PhoneSetup -> PhoneSetupScreen(onDone = { if (!nav.back()) nav.home(); if (nav.top == Route.Onboarding) nav.home() })
                Route.Onboarding -> OnboardingScreen(nav)
                Route.Admin -> AdminScreen()
            }
            // Only over the pictures: menus stay readable at night.
            if (nav.top == Route.Home || nav.top is Route.Fullscreen) NightDim(cfg.settings)
            if (localNetworkDenied) io.github.codemastervy.nvrview.ui.ConfirmDialog(
                "Cameras needs permission",
                "To show your cameras, allow \"access local network devices\" for Cameras. Without it the TV can't reach the recorder.",
                confirm = "Open settings", dismiss = "Not now",
                onDismiss = { localNetworkDenied = false },
            ) { openAppSettings() }
            if (showUpdate && nav.top == Route.Home && cfg.nvrs.isNotEmpty()) UpdateDialog(onDismiss = { showUpdate = false })
        }
    }
}
