package io.github.codemastervy.nvrview.remote

import androidx.media3.common.util.UnstableApi
import io.github.codemastervy.nvrview.BuildConfig
import io.github.codemastervy.nvrview.NvrViewApp
import io.github.codemastervy.nvrview.data.AppJson
import io.github.codemastervy.nvrview.data.AppLog
import io.github.codemastervy.nvrview.data.LogLine
import io.github.codemastervy.nvrview.data.NvrOps
import io.github.codemastervy.nvrview.model.AppConfig
import io.github.codemastervy.nvrview.model.Camera
import io.github.codemastervy.nvrview.model.Group
import io.github.codemastervy.nvrview.model.LayoutPreset
import io.github.codemastervy.nvrview.model.Nvr
import io.github.codemastervy.nvrview.model.Settings
import io.github.codemastervy.nvrview.model.StreamKind
import io.github.codemastervy.nvrview.stream.UrlBuilder
import io.github.codemastervy.nvrview.util.Safe
import io.github.codemastervy.nvrview.util.limitedString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Admin-managed setup file (config.json). Only the sections present in the file are changed.
 * Passwords and tokens are never read from it; locally saved passwords are kept by NVR id.
 */
object RemoteMerge {
    fun merge(local: AppConfig, remote: JsonObject): AppConfig {
        var cfg = local
        remote["nvrs"]?.let { el ->
            val incoming = AppJson.decodeFromJsonElement(ListSerializer(Nvr.serializer()), el)
            cfg = cfg.copy(nvrs = incoming.map { n ->
                val match = local.nvrs.firstOrNull { it.id == n.id } ?: local.nvrs.firstOrNull { it.host == n.host && it.username == n.username }
                n.copy(id = match?.id ?: n.id, passwordEnc = match?.passwordEnc?.takeIf { keepsPassword(match, n) } ?: "")
            })
            if (remote["cameras"] == null) {
                // Keep existing cameras of NVRs that still exist and create missing channels.
                cfg = cfg.copy(cameras = cfg.cameras.filter { c -> cfg.nvrs.any { it.id == c.nvrId } })
                cfg.nvrs.forEach { cfg = NvrOps.syncCameras(cfg, it) }
            }
        }
        remote["cameras"]?.let { el ->
            val incoming = AppJson.decodeFromJsonElement(ListSerializer(Camera.serializer()), el)
            cfg = cfg.copy(cameras = incoming.mapIndexed { i, c ->
                safeStreams(cfg, c, local.camera(c.id)).copy(order = if (c.order == 0 && i > 0) i else c.order)
            })
        }
        remote["groups"]?.let { cfg = cfg.copy(groups = AppJson.decodeFromJsonElement(ListSerializer(Group.serializer()), it)) }
        remote["layouts"]?.let { cfg = cfg.copy(layouts = AppJson.decodeFromJsonElement(ListSerializer(LayoutPreset.serializer()), it)) }
        remote["settings"]?.jsonObject?.let { patch ->
            val cur = AppJson.encodeToJsonElement(Settings.serializer(), cfg.settings).jsonObject
            val merged = JsonObject(cur + patch)
            cfg = cfg.copy(settings = AppJson.decodeFromJsonElement(Settings.serializer(), merged))
        }
        remote["motd"]?.let { cfg = cfg.copy(settings = cfg.settings.copy(motd = (it as? JsonPrimitive)?.contentOrNull ?: "")) }
        return cfg.cleaned().requireSafeIds()
    }

    /** Drops a camera's own stream addresses if they would send the recorder's password somewhere else. */
    fun safeStreams(cfg: AppConfig, cam: Camera, was: Camera?): Camera {
        val host = cfg.nvr(cam.nvrId)?.host ?: ""
        fun ok(uri: String?, old: String?) = uri?.takeIf { it.isBlank() || it == old || Safe.mayGetPassword(Safe.hostOf(it), host) }
        return cam.copy(onvifMainUri = ok(cam.onvifMainUri, was?.onvifMainUri), onvifSubUri = ok(cam.onvifSubUri, was?.onvifSubUri))
    }

    /**
     * The file can move a recorder to a new address at home, but it can't send the saved password somewhere
     * else: for an outside address, the password has to be typed again on the TV.
     */
    private fun keepsPassword(old: Nvr, new: Nvr): Boolean {
        if (!new.host.trim().equals(old.host.trim(), true) && !Safe.privateHost(new.host)) return false
        return listOf(new.mainTemplate to old.mainTemplate, new.subTemplate to old.subTemplate).all { (t, was) ->
            t == was || t.isBlank() || Safe.mayGetPassword(Safe.hostOf(UrlBuilder.render(t, new, "x", 1, StreamKind.MAIN)), new.host)
        }
    }
}

@UnstableApi
class RemoteConfig(private val app: NvrViewApp) {
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

    fun url(): String {
        val s = app.config.current.settings
        if (s.remoteConfigUrl.isNotBlank()) return s.remoteConfigUrl.trim()
        val owner = s.updateOwner.ifBlank { BuildConfig.DEFAULT_UPDATE_OWNER }
        val repo = s.updateRepo.ifBlank { BuildConfig.DEFAULT_UPDATE_REPO }
        return "https://raw.githubusercontent.com/$owner/$repo/main/config.json"
    }

    /** Fetches and applies config.json if it changed (or always when [force]). Returns a status line. */
    suspend fun sync(force: Boolean = false): String = withContext(Dispatchers.IO) {
        if (!app.config.current.settings.remoteConfigEnabled && !force) return@withContext "Remote setup file is switched off."
        val stamp = LogLine.fmt(System.currentTimeMillis()).substring(0, 16)
        val address = url()
        if (!Safe.webAddress(address)) return@withContext "$stamp: the setup file address must start with https:// (http:// only works inside your home network)".also { app.runtime.lastRemoteCheck = it }
        val result = try {
            val req = Request.Builder().url(address).header("User-Agent", "NVRView").header("Cache-Control", "no-cache")
                .also { b -> app.updater.githubToken().takeIf { it.isNotEmpty() && Safe.isGitHub(address) }?.let { b.header("Authorization", "Bearer $it") } }
                .build()
            http.newCall(req).execute().use { r ->
                when {
                    r.code == 404 -> "no setup file published"
                    !r.isSuccessful -> "error ${r.code}"
                    else -> {
                        val body = r.body.limitedString()
                        val hash = MessageDigest.getInstance("SHA-256").digest(body.toByteArray()).joinToString("") { "%02x".format(it) }
                        if (!force && hash == app.runtime.appliedRemoteConfig) "no changes"
                        else {
                            val json = AppJson.parseToJsonElement(body).jsonObject
                            val label = json["version"]?.jsonPrimitive?.contentOrNull?.let { "v$it" } ?: hash.take(8)
                            app.backups.take("before remote config $label", "before-remote")
                            app.config.update { RemoteMerge.merge(it, json) }
                            app.runtime.appliedRemoteConfig = hash
                            withContext(Dispatchers.Main) { app.streams.restartAll() }
                            AppLog.i("Remote", "Applied remote config $label")
                            "applied $label"
                        }
                    }
                }
            }
        } catch (e: java.io.IOException) {
            "no internet"
        } catch (e: Exception) {
            AppLog.e("Remote", "Remote config invalid", e)
            "the file has a mistake (${e.javaClass.simpleName}); kept the current setup"
        }
        "$stamp: $result".also { app.runtime.lastRemoteCheck = it }
    }
}
