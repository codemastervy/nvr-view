package io.github.codemastervy.nvrview.backup

import io.github.codemastervy.nvrview.BuildConfig
import io.github.codemastervy.nvrview.data.AppJson
import io.github.codemastervy.nvrview.data.AppLog
import io.github.codemastervy.nvrview.data.ConfigStore
import io.github.codemastervy.nvrview.model.AppConfig
import io.github.codemastervy.nvrview.util.Safe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
data class SnapshotMeta(
    val id: String,
    val time: Long,
    val reason: String,
    /** auto | manual | before-update | before-remote | before-restore | before-import */
    val kind: String,
    val appVersion: String = BuildConfig.VERSION_NAME,
)

@Serializable
data class Snapshot(val meta: SnapshotMeta, val config: AppConfig)

/**
 * Rolling history of the whole setup. Passwords stay Keystore-encrypted inside snapshots, so a
 * snapshot restores fully on this TV; on another device the passwords just need re-entering.
 */
class Backups(private val dir: File, private val store: ConfigStore) {
    private val _list = MutableStateFlow<List<SnapshotMeta>>(emptyList())
    val list: StateFlow<List<SnapshotMeta>> = _list

    init { dir.mkdirs(); refresh() }

    private fun file(id: String): File {
        require(Safe.id(id)) { "Unknown backup" }
        return File(dir, "$id.json")
    }

    private fun refresh() {
        _list.value = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            .mapNotNull { f -> runCatching { AppJson.decodeFromString(Snapshot.serializer(), f.readText()).meta }.getOrNull()?.takeIf { f.name == "${it.id}.json" } }
            .sortedByDescending { it.time }
    }

    var limit: Int = 10
        set(v) { field = v.coerceAtLeast(1) }

    @Synchronized
    fun take(reason: String, kind: String, cfg: AppConfig = store.current): SnapshotMeta {
        val now = System.currentTimeMillis()
        var id = "snap-$now"
        while (file(id).exists()) id += "x"
        val meta = SnapshotMeta(id, now, reason, kind)
        Safe.writeAtomically(file(id), AppJson.encodeToString(Snapshot.serializer(), Snapshot(meta, cfg)))
        AppLog.i("Backup", "Snapshot: $reason")
        prune()
        refresh()
        return meta
    }

    /** Keeps the newest [limit] automatic snapshots and the newest [limit] manual ones. */
    @Synchronized
    fun prune() {
        refresh()
        val (manual, auto) = _list.value.partition { it.kind == "manual" }
        (auto.drop(limit) + manual.drop(limit)).forEach { file(it.id).delete() }
    }

    fun load(id: String): Snapshot? = runCatching { AppJson.decodeFromString(Snapshot.serializer(), file(id).readText()) }.getOrNull()

    /** Restores a snapshot after saving the current state, so the restore can be undone. */
    suspend fun restore(id: String): Boolean {
        val snap = load(id) ?: return false
        take("before restore (to ${io.github.codemastervy.nvrview.data.LogLine.fmt(snap.meta.time)})", "before-restore")
        store.replace(snap.config)
        AppLog.i("Backup", "Restored ${snap.meta.reason} from ${io.github.codemastervy.nvrview.data.LogLine.fmt(snap.meta.time)}")
        return true
    }

    fun export(id: String): String? = load(id)?.let { AppJson.encodeToString(Snapshot.serializer(), it) }

    /** Imports a snapshot JSON (or a bare config JSON) into the list. Doesn't apply it. */
    fun import(json: String): SnapshotMeta {
        val cfg = runCatching { AppJson.decodeFromString(Snapshot.serializer(), json).config }
            .getOrElse { AppJson.decodeFromString(AppConfig.serializer(), json) }
        // An empty object also reads as a setup; restoring it would wipe everything.
        require(cfg.nvrs.isNotEmpty() || cfg.cameras.isNotEmpty()) { "That file isn't a backup from this app." }
        return take("imported", "manual", cfg.cleaned().requireSafeIds())
    }

    fun delete(id: String) { file(id).delete(); refresh() }

    companion object {
        /** The newest readable backup with a recorder in it, for when the saved setup is damaged. */
        fun newestConfig(dir: File): AppConfig? = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            .mapNotNull { f -> runCatching { AppJson.decodeFromString(Snapshot.serializer(), f.readText()) }.getOrNull() }
            .filter { it.config.nvrs.isNotEmpty() }.maxByOrNull { it.meta.time }?.config
    }
}
