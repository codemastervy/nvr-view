package io.github.codemastervy.nvrview.data

import io.github.codemastervy.nvrview.model.AppConfig
import io.github.codemastervy.nvrview.model.Camera

/** A thing the home screen can show: all cameras, favourites, a group or a saved preset. */
data class LayoutSource(val key: String, val name: String, val cameras: List<Camera>)

object LayoutOps {
    fun sources(cfg: AppConfig): List<LayoutSource> = buildList {
        val visible = cfg.visibleCameras()
        add(LayoutSource("all", "All cameras", visible))
        add(LayoutSource("favourites", "Favourites", visible.filter { it.favourite }))
        cfg.groups.sortedBy { it.order }.forEach { g -> add(LayoutSource("group:${g.id}", g.name, visible.filter { it.groupId == g.id })) }
        cfg.layouts.forEach { l ->
            val cams = when {
                l.cameraIds.isNotEmpty() -> l.cameraIds.mapNotNull { id -> cfg.camera(id)?.takeIf { cfg.nvr(it.nvrId) != null } }
                l.groupId != null -> visible.filter { it.groupId == l.groupId }
                else -> visible
            }
            add(LayoutSource(l.id, l.name, cams))
        }
    }

    fun resolve(cfg: AppConfig, key: String): LayoutSource =
        sources(cfg).firstOrNull { it.key == key } ?: sources(cfg).first()

    /** Most cameras on one screen (16×16); more than this spills onto further pages. */
    const val MAX_TILES = 256

    /**
     * Fit layout: how many cameras go in each row so [n] cameras fill a [width]×[height] area with no empty squares.
     * Picks the row count whose smallest camera picture (16:9, letterboxed) is largest; ties go to fewer rows.
     * Fuller rows come first. n×n cameras give n rows of n.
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

}
