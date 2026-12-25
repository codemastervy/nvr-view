package io.github.codemastervy.nvrview.web

import io.github.codemastervy.nvrview.data.Outages
import io.github.codemastervy.nvrview.util.Safe
import androidx.media3.common.util.UnstableApi
import fi.iki.elonen.NanoHTTPD
import io.github.codemastervy.nvrview.BuildConfig
import io.github.codemastervy.nvrview.NvrViewApp
import io.github.codemastervy.nvrview.data.AppJson
import io.github.codemastervy.nvrview.data.AppLog
import io.github.codemastervy.nvrview.data.Mask
import io.github.codemastervy.nvrview.data.NvrOps
import io.github.codemastervy.nvrview.data.SecretBox
import io.github.codemastervy.nvrview.model.AppConfig
import io.github.codemastervy.nvrview.model.Brand
import io.github.codemastervy.nvrview.model.Camera
import io.github.codemastervy.nvrview.model.Group
import io.github.codemastervy.nvrview.model.LayoutPreset
import io.github.codemastervy.nvrview.model.Nvr
import io.github.codemastervy.nvrview.model.Settings
import io.github.codemastervy.nvrview.model.StreamKind
import io.github.codemastervy.nvrview.remote.RemoteMerge
import io.github.codemastervy.nvrview.stream.AutoSetup
import io.github.codemastervy.nvrview.stream.Presets
import io.github.codemastervy.nvrview.stream.RtspProbe
import io.github.codemastervy.nvrview.support.Diagnostics
import io.github.codemastervy.nvrview.support.Schedules
import io.github.codemastervy.nvrview.util.FrameSaver
import io.github.codemastervy.nvrview.util.NetInfo
import io.github.codemastervy.nvrview.util.WakeOnLan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.net.InetAddress
import java.security.SecureRandom

/**
 * Local web page for setting up from a phone. Runs only while the "Set up from my phone" screen is
 * open, answers only devices on the home network, and every API call needs the one-time token
 * from the QR code.
 */
@UnstableApi
class SetupServer(private val app: NvrViewApp, port: Int) : NanoHTTPD(port) {
    val token: String = ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    val lastEvent = MutableStateFlow<String?>(null)
    val clients = MutableStateFlow(0)
    private val seenClients = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun url(): String? = NetInfo.localIp(app)?.let { "http://$it:$listeningPort/?t=$token" }

    override fun serve(session: IHTTPSession): Response = answer(session).apply {
        addHeader("X-Content-Type-Options", "nosniff")
        addHeader("Referrer-Policy", "no-referrer")   // the address holds the one-time key
        addHeader("X-Frame-Options", "DENY")
        addHeader("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src 'self' blob:; connect-src 'self'; form-action 'none'; base-uri 'none'; frame-ancestors 'none'")
    }

    private fun answer(session: IHTTPSession): Response {
        val remote = session.remoteIpAddress ?: ""
        val addr = runCatching { InetAddress.getByName(remote) }.getOrNull()
        if (addr == null || !(addr.isSiteLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress)) {
            return text(Response.Status.FORBIDDEN, "Only devices on the home network can use this page.")
        }
        val path = session.uri
        if (path == "/" || path == "/index.html") return asset("setup/index.html", "text/html; charset=utf-8")
        val t = session.headers["x-token"] ?: session.parameters["t"]?.firstOrNull()
        if (!Safe.sameSecret(t, token)) return text(Response.Status.UNAUTHORIZED, "This page has expired. Scan the QR code on the TV again.")
        if (seenClients.add(remote)) { clients.value = seenClients.size; event("Phone connected") }
        if (session.method != Method.POST && path !in READ_ONLY) return text(Response.Status.METHOD_NOT_ALLOWED, "Use POST")
        if ((session.headers["content-length"]?.toLongOrNull() ?: 0) > MAX_BODY) return tooBig()
        return try {
            route(session, path)
        } catch (e: Exception) {
            AppLog.e("Web", "Request $path failed", e)
            json(buildJsonObject { put("ok", false); put("message", e.message ?: "Something went wrong") }, Response.Status.BAD_REQUEST)
        }
    }

