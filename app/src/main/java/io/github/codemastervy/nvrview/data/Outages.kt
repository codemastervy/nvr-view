package io.github.codemastervy.nvrview.data

import io.github.codemastervy.nvrview.util.Safe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/** One time a camera dropped out. [end] 0 = still offline. */
@Serializable
data class Outage(val cameraId: String, val name: String, val start: Long, val end: Long = 0, val reason: String = "")

/**
 * Remembers when cameras dropped out and came back, so "it keeps going off at night" can be checked.
 * Blips shorter than [minMs] are left out. Only covers the time the app was open.
 */
class Outages(private val file: File?, private val minMs: Long = 60_000, private val max: Int = 100) {
    private val _list = MutableStateFlow(load())
    /** Newest first. */
    val list: StateFlow<List<Outage>> = _list
    private val pending = HashMap<String, Outage>()

    // Anything still open when the app closed: how long it lasted isn't known, so it isn't counted.
    private fun load(): List<Outage> = runCatching {
        AppJson.decodeFromString(ListSerializer(Outage.serializer()), file!!.readText()).filter { it.end > 0 }
    }.getOrDefault(emptyList())

    @Synchronized
    fun offline(cameraId: String, name: String, reason: String, now: Long) {
        val open = pending[cameraId]
        if (open == null) { pending[cameraId] = Outage(cameraId, name, now, 0, reason); return }
        if (now - open.start >= minMs && _list.value.none { it.cameraId == cameraId && it.start == open.start }) {
            _list.value = (listOf(open) + _list.value).take(max)
            save()
        }
    }

    @Synchronized
    fun online(cameraId: String, now: Long) {
        val open = pending.remove(cameraId) ?: return
        if (now - open.start < minMs) return
        val done = open.copy(end = now)
        _list.value = (listOf(done) + _list.value.filterNot { it.cameraId == cameraId && it.start == open.start }).sortedByDescending { it.start }.take(max)
        save()
    }

    @Synchronized fun clear() { _list.value = emptyList(); file?.delete() }

    private fun save() { file?.let { f -> runCatching { Safe.writeAtomically(f, AppJson.encodeToString(ListSerializer(Outage.serializer()), _list.value)) } } }

    companion object {
        fun length(ms: Long): String {
            val m = (ms / 60_000).coerceAtLeast(1)
            return when {
                m < 60 -> "$m min"
                m < 48 * 60 -> "${m / 60} h" + if (m % 60 > 0) " ${m % 60} min" else ""
                else -> "${m / (24 * 60)} days"
            }
        }
    }
}
