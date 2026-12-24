package io.github.codemastervy.nvrview

import android.app.Application
import androidx.media3.common.util.UnstableApi
import io.github.codemastervy.nvrview.backup.Backups
import io.github.codemastervy.nvrview.data.AppLog
import io.github.codemastervy.nvrview.data.ConfigStore
import io.github.codemastervy.nvrview.data.RuntimeState
import io.github.codemastervy.nvrview.player.StreamManager
import io.github.codemastervy.nvrview.remote.RemoteConfig
import io.github.codemastervy.nvrview.support.CrashGuard
import io.github.codemastervy.nvrview.support.Schedules
import io.github.codemastervy.nvrview.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import java.io.File

@UnstableApi
class NvrViewApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var config: ConfigStore; private set
    lateinit var runtime: RuntimeState; private set
    lateinit var streams: StreamManager; private set
    lateinit var backups: Backups; private set
    lateinit var updater: Updater; private set
    lateinit var remote: RemoteConfig; private set
    val startedAt = System.currentTimeMillis()

    override fun onCreate() {
        super.onCreate()
        instance = this
        if (isRecoveryProcess()) return
        AppLog.init(filesDir)
        runtime = RuntimeState(this)
        CrashGuard.install(this, runtime)
        config = ConfigStore(this, scope, recover = { Backups.newestConfig(File(filesDir, "backups")) })
        if (config.recovered) AppLog.e("App", "The saved setup was damaged; went back to the newest backup")
        streams = StreamManager(this, config)
        backups = Backups(File(filesDir, "backups"), config).apply { limit = config.current.settings.snapshotLimit }
        updater = Updater(this)
        remote = RemoteConfig(this)
        if (runtime.lastLaunchedVersion != BuildConfig.VERSION_CODE) {
            AppLog.i("App", "Version changed ${runtime.lastLaunchedVersion} -> ${BuildConfig.VERSION_CODE}")
            runtime.lastLaunchedVersion = BuildConfig.VERSION_CODE
            updater.apkFile.delete()
        }
        Schedules.apply(this)
        scope.launch {
            config.config.distinctUntilChangedBy { it.settings.snapshotLimit }.collect { backups.limit = it.settings.snapshotLimit }
        }
        AppLog.i("App", "Started ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
    }

    private fun isRecoveryProcess(): Boolean =
        (if (android.os.Build.VERSION.SDK_INT >= 28) getProcessName() else "").endsWith(":recovery")

    companion object {
        lateinit var instance: NvrViewApp; private set
    }
}
