package io.github.codemastervy.nvrview.update

import kotlinx.coroutines.sync.Mutex
import io.github.codemastervy.nvrview.util.limitedString
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.media3.common.util.UnstableApi
import io.github.codemastervy.nvrview.BuildConfig
import io.github.codemastervy.nvrview.NvrViewApp
import io.github.codemastervy.nvrview.data.AppLog
import io.github.codemastervy.nvrview.data.LogLine
import io.github.codemastervy.nvrview.data.SecretBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class ReleaseInfo(
    val tag: String,
    val name: String,
    val notes: String,
    val apkUrl: String?,
    val apkSize: Long,
    val prerelease: Boolean,
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val tag: String?) : UpdateState
    data class Available(val info: ReleaseInfo) : UpdateState
    data class Downloading(val info: ReleaseInfo, val percent: Int) : UpdateState
    data class Ready(val info: ReleaseInfo, val file: File) : UpdateState
    data class Failed(val message: String) : UpdateState
}

object Versions {
    /** "v1.2.3-beta.1" → [1,2,3]; pre-release suffix sorts below the plain version. */
    fun parse(v: String): Pair<List<Int>, String> {
        val clean = v.trim().removePrefix("v").removePrefix("V")
        val core = clean.substringBefore('-').substringBefore('+')
        val nums = core.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        return nums to clean.substringAfter('-', "")
    }

