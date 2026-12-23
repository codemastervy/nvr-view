package io.github.codemastervy.nvrview.data

import io.github.codemastervy.nvrview.model.AppConfig
import io.github.codemastervy.nvrview.model.Camera
import io.github.codemastervy.nvrview.model.Ids
import io.github.codemastervy.nvrview.model.Nvr

/** Pure config edits used by the TV screens, the phone setup page and remote config. */
object NvrOps {
    /** Saves an NVR; [newPassword] null = keep the stored one. Creates/removes channel cameras. */
    fun saveNvr(cfg: AppConfig, nvr: Nvr, newPassword: String?): AppConfig {
        val enc = when {
            newPassword == null -> cfg.nvr(nvr.id)?.passwordEnc ?: nvr.passwordEnc
            else -> SecretBox.encrypt(newPassword)
        }
        val saved = nvr.copy(host = nvr.host.trim(), passwordEnc = enc, channels = nvr.channels.coerceIn(1, 128))
        val nvrs = if (cfg.nvr(nvr.id) != null) cfg.nvrs.map { if (it.id == nvr.id) saved else it } else cfg.nvrs + saved
        return syncCameras(cfg.copy(nvrs = nvrs), saved)
    }

    /** One camera per channel; keeps names/settings of existing ones, drops channels past the count. */
    fun syncCameras(cfg: AppConfig, nvr: Nvr): AppConfig {
        val mine = cfg.cameras.filter { it.nvrId == nvr.id }
        val others = cfg.cameras.filter { it.nvrId != nvr.id }
        var nextOrder = (cfg.cameras.maxOfOrNull { it.order } ?: -1) + 1
        val kept = mine.filter { it.channel in 1..nvr.channels }
        val added = (1..nvr.channels).filter { ch -> kept.none { it.channel == ch } }.map { ch ->
            Camera(
                id = Ids.new("cam"),
                nvrId = nvr.id,
                channel = ch,
                name = if (nvr.channels == 1) nvr.name else "${nvr.name} ${ch}",
                order = nextOrder++,
            )
        }
        val removedIds = mine.filter { it.channel !in 1..nvr.channels }.map { it.id }.toSet()
        return cfg.copy(
            cameras = others + kept + added,
            layouts = cfg.layouts.map { l -> l.copy(cameraIds = l.cameraIds.filterNot { it in removedIds }) },
        )
    }

    fun deleteNvr(cfg: AppConfig, id: String): AppConfig {
        val gone = cfg.cameras.filter { it.nvrId == id }.map { it.id }.toSet()
        return cfg.copy(
            nvrs = cfg.nvrs.filterNot { it.id == id },
            cameras = cfg.cameras.filterNot { it.nvrId == id },
            layouts = cfg.layouts.map { l -> l.copy(cameraIds = l.cameraIds.filterNot { it in gone }) },
        )
    }

    fun updateCamera(cfg: AppConfig, cam: Camera): AppConfig =
        cfg.copy(cameras = cfg.cameras.map { if (it.id == cam.id) cam else it })

    /** Moves a camera up/down in the global order. */
    fun move(cfg: AppConfig, id: String, delta: Int): AppConfig {
        val list = cfg.cameras.sortedBy { it.order }.toMutableList()
        val i = list.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j !in list.indices) return cfg
        val tmp = list[i]; list[i] = list[j]; list[j] = tmp
        return cfg.copy(cameras = list.mapIndexed { idx, c -> c.copy(order = idx) })
    }
}
