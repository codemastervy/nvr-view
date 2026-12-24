package io.github.codemastervy.nvrview.ui

import androidx.compose.runtime.mutableStateListOf

sealed interface Route {
    data object Home : Route
    data class Fullscreen(val cameraId: String, val ids: List<String>) : Route
    data object Settings : Route
    data object NvrList : Route
    data class NvrEdit(val id: String?) : Route
    data object QuickAdd : Route
    data object Cameras : Route
    data class CameraEdit(val id: String) : Route
    data object Groups : Route
    data object Layouts : Route
    data class LayoutEdit(val id: String?) : Route
    data object Display : Route
    data object Updates : Route
    data object Backups : Route
    data object Support : Route
    data class Diagnostics(val cameraId: String?) : Route
    data object PhoneSetup : Route
    data object Onboarding : Route
    data object Admin : Route
    data object CameraMenu : Route
    data object Help : Route
    data object Outages : Route
}

class Nav(start: Route = Route.Home) {
    val stack = mutableStateListOf(start)
    val top: Route get() = stack.last()
    fun go(r: Route) { stack.add(r) }
    fun replace(r: Route) { stack[stack.lastIndex] = r }
    fun back(): Boolean = if (stack.size > 1) { stack.removeAt(stack.lastIndex); true } else false
    fun home() { stack.clear(); stack.add(Route.Home) }
}
