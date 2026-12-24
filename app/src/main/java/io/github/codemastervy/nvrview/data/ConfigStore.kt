package io.github.codemastervy.nvrview.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import io.github.codemastervy.nvrview.model.AppConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream

val AppJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    prettyPrint = true
    explicitNulls = false
    coerceInputValues = true
}

private object ConfigSerializer : Serializer<AppConfig> {
    override val defaultValue = AppConfig()
    override suspend fun readFrom(input: InputStream): AppConfig = try {
        AppJson.decodeFromString(AppConfig.serializer(), input.readBytes().decodeToString())
    } catch (e: IllegalArgumentException) {   // SerializationException is one of these
        throw CorruptionException("config unreadable", e)
    }

    override suspend fun writeTo(t: AppConfig, output: OutputStream) {
        output.write(AppJson.encodeToString(AppConfig.serializer(), t).encodeToByteArray())
    }
}

/** All user configuration (NVRs, cameras, groups, layouts, settings) as one DataStore document. */
class ConfigStore(context: Context, scope: CoroutineScope, private val recover: () -> AppConfig? = { null }) {
    /** True when the saved setup was damaged and the newest backup (or an empty setup) was used instead. */
    var recovered = false; private set

    private fun file(context: Context) = File(context.filesDir, "datastore/config.json")

    private val store: DataStore<AppConfig> = DataStoreFactory.create(
        serializer = ConfigSerializer,
        corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler {
            recovered = true
            // Keep the damaged file for a look later; the newest backup is far better than starting again.
            runCatching { file(context).copyTo(File(context.filesDir, "config-damaged.json"), overwrite = true) }
            runCatching { recover() }.getOrNull() ?: AppConfig()
        },
        scope = scope,
        produceFile = { file(context) },
    )

    private val state = MutableStateFlow(runBlocking { store.data.first() })
    val config: StateFlow<AppConfig> = state

    init {
        scope.launch { store.data.collect { state.value = it } }
    }

    val current: AppConfig get() = state.value

    /** Writes the change and publishes it immediately (callers read [current] right after). */
    suspend fun update(transform: (AppConfig) -> AppConfig): AppConfig =
        store.updateData { transform(it).cleaned() }.also { state.value = it }

    suspend fun replace(cfg: AppConfig) = update { cfg }
}

/** Small runtime state that must survive a config restore (counters, timestamps). */
class RuntimeState(context: Context) {
    private val p = context.getSharedPreferences("runtime", Context.MODE_PRIVATE)

    var openCount: Int
        get() = p.getInt("openCount", 0)
        set(v) = p.edit().putInt("openCount", v).apply()
    var lastUpdateCheck: Long
        get() = p.getLong("lastUpdateCheck", 0)
        set(v) = p.edit().putLong("lastUpdateCheck", v).apply()
    var lastUpdateResult: String
        get() = p.getString("lastUpdateResult", "Never checked")!!
        set(v) = p.edit().putString("lastUpdateResult", v).apply()
    var appliedRemoteConfig: String
        get() = p.getString("appliedRemoteConfig", "")!!
        set(v) = p.edit().putString("appliedRemoteConfig", v).apply()
    var lastRemoteCheck: String
        get() = p.getString("lastRemoteCheck", "Never")!!
        set(v) = p.edit().putString("lastRemoteCheck", v).apply()
    var crashTimes: String
        get() = p.getString("crashTimes", "")!!
        set(v) = p.edit().putString("crashTimes", v).commit().let { }
    var lastHeartbeat: String
        get() = p.getString("lastHeartbeat", "Never")!!
        set(v) = p.edit().putString("lastHeartbeat", v).apply()
    var lastLogsUpload: String
        get() = p.getString("lastLogsUpload", "")!!
        set(v) = p.edit().putString("lastLogsUpload", v).apply()
    var oldHeartbeatsCleared: Boolean
        get() = p.getBoolean("oldHeartbeatsCleared", false)
        set(v) = p.edit().putBoolean("oldHeartbeatsCleared", v).apply()
    var lastLaunchedVersion: Int
        get() = p.getInt("lastLaunchedVersion", 0)
        set(v) = p.edit().putInt("lastLaunchedVersion", v).apply()
}
