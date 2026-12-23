package io.github.codemastervy.nvrview.support

import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import io.github.codemastervy.nvrview.util.limitedString
import io.github.codemastervy.nvrview.util.Safe
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import androidx.media3.common.util.UnstableApi
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.codemastervy.nvrview.BuildConfig
import io.github.codemastervy.nvrview.NvrViewApp
import io.github.codemastervy.nvrview.data.AppLog
import io.github.codemastervy.nvrview.data.LogLine
import io.github.codemastervy.nvrview.model.StreamKind
import io.github.codemastervy.nvrview.stream.RtspProbe
import io.github.codemastervy.nvrview.update.UpdateState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.TimeUnit

@UnstableApi
object LogUploader {
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private val jsonType = "application/json".toMediaType()

    sealed interface Result {
        data class Uploaded(val where: String) : Result
        data class Email(val intent: Intent) : Result
        data class Failed(val message: String) : Result
    }

    /** Sends the diagnostic bundle: secret Gist (needs token) → webhook → email. */
    suspend fun send(app: NvrViewApp): Result = withContext(Dispatchers.IO) {
        val report = Diagnostics.report(app)
        val s = app.config.current.settings
        val token = app.updater.githubToken()
        val name = "nvrview-${s.deviceName.replace(Regex("[^A-Za-z0-9]+"), "-").lowercase()}-${System.currentTimeMillis() / 1000}.txt"
        if (token.isNotEmpty() && s.logsGistEnabled) {
            val body = buildJsonObject {
                put("description", "NVR View logs — ${s.deviceName} — ${LogLine.fmt(System.currentTimeMillis())}")
                put("public", false)
                putJsonObject("files") { putJsonObject(name) { put("content", report) } }
            }.toString()
            runCatching {
                http.newCall(app.updater.api("/gists").post(body.toRequestBody(jsonType)).build()).execute().use { r ->
                    if (r.isSuccessful) {
                        val url = io.github.codemastervy.nvrview.data.AppJson.parseToJsonElement(r.body.limitedString()).jsonObject["html_url"]?.jsonPrimitive?.content ?: "gist"
                        app.runtime.lastLogsUpload = url
                        AppLog.i("Support", "Logs uploaded to a secret gist")
                        return@withContext Result.Uploaded("Sent. Your helper can see them now.")
                    } else AppLog.w("Support", "Gist upload failed: HTTP ${r.code}")
                }
            }.onFailure { AppLog.e("Support", "Gist upload failed", it) }
        }
        if (Safe.webAddress(s.heartbeatUrl)) {
            runCatching {
                val body = buildJsonObject { put("type", "logs"); put("device", s.deviceName); put("report", report) }.toString()
                http.newCall(Request.Builder().url(s.heartbeatUrl).post(body.toRequestBody(jsonType)).build()).execute().use { r ->
                    if (r.isSuccessful) return@withContext Result.Uploaded("Sent to your helper.")
                }
            }
        }
        if (s.adminEmail.isNotBlank()) {
            val f = File(app.cacheDir, "share/$name").apply { parentFile?.mkdirs(); writeText(report) }
            val uri = FileProvider.getUriForFile(app, app.packageName + ".files", f)
            val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_EMAIL, arrayOf(s.adminEmail))
                .putExtra(Intent.EXTRA_SUBJECT, "NVR View logs — ${s.deviceName}")
                .putExtra(Intent.EXTRA_TEXT, report.take(50_000))
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (intent.resolveActivity(app.packageManager) != null) return@withContext Result.Email(Intent.createChooser(intent, "Send logs").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        Result.Failed("Couldn't send automatically. Open \"Set up from my phone\" and use Download logs, or ask your helper to set up log sending.")
    }
}

@UnstableApi
object Heartbeat {
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

