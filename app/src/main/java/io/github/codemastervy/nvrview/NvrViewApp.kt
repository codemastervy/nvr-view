package io.github.codemastervy.nvrview

import android.app.Application
import androidx.media3.common.util.UnstableApi
import io.github.codemastervy.nvrview.data.AppLog
import io.github.codemastervy.nvrview.data.ConfigStore
import io.github.codemastervy.nvrview.data.RuntimeState
import io.github.codemastervy.nvrview.player.StreamManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

@UnstableApi
class NvrViewApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var config: ConfigStore; private set
    lateinit var runtime: RuntimeState; private set
    lateinit var streams: StreamManager; private set
    val startedAt = System.currentTimeMillis()

    override fun onCreate() {
        super.onCreate()
        instance = this
        AppLog.init(filesDir)
        config = ConfigStore(this, scope)
        runtime = RuntimeState(this)
        streams = StreamManager(this, config)
        AppLog.i("App", "Started ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
    }

    companion object {
        lateinit var instance: NvrViewApp; private set
    }
}
