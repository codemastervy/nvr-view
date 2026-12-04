package io.github.codemastervy.nvrview.data

import io.github.codemastervy.nvrview.model.AppConfig
import io.github.codemastervy.nvrview.model.Camera

/** A thing the home screen can show: all cameras, favourites, a group or a saved preset. */
data class LayoutSource(val key: String, val name: String, val grid: Int?, val cameras: List<Camera>)

object LayoutOps {
    fun sources(cfg: AppConfig): List<LayoutSource> = buildList {
        val visible = cfg.visibleCameras()
        add(LayoutSource("all", "All cameras", null, visible))
        add(LayoutSource("favourites", "Favourites", null, visible.filter { it.favourite }))
        cfg.groups.sortedBy { it.order }.forEach { g -> add(LayoutSource("group:${g.id}", g.name, null, visible.filter { it.groupId == g.id })) }
        cfg.layouts.forEach { l ->
            val cams = when {
                l.cameraIds.isNotEmpty() -> l.cameraIds.mapNotNull { id -> cfg.camera(id)?.takeIf { cfg.nvr(it.nvrId) != null } }
                l.groupId != null -> visible.filter { it.groupId == l.groupId }
                else -> visible
            }
            add(LayoutSource(l.id, l.name, l.grid, cams))
        }
    }

    fun resolve(cfg: AppConfig, key: String): LayoutSource =
        sources(cfg).firstOrNull { it.key == key } ?: sources(cfg).first()

    fun gridLabel(n: Int) = if (n == 1) "Single" else "${n}×$n"

    /** Smallest grid that fits [count] cameras, capped at [max]. */
    fun autoGrid(count: Int, max: Int = 4): Int = when {
        count <= 1 -> 1
        count <= 4 -> 2
        count <= 9 -> 3
        else -> 4
    }.coerceAtMost(max)
}