    private fun tooBig() = json(buildJsonObject { put("ok", false); put("message", "That file is too big to be a setup file.") }, Response.Status.PAYLOAD_TOO_LARGE)

    private fun JsonObject.need(k: String): JsonElement = requireNotNull(this[k]) { "The request is missing \"$k\"." }

    private fun body(session: IHTTPSession): JsonObject {
        val files = HashMap<String, String>()
        session.parseBody(files)
        val raw = files["postData"] ?: "{}"
        return AppJson.parseToJsonElement(raw).jsonObject
    }

    private fun event(msg: String) {
        lastEvent.value = msg
        AppLog.i("Web", msg)
    }

    private fun update(f: (AppConfig) -> AppConfig) = runBlocking {
        app.config.update(f)
        withContext(Dispatchers.Main) { app.streams.restartAll() }
    }

    private fun route(s: IHTTPSession, path: String): Response = when (path) {
        "/api/state" -> json(state())
        "/api/nvr" -> {
            val b = body(s)
            val nvr = AppJson.decodeFromJsonElement(Nvr.serializer(), b.need("nvr"))
            val pw = b["password"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
            update { NvrOps.saveNvr(it, nvr.copy(passwordEnc = ""), pw).requireSafeIds() }
            event("Saved recorder ${nvr.name}")
            json(state())
        }
        "/api/nvr/delete" -> {
            val id = body(s).str("id")
            update { NvrOps.deleteNvr(it, id) }
            event("Removed a recorder")
            json(state())
        }
        "/api/scan" -> json(buildJsonArray {
            runBlocking { AutoSetup.scan() }.forEach { f ->
                add(buildJsonObject { put("ip", f.ip); put("hint", f.hint); put("added", app.config.current.nvrs.any { it.host == f.ip }) })
            }
        })
        // Quick add (no id) or "find cameras automatically" for a saved recorder (id, password optional).
        "/api/nvr/auto", "/api/nvr/discover" -> {
            val b = body(s)
            val existing = b["id"]?.jsonPrimitive?.contentOrNull?.let { app.config.current.nvr(it) }
            val typed = b["password"]?.jsonPrimitive?.contentOrNull
            val base = existing ?: Nvr(id = io.github.codemastervy.nvrview.model.Ids.new("nvr"), name = "",
                host = b.str("host"), username = b["username"]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null } ?: "admin")
            val pw = if (existing != null && typed.isNullOrEmpty()) runBlocking(Dispatchers.Main) { app.streams.password(existing) } else typed ?: ""
            val out = runBlocking { AutoSetup.run(base, pw) }
            if (out.ok) { update { AutoSetup.apply(it, out, pw) }; event(out.message) }
            json(buildJsonObject {
                put("ok", out.ok)
                put("message", out.message)
                put("state", state())
            })
        }
        "/api/nvr/wake" -> {
            val nvr = app.config.current.nvr(body(s).str("id")) ?: error("Unknown recorder")
            json(buildJsonObject { put("ok", WakeOnLan.send(nvr.mac, nvr.host)) })
        }
        "/api/camera" -> {
            val cam = AppJson.decodeFromJsonElement(Camera.serializer(), body(s).need("camera"))
            update { NvrOps.updateCamera(it, RemoteMerge.safeStreams(it, cam, it.camera(cam.id))) }
            event("Updated camera ${cam.name}")
            json(state())
        }
        "/api/camera/move" -> {
            val b = body(s)
            update { NvrOps.move(it, b.str("id"), b.need("delta").jsonPrimitive.int) }
            json(state())
        }
        "/api/camera/test" -> {
            val b = body(s)
            val cfg = app.config.current
            val cam = cfg.camera(b.str("id")) ?: error("Unknown camera")
            val kind = if (b.str("kind") == "main") StreamKind.MAIN else StreamKind.SUB
            val url = runBlocking(Dispatchers.Main) { app.streams.urlFor(cfg, cam, kind) }
            val r = url?.let { RtspProbe.describe(it) } ?: RtspProbe.Result(false, message = "No stream address set.")
            json(buildJsonObject {
                put("ok", r.ok); put("message", r.message); put("status", r.status); put("codec", r.codec ?: "")
                put("url", Mask.text(url ?: "")); put("millis", r.millis)
            })
        }
        "/api/groups" -> {
            val groups = AppJson.decodeFromJsonElement(ListSerializer(Group.serializer()), body(s).need("groups"))
            update { c -> c.copy(groups = groups, cameras = c.cameras.map { cam -> if (cam.groupId != null && groups.none { it.id == cam.groupId }) cam.copy(groupId = null) else cam }).requireSafeIds() }
            event("Rooms updated")
            json(state())
        }
        "/api/layouts" -> {
            val layouts = AppJson.decodeFromJsonElement(ListSerializer(LayoutPreset.serializer()), body(s).need("layouts"))
            update { it.copy(layouts = layouts).requireSafeIds() }
            event("Layouts updated")
            json(state())
        }
        "/api/settings" -> {
            val patch = body(s).need("settings").jsonObject
            update { c ->
                val cur = AppJson.encodeToJsonElement(Settings.serializer(), c.settings).jsonObject
                c.copy(settings = AppJson.decodeFromJsonElement(Settings.serializer(), JsonObject(cur + patch)).cleaned())
            }
            Schedules.apply(app)
            event("Settings updated")
            json(state())
        }
        "/api/secrets" -> {
            val b = body(s)
            val token = b["githubToken"]?.jsonPrimitive?.contentOrNull
            if (token != null) runBlocking {
                app.config.update { c ->
                    c.copy(secretsEnc = if (token.isEmpty()) c.secretsEnc - "githubToken" else c.secretsEnc + ("githubToken" to SecretBox.encrypt(token.trim())))
                }
            }
            event("Admin token ${if (token.isNullOrEmpty()) "removed" else "saved"}")
            json(state())
        }
        "/api/logs" -> newFixedLengthResponse(Response.Status.OK, "text/plain; charset=utf-8", Diagnostics.report(app)).apply {
            addHeader("Content-Disposition", "attachment; filename=\"nvrview-logs.txt\"")
        }
        "/api/export" -> newFixedLengthResponse(Response.Status.OK, "application/json",
            AppJson.encodeToString(AppConfig.serializer(), app.config.current.withoutSecrets())).apply {
            addHeader("Content-Disposition", "attachment; filename=\"nvrview-config.json\"")
        }
        "/api/import" -> {
            val incoming = body(s).need("config").jsonObject
            app.backups.take("before import from phone", "before-import")
            update { RemoteMerge.merge(it, incoming) }
            event("Imported a setup file")
            json(state())
        }
        "/api/backups" -> json(backups())
        "/api/backups/take" -> { app.backups.take("saved from phone", "manual"); json(backups()) }
        "/api/backups/restore" -> {
            val ok = runBlocking { app.backups.restore(body(s).str("id")) }
            runBlocking(Dispatchers.Main) { app.streams.restartAll() }
            event("Restored a backup")
            json(buildJsonObject { put("ok", ok); put("backups", backups()) })
        }
        "/api/backups/export" -> {
            val id = s.parameters["id"]?.firstOrNull() ?: ""
            newFixedLengthResponse(Response.Status.OK, "application/json", app.backups.export(id) ?: "{}").apply {
                addHeader("Content-Disposition", "attachment; filename=\"nvrview-snapshot-$id.json\"")
            }
        }
        "/api/backups/import" -> {
            app.backups.import(AppJson.encodeToString(JsonElement.serializer(), body(s).need("snapshot")))
            json(backups())
        }
        // The last still picture of a camera, so it's clear which one is being renamed.
        "/api/still" -> {
            val cam = app.config.current.camera(s.parameters["id"]?.firstOrNull() ?: "")
            val f = cam?.let { app.streams.thumbFile(it.id) }
            if (f == null || !f.exists()) text(Response.Status.NOT_FOUND, "No picture yet")
            else newFixedLengthResponse(Response.Status.OK, "image/jpeg", f.inputStream(), f.length()).apply { addHeader("Cache-Control", "no-store") }
        }
        "/api/snapshot.jpg" -> {
            val f = FrameSaver.latestFile(app)
            if (!f.exists()) text(Response.Status.NOT_FOUND, "No snapshot yet")
            else newFixedLengthResponse(Response.Status.OK, "image/jpeg", f.inputStream(), f.length())
        }
        else -> text(Response.Status.NOT_FOUND, "Not found")
    }

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull ?: ""