    /** Probes every camera and reports a small status document. */
    suspend fun send(app: NvrViewApp): String = withContext(Dispatchers.IO) {
        val cfg = app.config.current
        val s = cfg.settings
        val cams = cfg.visibleCameras()
        val sem = Semaphore(4)
        val results = cams.map { c ->
            async {
                sem.withPermit {
                    val nvr = cfg.nvr(c.nvrId)
                    val url = withContext(Dispatchers.Main) { app.streams.urlFor(cfg, c, StreamKind.SUB) }
                    c to if (url == null || nvr == null) null else app.streams.logins.check(nvr.id, nvr.passwordEnc) { RtspProbe.describe(url, 3000) }
                }
            }
        }.awaitAll()
        val doc = buildJsonObject {
            put("device", s.deviceName)
            put("time", LogLine.fmt(System.currentTimeMillis()))
            put("version", BuildConfig.VERSION_NAME)
            put("android", Build.VERSION.RELEASE)
            put("uptimeMinutes", (System.currentTimeMillis() - app.startedAt) / 60000)
            put("camerasOnline", results.count { it.second?.ok == true })
            put("camerasTotal", cams.size)
            putJsonObject("cameras") { results.forEach { (c, r) -> put(c.name, if (r?.ok == true) "online" else "offline: ${r?.message ?: "no URL"}") } }
            put("lastUpdateCheck", app.runtime.lastUpdateResult)
            put("remoteConfig", app.runtime.lastRemoteCheck)
            put("recentErrors", io.github.codemastervy.nvrview.data.AppLog.errors.value.size)
        }
        val token = app.updater.githubToken()
        val status = try {
            when {
                s.heartbeatGistId.isNotBlank() && token.isNotEmpty() -> {
                    val file = "heartbeat-${s.deviceName.replace(Regex("[^A-Za-z0-9]+"), "-").lowercase()}.json"
                    val body = buildJsonObject { putJsonObject("files") { putJsonObject(file) { put("content", doc.toString()) } } }.toString()
                    http.newCall(app.updater.api("/gists/${s.heartbeatGistId.filter { it.isLetterOrDigit() }}").patch(body.toRequestBody("application/json".toMediaType())).build()).execute().use { "gist HTTP ${it.code}" }
                }
                s.heartbeatUrl.isNotBlank() && !Safe.webAddress(s.heartbeatUrl) -> "the webhook address must start with https://"
                s.heartbeatUrl.isNotBlank() ->
                    http.newCall(Request.Builder().url(s.heartbeatUrl).post(doc.toString().toRequestBody("application/json".toMediaType())).build()).execute().use { "HTTP ${it.code}" }
                else -> "no destination set"
            }
        } catch (e: Exception) { "failed (${e.javaClass.simpleName})" }
        (LogLine.fmt(System.currentTimeMillis()).substring(0, 16) + ": " + status).also { app.runtime.lastHeartbeat = it; AppLog.i("Heartbeat", it) }
    }
}

/** Daily: update check (+ background download), remote config. Heartbeat on its own interval. */
@UnstableApi
class DailyWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as NvrViewApp
        runCatching { app.remote.sync() }
        val st = runCatching { app.updater.check() }.getOrNull()
        if (st is UpdateState.Available && app.config.current.settings.autoUpdate) runCatching { app.updater.download(st.info) }
        return Result.success()
    }
}

@UnstableApi
class HeartbeatWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as NvrViewApp
        if (app.config.current.settings.heartbeatEnabled) runCatching { Heartbeat.send(app) }
        return Result.success()
    }
}

@UnstableApi
object Schedules {
    fun apply(app: NvrViewApp) {
        val wm = WorkManager.getInstance(app)
        val constraints = androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build()
        wm.enqueueUniquePeriodicWork("daily", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<DailyWorker>(24, TimeUnit.HOURS).setConstraints(constraints).setInitialDelay(6, TimeUnit.HOURS).build())
        // Older versions made one job per interval, and an interval typed on the phone was never cancelled.
        if (!app.runtime.oldHeartbeatsCleared) {
            (listOf(15, 30, 45, 60, 90, 120, 180, 240, 360, 480, 720, 1440) + app.config.current.settings.heartbeatMinutes).forEach { wm.cancelUniqueWork("heartbeat-$it") }
            app.runtime.oldHeartbeatsCleared = true
        }
        val s = app.config.current.settings
        if (s.heartbeatEnabled) wm.enqueueUniquePeriodicWork("heartbeat", ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<HeartbeatWorker>(s.heartbeatMinutes.coerceAtLeast(15).toLong(), TimeUnit.MINUTES).setConstraints(constraints).build())
        else wm.cancelUniqueWork("heartbeat")
    }
}
