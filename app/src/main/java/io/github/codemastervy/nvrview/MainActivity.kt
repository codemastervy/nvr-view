package io.github.codemastervy.nvrview

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import io.github.codemastervy.nvrview.player.HealthMonitor
import io.github.codemastervy.nvrview.ui.Nav
import io.github.codemastervy.nvrview.ui.NvrTheme
import io.github.codemastervy.nvrview.ui.Palette
import io.github.codemastervy.nvrview.ui.Route
import io.github.codemastervy.nvrview.ui.SettingsPage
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
import io.github.codemastervy.nvrview.ui.screens.SettingsScreen

@UnstableApi
class MainActivity : ComponentActivity() {
    private val app get() = application as NvrViewApp
    private lateinit var health: HealthMonitor
    val nav = Nav()
    private val session = HomeSession()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        health = HealthMonitor(app)
        setContent { NvrTheme { Root() } }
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
    private fun Root() {
        BackHandler { if (!nav.back()) finish() }
        Box(Modifier.fillMaxSize().background(Palette.bg)) {
            when (val r = nav.top) {
                Route.Home -> HomeScreen(nav, session)
                is Route.Fullscreen -> FullscreenScreen(nav, r.cameraId, r.ids, session)
                Route.Settings -> SettingsScreen(nav)
                Route.NvrList -> NvrListScreen(nav)
                is Route.NvrEdit -> NvrEditScreen(nav, r.id)
                Route.Cameras -> CamerasScreen(nav)
                is Route.CameraEdit -> CameraEditScreen(nav, r.id)
                Route.Groups -> GroupsScreen()
                Route.Layouts -> LayoutsScreen(nav)
                is Route.LayoutEdit -> LayoutEditScreen(nav, r.id)
                Route.Display -> DisplayScreen()
                is Route.Diagnostics -> DiagnosticsScreen(nav, r.cameraId)
                else -> SettingsPage("Coming soon") {}
            }
        }
    }
}