    private fun state(): JsonObject {
        val cfg = app.config.current
        val health = app.streams.health.value
        return buildJsonObject {
            put("device", cfg.settings.deviceName)
            put("version", BuildConfig.VERSION_NAME)
            put("hasGithubToken", cfg.secretsEnc.containsKey("githubToken"))
            put("config", AppJson.encodeToJsonElement(AppConfig.serializer(), cfg.withoutSecrets()))
            put("stills", buildJsonObject { cfg.cameras.forEach { c -> app.streams.thumbFile(c.id).lastModified().takeIf { it > 0 }?.let { put(c.id, it) } } })
            put("outages", buildJsonArray {
                app.streams.outages.list.value.take(20).forEach { o ->
                    add(buildJsonObject { put("name", o.name); put("start", o.start); put("length", if (o.end > 0) Outages.length(o.end - o.start) else ""); put("reason", o.reason) })
                }
            })
            put("hasPassword", buildJsonObject { cfg.nvrs.forEach { put(it.id, it.passwordEnc.isNotEmpty()) } })
            put("health", buildJsonObject {
                health.forEach { (id, h) -> putJsonObject(id) { put("online", h.online?.let { JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull); put("error", h.lastError ?: ""); put("codec", h.codec ?: ""); put("resolution", h.resolution ?: "") } }
            })
            put("brands", buildJsonArray { Brand.entries.forEach { b -> add(buildJsonObject { put("id", b.name); put("label", b.label) }) } })
            put("presets", buildJsonArray {
                Presets.all.forEach { p ->
                    add(buildJsonObject {
                        put("id", p.id); put("brand", p.brand.name); put("label", p.label); put("main", p.main); put("sub", p.sub)
                        put("note", p.note); put("rtspPort", p.rtspPort); put("onvifPort", p.onvifPort); put("cameraDirect", p.cameraDirect)
                    })
                }
            })
            put("newId", io.github.codemastervy.nvrview.model.Ids.new("nvr"))
        }
    }

    private fun backups() = buildJsonArray {
        app.backups.list.value.forEach { m ->
            add(buildJsonObject { put("id", m.id); put("time", m.time); put("reason", m.reason); put("kind", m.kind); put("version", m.appVersion) })
        }
    }

    private fun json(el: JsonElement, status: Response.Status = Response.Status.OK): Response =
        newFixedLengthResponse(status, "application/json; charset=utf-8", el.toString()).apply { addHeader("Cache-Control", "no-store") }

    private fun text(status: Response.Status, msg: String) = newFixedLengthResponse(status, "text/plain; charset=utf-8", msg)

    private fun asset(name: String, mime: String): Response {
        val bytes = app.assets.open(name).use { it.readBytes() }
        return newFixedLengthResponse(Response.Status.OK, mime, bytes.inputStream(), bytes.size.toLong()).apply { addHeader("Cache-Control", "no-store") }
    }

    companion object {
        const val PORT = 8642
        private const val MAX_BODY = 4L * 1024 * 1024
        private val READ_ONLY = setOf("/api/state", "/api/scan", "/api/logs", "/api/export", "/api/backups", "/api/backups/export", "/api/still", "/api/snapshot.jpg")
        fun startOn(app: NvrViewApp): SetupServer {
            var last: Exception? = null
            for (p in PORT..PORT + 10) {
                try {
                    return SetupServer(app, p).also { it.start(SOCKET_READ_TIMEOUT, false); AppLog.i("Web", "Phone setup page on port $p") }
                } catch (e: Exception) { last = e }
            }
            throw last ?: IllegalStateException("no port")
        }
    }
}
