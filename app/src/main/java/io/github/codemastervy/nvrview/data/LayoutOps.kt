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

    /** Grid sizes offered everywhere (n×n). Above the TV's decoder limit the grid shows still pictures that refresh in turn. */
    val gridSizes = listOf(1, 2, 3, 4, 6, 8, 12, 16)
    const val MAX_GRID = 16

    /**
     * Fit layout: how many cameras go in each row so [n] cameras fill a [width]×[height] area with no empty squares.
     * Picks the row count whose smallest camera picture (16:9, letterboxed) is largest; ties go to fewer rows.
     * Fuller rows come first. A full n×n page gives n rows of n, the same as the normal grid.
     */
    fun fitRows(n: Int, width: Float, height: Float, aspect: Float = 16f / 9f): List<Int> {
        if (n <= 0) return emptyList()
        var best = listOf(n)
        var bestScore = -1f
        for (rows in 1..n) {
            val base = n / rows
            val extra = n % rows
            val counts = List(rows) { if (it < extra) base + 1 else base }
            val h = height / rows
            val smallest = counts.minOf { k ->
                val w = width / k
                val vw = minOf(w, h * aspect)
                vw * (vw / aspect)
            }
            if (smallest > bestScore * 1.0001f) { bestScore = smallest; best = counts }
        }
        return best
    }

    fun gridLabel(n: Int) = if (n == 1) "Single" else "${n}×$n"

    /** Smallest offered grid that fits [count] cameras, capped at [max]. */
    fun autoGrid(count: Int, max: Int = MAX_GRID): Int =
        (gridSizes.firstOrNull { it * it >= count } ?: MAX_GRID).coerceAtMost(max)
}
