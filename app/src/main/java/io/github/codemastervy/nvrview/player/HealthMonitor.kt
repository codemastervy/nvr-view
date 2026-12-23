package io.github.codemastervy.nvrview.player

import androidx.media3.common.util.UnstableApi
import io.github.codemastervy.nvrview.NvrViewApp
import io.github.codemastervy.nvrview.model.StreamKind
import io.github.codemastervy.nvrview.stream.RtspProbe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** While the app is open, checks cameras that aren't on screen so the status banner is complete. */
@UnstableApi
class HealthMonitor(private val app: NvrViewApp) {
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch {
            delay(5000)
            while (isActive) {
                runOnce()
                delay(60_000)
            }
        }
    }

    fun stop() { job?.cancel(); job = null }

    suspend fun runOnce(): Pair<Int, Int> {
        val cfg = app.config.current
        val streams = app.streams
        val cams = cfg.visibleCameras()
        val sem = Semaphore(4)
        val results = withContext(Dispatchers.IO) {
            cams.map { cam ->
                async {
                    sem.withPermit {
                        if (streams.statusOf(cam.id) != null) return@withPermit streams.health.value[cam.id]?.online == true
                        val url = withContext(Dispatchers.Main) { streams.urlFor(cfg, cam, StreamKind.SUB) } ?: return@withPermit false
                        val nvr = cfg.nvr(cam.nvrId) ?: return@withPermit false
                        val r = streams.logins.check(nvr.id, nvr.passwordEnc) { RtspProbe.describe(url, 3000) }
                        withContext(Dispatchers.Main) { streams.reportProbe(cam.id, r.ok, r.message, r.codec) }
                        r.ok
                    }
                }
            }.awaitAll()
        }
        return results.count { it } to cams.size
    }
}
