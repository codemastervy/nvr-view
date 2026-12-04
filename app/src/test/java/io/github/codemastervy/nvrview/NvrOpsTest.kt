package io.github.codemastervy.nvrview

import io.github.codemastervy.nvrview.data.LayoutOps
import io.github.codemastervy.nvrview.data.NvrOps
import io.github.codemastervy.nvrview.model.AppConfig
import io.github.codemastervy.nvrview.model.LayoutPreset
import io.github.codemastervy.nvrview.model.Nvr
import org.junit.Assert.assertEquals
import org.junit.Test

class NvrOpsTest {
    @Test fun channelsCreateAndRemoveCameras() {
        var cfg = NvrOps.syncCameras(AppConfig(nvrs = listOf(Nvr("a", "Reo", channels = 4))), Nvr("a", "Reo", channels = 4))
        assertEquals(4, cfg.cameras.size)
        val renamed = cfg.cameras.first { it.channel == 2 }.copy(name = "Driveway")
        cfg = NvrOps.updateCamera(cfg, renamed)
        cfg = cfg.copy(layouts = listOf(LayoutPreset("l", "L", cfg.cameras.map { it.id })))
        cfg = NvrOps.syncCameras(cfg.copy(nvrs = listOf(Nvr("a", "Reo", channels = 2))), Nvr("a", "Reo", channels = 2))
        assertEquals(2, cfg.cameras.size)
        assertEquals("Driveway", cfg.cameras.first { it.channel == 2 }.name)
        assertEquals(2, cfg.layouts[0].cameraIds.size)
        cfg = NvrOps.deleteNvr(cfg, "a")
        assertEquals(0, cfg.cameras.size)
        assertEquals(0, cfg.layouts[0].cameraIds.size)
    }

    @Test fun moveReorders() {
        var cfg = NvrOps.syncCameras(AppConfig(nvrs = listOf(Nvr("a", "R", channels = 3))), Nvr("a", "R", channels = 3))
        val third = cfg.cameras.first { it.channel == 3 }.id
        cfg = NvrOps.move(cfg, third, -1)
        assertEquals(listOf(1, 3, 2), cfg.visibleCameras().map { it.channel })
    }

    @Test fun layoutSources() {
        val cfg = NvrOps.syncCameras(AppConfig(nvrs = listOf(Nvr("a", "R", channels = 3))), Nvr("a", "R", channels = 3))
        assertEquals(3, LayoutOps.resolve(cfg, "all").cameras.size)
        assertEquals("all", LayoutOps.resolve(cfg, "missing").key)
        assertEquals(listOf(2, 1), LayoutOps.fitRows(3, 1920f, 1080f))
    }
}