    fun compare(a: String, b: String): Int {
        val (na, pa) = parse(a); val (nb, pb) = parse(b)
        for (i in 0 until maxOf(na.size, nb.size)) {
            val c = (na.getOrElse(i) { 0 }).compareTo(nb.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return when {
            pa.isEmpty() && pb.isNotEmpty() -> 1
            pa.isNotEmpty() && pb.isEmpty() -> -1
            else -> suffix(pa, pb)
        }
    }

    /** "beta.10" is newer than "beta.2": number parts are compared as numbers. */
    private fun suffix(a: String, b: String): Int {
        val x = a.split('.', '-'); val y = b.split('.', '-')
        for (i in 0 until maxOf(x.size, y.size)) {
            val p = x.getOrNull(i) ?: return -1
            val q = y.getOrNull(i) ?: return 1
            val m = p.toLongOrNull(); val n = q.toLongOrNull()
            val c = if (m != null && n != null) m.compareTo(n) else p.compareTo(q)
            if (c != 0) return c
        }
        return 0
    }

    fun isNewer(tag: String, installed: String = BuildConfig.VERSION_NAME.removeSuffix("-debug")) = compare(tag, installed) > 0
}

@UnstableApi
class Updater(private val app: NvrViewApp) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val dir = File(app.cacheDir, "updates").apply { mkdirs() }
    val apkFile = File(dir, "nvrview-release.apk")

    private fun repo(): Pair<String, String> {
        val s = app.config.current.settings
        return s.updateOwner.ifBlank { BuildConfig.DEFAULT_UPDATE_OWNER } to s.updateRepo.ifBlank { BuildConfig.DEFAULT_UPDATE_REPO }
    }

    fun githubToken(): String = SecretBox.decrypt(app.config.current.secretsEnc["githubToken"] ?: "")

    fun api(path: String): Request.Builder = Request.Builder().url("https://api.github.com$path")
        .header("Accept", "application/vnd.github+json")
        .header("User-Agent", "NVRView/${BuildConfig.VERSION_NAME}")
        .also { b -> githubToken().takeIf { it.isNotEmpty() }?.let { b.header("Authorization", "Bearer $it") } }

    /** Checks GitHub Releases. Returns the release if newer than the installed app. */
    suspend fun check(): UpdateState = withContext(Dispatchers.IO) {
        _state.value = UpdateState.Checking
        val (owner, name) = repo()
        val prerelease = app.config.current.settings.includePrereleases
        val result: UpdateState = try {
            val req = api(if (prerelease) "/repos/$owner/$name/releases?per_page=10" else "/repos/$owner/$name/releases/latest").build()
            http.newCall(req).execute().use { r ->
                val body = r.body.limitedString(4 * 1024 * 1024)
                when {
                    r.code == 404 -> UpdateState.Failed("No releases found for $owner/$name.")
                    (r.code == 403 || r.code == 429) && r.header("x-ratelimit-remaining") == "0" -> {
                        val reset = r.header("x-ratelimit-reset")?.toLongOrNull()?.times(1000)
                        UpdateState.Failed("GitHub's hourly limit was reached. Try again after ${reset?.let { LogLine.fmt(it).substring(11, 16) } ?: "an hour"}.")
                    }
                    !r.isSuccessful -> UpdateState.Failed("GitHub answered with error ${r.code}.")
                    else -> {
                        val json = Json.parseToJsonElement(body)
                        val rel = if (json is JsonArray) json.map { it.jsonObject }.filter { it["draft"]?.jsonPrimitive?.boolean != true }
                            .maxWithOrNull { a, b -> Versions.compare(a["tag_name"]?.jsonPrimitive?.contentOrNull ?: "0", b["tag_name"]?.jsonPrimitive?.contentOrNull ?: "0") } else json.jsonObject
                        if (rel == null) UpdateState.Failed("No releases found.") else {
                            val info = parse(rel)
                            when {
                                !Versions.isNewer(info.tag) -> UpdateState.UpToDate(info.tag)
                                info.apkUrl == null -> UpdateState.Failed("Release ${info.tag} has no nvrview-release.apk attached yet.")
                                else -> UpdateState.Available(info)
                            }
                        }
                    }
                }
            }
        } catch (e: IOException) {
            UpdateState.Failed("No internet connection (couldn't reach GitHub).")
        } catch (e: Exception) {
            AppLog.e("Update", "Check failed", e)
            UpdateState.Failed("Update check failed.")
        }
        app.runtime.lastUpdateCheck = System.currentTimeMillis()
        app.runtime.lastUpdateResult = LogLine.fmt(System.currentTimeMillis()).substring(0, 16) + ": " + when (result) {
            is UpdateState.UpToDate -> "up to date (${BuildConfig.VERSION_NAME})"
            is UpdateState.Available -> "${result.info.tag} available"
            is UpdateState.Failed -> result.message
            else -> ""
        }
        AppLog.i("Update", app.runtime.lastUpdateResult)
        if (result is UpdateState.Available && apkFile.exists() && verify(apkFile) == null && archiveVersion(apkFile) == result.info.tag.removePrefix("v")) {
            _state.value = UpdateState.Ready(result.info, apkFile)
        } else _state.value = result
        _state.value
    }

    private fun parse(rel: JsonObject): ReleaseInfo {
        val assets = rel["assets"]?.jsonArray?.map { it.jsonObject }.orEmpty()
        val apk = assets.firstOrNull { it["name"]?.jsonPrimitive?.contentOrNull == "nvrview-release.apk" }
            ?: assets.firstOrNull { it["name"]?.jsonPrimitive?.contentOrNull?.endsWith(".apk") == true }
        return ReleaseInfo(
            tag = rel["tag_name"]?.jsonPrimitive?.contentOrNull ?: "?",
            name = rel["name"]?.jsonPrimitive?.contentOrNull ?: "",
            notes = rel["body"]?.jsonPrimitive?.contentOrNull ?: "",
            apkUrl = apk?.get("browser_download_url")?.jsonPrimitive?.contentOrNull,
            apkSize = apk?.get("size")?.jsonPrimitive?.long ?: 0,
            prerelease = rel["prerelease"]?.jsonPrimitive?.boolean == true,
        )
    }

    suspend fun download(info: ReleaseInfo): UpdateState = withContext(Dispatchers.IO) {
        val url = info.apkUrl ?: return@withContext UpdateState.Failed("No APK in this release.").also { _state.value = it }
        if (!downloading.tryLock()) return@withContext _state.value   // the daily check and the button at once
        try {
            _state.value = UpdateState.Downloading(info, 0)
            val tmp = File(dir, "download.tmp")
            http.newCall(Request.Builder().url(url).header("User-Agent", "NVRView").build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                val total = r.body.contentLength().takeIf { it > 0 } ?: info.apkSize
                r.body.byteStream().use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024); var done = 0L; var n: Int
                        while (input.read(buf).also { n = it } >= 0) {
                            out.write(buf, 0, n); done += n
                            if (done > MAX_APK) throw IOException("The download is far too large")
                            if (total > 0) _state.value = UpdateState.Downloading(info, (done * 100 / total).toInt().coerceIn(0, 100))
                        }
                    }
                }
            }
            verify(tmp)?.let { tmp.delete(); return@withContext UpdateState.Failed(it).also { s -> _state.value = s } }
            apkFile.delete()
            if (!tmp.renameTo(apkFile)) throw IOException("Couldn't save the download")
            AppLog.i("Update", "Downloaded ${info.tag} (${apkFile.length() / 1024} KB)")
            UpdateState.Ready(info, apkFile).also { _state.value = it }
        } catch (e: Exception) {
            AppLog.e("Update", "Download failed", e)
            UpdateState.Failed("Download failed. Check the internet connection and try again.").also { _state.value = it }
        } finally {
            downloading.unlock()
        }
    }

    private fun archiveVersion(f: File): String? = app.packageManager.getPackageArchiveInfo(f.path, 0)?.versionName

    /** Same package, same signing key, newer version. Returns an error message or null. */
    @Suppress("DEPRECATION")
    fun verify(f: File): String? {
        val pm = app.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(f.path, flags) ?: return "The downloaded file isn't a valid app."
        if (archive.packageName != app.packageName) return "The downloaded app is a different app (${archive.packageName})."
        val mine = pm.getPackageInfo(app.packageName, flags)
        fun sigs(p: android.content.pm.PackageInfo): Set<String> = (if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners?.toList() else p.signatures?.toList()).orEmpty()
            .map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b -> "%02x".format(b) } }.toSet()
        if (sigs(archive) != sigs(mine)) return "The update is signed with a different key, so it can't replace this app."
        val newCode = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
        if (newCode <= BuildConfig.VERSION_CODE) return "The downloaded app isn't newer than this one (versionCode $newCode)."
        return null
    }

    /** Opens Android's install confirmation (one press). Takes a "before update" snapshot first. */
    fun install(activity: Activity, ready: UpdateState.Ready): String? {
        if (Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
            runCatching {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
            }
            return "Allow \"Install unknown apps\" for Cameras, then press Update again."
        }
        runCatching { app.backups.take("before update ${ready.info.tag}", "before-update") }.onFailure { AppLog.e("Backup", "Couldn't save a backup before the update", it) }
        val uri = FileProvider.getUriForFile(activity, activity.packageName + ".files", ready.file)
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { activity.startActivity(intent); null }.getOrElse { "This TV couldn't open the installer." }
    }

    private val downloading = Mutex()

    fun clearState() { _state.value = UpdateState.Idle }

    companion object {
        private const val MAX_APK = 200L * 1024 * 1024
        fun shouldCheckNow(ctx: Context, last: Long) = System.currentTimeMillis() - last > 20 * 3600_000L
    }
}
