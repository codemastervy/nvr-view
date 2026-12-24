package io.github.codemastervy.nvrview.stream

import io.github.codemastervy.nvrview.util.Safe
import io.github.codemastervy.nvrview.data.AppLog
import io.github.codemastervy.nvrview.data.NvrOps
import io.github.codemastervy.nvrview.model.AppConfig
import io.github.codemastervy.nvrview.model.Brand
import io.github.codemastervy.nvrview.model.Nvr
import io.github.codemastervy.nvrview.model.StreamKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URL
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * "Type the IP, username and password, the app does the rest."
 *
 * Order of attempts, cheapest and most informative first:
 *  1. Which ports answer at all (tells "wrong IP" apart from "RTSP switched off").
 *  2. Reolink's own HTTP API: checks the login, gives the model, channel count and camera names.
 *  3. ONVIF on the usual ports: channel count and exact stream addresses for any brand.
 *  4. Every known RTSP address format until one plays, then counts the channels.
 * A rejected login stops immediately, so a recorder never gets locked by repeated wrong passwords.
 */
object AutoSetup {
    data class ChannelInfo(val name: String? = null, val online: Boolean = true, val mainUri: String? = null, val subUri: String? = null)

    data class Outcome(
        val ok: Boolean,
        /** Plain-language result for the TV and the phone. */
        val message: String,
        val nvr: Nvr? = null,
        val channels: Map<Int, ChannelInfo> = emptyMap(),
        val wrongPassword: Boolean = false,
    )

    data class Found(val ip: String, val hint: String)

    private const val TAG = "AutoSetup"
    private val PROBE_PORTS = listOf(554, 80, 443, 8000, 9000, 6036, 10554, 8080, 8899, 2020)
    private val ONVIF_PORTS = listOf(8000, 80, 8080, 8899, 2020, 10080)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    // ------------------------------------------------------------------ network scan

    /** Recorders and cameras on the TV's own network: anything answering on the RTSP port. */
    suspend fun scan(): List<Found> = coroutineScope {
        val prefixes = localPrefixes().distinct()
        val hosts = prefixes.flatMap { (base, self) -> (1..254).map { "$base.$it" }.filter { it != self } }.distinct()
        hosts.chunked(64).flatMap { batch ->
            batch.map { ip -> async(Dispatchers.IO) { if (open(ip, 554, 350)) ip else null } }.awaitAll().filterNotNull()
        }.map { ip ->
            async(Dispatchers.IO) {
                val hint = when {
                    open(ip, 9000, 400) -> "Probably Reolink"
                    open(ip, 6036, 400) -> "Probably Provision-ISR"
                    open(ip, 37777, 400) -> "Probably Dahua-style"
                    open(ip, 8000, 400) -> "Recorder or camera"
                    else -> "Camera or recorder"
                }
                Found(ip, hint)
            }
        }.awaitAll().sortedBy { it.ip.substringAfterLast('.').toIntOrNull() ?: 0 }
    }

    /** IPv4 /24 prefixes of the TV's active interfaces ("192.168.1" to the TV's own address). */
    fun localPrefixes(): List<Pair<String, String>> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>()
            .filter { it.isSiteLocalAddress }
            .map { val a = it.hostAddress!!; a.substringBeforeLast('.') to a }
    }.getOrDefault(emptyList())

    private fun open(host: String, port: Int, timeoutMs: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs); true }
    } catch (_: Exception) { false }

    // ------------------------------------------------------------------ setup

    suspend fun run(base: Nvr, password: String, progress: (String) -> Unit = {}): Outcome = coroutineScope {
        val host = base.host.trim().removePrefix("http://").removePrefix("https://").removePrefix("rtsp://").substringBefore('/')
        if (host.isEmpty()) return@coroutineScope Outcome(false, "Type the recorder's IP address first. It's on the recorder's own screen under Network.")
        val user = base.username.ifBlank { "admin" }
        var nvr = base.copy(host = host, username = user)
        AppLog.i(TAG, "Auto setup for $host as $user")

        progress("Looking for the recorder at $host…")
        val openPorts = PROBE_PORTS.map { p -> async(Dispatchers.IO) { if (open(host, p, 1500)) p else null } }.awaitAll().filterNotNull().toSet()
        AppLog.i(TAG, "Open ports on $host: $openPorts")
        if (openPorts.isEmpty()) return@coroutineScope Outcome(false,
            "Nothing answered at $host. Check the IP address (the recorder's own screen shows it under Network) and that the TV is on the same Wi-Fi or network as the recorder.")

        var channels = mutableMapOf<Int, ChannelInfo>()
        var channelCount = 0
        var brand: Brand? = null
        var model: String? = null
        var loginConfirmed = false

        // 2. Reolink HTTP API.
        if (80 in openPorts || 443 in openPorts) {
            progress("Checking the login…")
            // One retry on Reolinks: a first login on a new account has been seen to fail once.
            val info = reolinkInfo(host, openPorts, user, password)
                ?: if (9000 in openPorts) { kotlinx.coroutines.delay(1500); reolinkInfo(host, openPorts, user, password) } else null
            when (val r = info) {
                is Reolink.WrongLogin -> return@coroutineScope Outcome(false, r.message, wrongPassword = true)
                is Reolink.Info -> {
                    brand = Brand.REOLINK; model = r.model; loginConfirmed = true
                    channelCount = r.channelCount
                    r.channels.forEach { (ch, info) -> channels[ch] = info }
                    AppLog.i(TAG, "Reolink API: model ${r.model}, ${r.channelCount} channels, ${r.channels.count { it.value.online }} online")
                }
                null -> Unit
            }
        }

        // 3. ONVIF on whichever of the usual ports are open (the configured one first).
        progress("Asking the recorder for its cameras…")
        var onvifAuthFailed = false
        val onvifPorts = (listOf(nvr.onvifPort) + ONVIF_PORTS).distinct().filter { it in openPorts || it == nvr.onvifPort && open(host, it, 1000) }
        for (port in onvifPorts) {
            val r = runCatching { Onvif.discover(nvr.copy(onvifPort = port), password) }
            r.onSuccess { found ->
                // Only trust ONVIF addresses that actually play.
                val first = found.firstOrNull()?.let { it.sub?.uri ?: it.main.uri }
                val playable = first != null && RtspProbe.describe(UrlBuilder.withCredentials(first, user, password), 4000).ok
                AppLog.i(TAG, "ONVIF on $port: ${found.size} channels, first stream plays: $playable")
                if (playable) {
                    nvr = nvr.copy(onvifPort = port)
                    loginConfirmed = true
                    if (channelCount == 0) channelCount = found.size
                    found.forEachIndexed { i, ch ->
                        val old = channels[i + 1] ?: ChannelInfo()
                        channels[i + 1] = old.copy(mainUri = ch.main.uri, subUri = ch.sub?.uri ?: ch.main.uri)
                    }
                    if (brand == null) brand = brandFromUri(first)
                }
            }.onFailure {
                AppLog.i(TAG, "ONVIF on $port failed: ${Onvif.plainError(it)}")
                if (it is OnvifException && it.plain.contains("password", true)) onvifAuthFailed = true
            }
            // The same password on the next port would only bring a lockout closer.
            if (onvifAuthFailed || channels.values.any { it.mainUri != null }) break
        }

        // 4. Known RTSP address formats. Needed when ONVIF is off, and to have a fallback template either way.
        val rtspPorts = listOf(554, 10554).filter { it in openPorts }
        if (rtspPorts.isEmpty()) {
            if (channels.values.any { it.mainUri != null }) Unit // ONVIF gave working addresses on another port
            else return@coroutineScope Outcome(false, rtspOffMessage(host, brand ?: guessBrand(openPorts)))
        }
        progress("Finding the stream format…")
        var preset: Preset? = null
        var rtspPort = nvr.rtspPort
        candidates(brand ?: guessBrand(openPorts)).forEach { p ->
            if (preset != null) return@forEach
            val ports = (listOf(p.rtspPort) + rtspPorts).distinct().filter { it in rtspPorts }
            for (port in ports) {
                val trial = nvr.copy(rtspPort = port)
                val url = UrlBuilder.render(p.sub, trial, password, 1, StreamKind.SUB)
                val r = RtspProbe.describe(url, 3500)
                AppLog.i(TAG, "Format ${p.id} on $port: ${if (r.ok) "plays" else "status ${r.status}"}")
                if (r.ok) { preset = p; rtspPort = port; loginConfirmed = true; return@forEach }
                if (r.status == 401 && !loginConfirmed) {
                    // Stop at the first rejection: Reolink and others lock the account after a few wrong tries.
                    return@coroutineScope Outcome(false, wrongLoginMessage(user, brand ?: guessBrand(openPorts)), wrongPassword = true)
                }
            }
        }
        val found = preset
        if (found == null && channels.values.none { it.mainUri != null }) {
            return@coroutineScope Outcome(false, if (onvifAuthFailed) wrongLoginMessage(user, brand ?: guessBrand(openPorts))
                else "The recorder answered, but none of the known stream formats played. Open Settings › Recorders › this recorder › Advanced to pick a format, or switch ONVIF on in the recorder and try again.")
        }
        if (found != null) {
            nvr = nvr.copy(brand = if (found.brand == Brand.GENERIC) brand ?: Brand.GENERIC else found.brand, presetId = found.id,
                mainTemplate = found.main, subTemplate = found.sub, rtspPort = rtspPort)
            if (found.cameraDirect) channelCount = 1
        } else {
            nvr = nvr.copy(brand = brand ?: Brand.ONVIF, presetId = "onvif")
        }

        // Channel count when neither Reolink's API nor ONVIF said it.
        if (channelCount == 0 && found != null) {
            progress("Counting the cameras…")
            channelCount = countChannels(nvr, found, password)
        }
        channelCount = channelCount.coerceIn(1, 64)

        val label = model?.let { "Reolink $it" } ?: nvr.brand.label.substringBefore(" (")
        nvr = nvr.copy(channels = channelCount, name = if (base.name.isBlank() || base.name == "Recorder") label else base.name)
        val online = (1..channelCount).count { channels[it]?.online != false }
        val msg = buildString {
            append("Found ${if (online == 1) "1 camera" else "$online cameras"} on ${nvr.name}")
            if (online < channelCount) append(" (${channelCount - online} empty ${if (channelCount - online == 1) "channel is" else "channels are"} hidden)")
            append(".")
        }
        AppLog.i(TAG, "Auto setup done: ${nvr.brand} ${nvr.presetId}, $channelCount channels")
        Outcome(true, msg, nvr, channels)
    }

    /** Writes the result into the config: recorder, password, one camera per channel, names, hidden empty channels. */
    fun apply(cfg: AppConfig, o: Outcome, password: String): AppConfig {
        // Running it again while a camera is unplugged must not drop that camera (and its name, room and order).
        val before = cfg.cameras.filter { it.nvrId == o.nvr?.id }
        val nvr = o.nvr?.let { it.copy(channels = maxOf(it.channels, before.maxOfOrNull { c -> c.channel } ?: 0)) } ?: return cfg
        val known = before.map { it.id }.toSet()
        var c = NvrOps.saveNvr(cfg, nvr, password)
        c = c.copy(cameras = c.cameras.map { cam ->
            if (cam.nvrId != nvr.id) cam else {
                val info = o.channels[cam.channel] ?: return@map cam
                val defaultName = cam.name == "${nvr.name} ${cam.channel}" || cam.name == nvr.name
                cam.copy(
                    name = if (defaultName && !info.name.isNullOrBlank()) info.name else cam.name,
                    hidden = if (!info.online && cam.id !in known) true else cam.hidden,
                    onvifMainUri = info.mainUri ?: cam.onvifMainUri,
                    onvifSubUri = info.subUri ?: cam.onvifSubUri,
                )
            }
        })
        return c
    }

    // ------------------------------------------------------------------ helpers

    fun guessBrand(openPorts: Set<Int>): Brand? = when {
        9000 in openPorts -> Brand.REOLINK
        6036 in openPorts -> Brand.PROVISION
        else -> null
    }

    fun brandFromUri(uri: String?): Brand? = when {
        uri == null -> null
        uri.contains("Preview_", true) -> Brand.REOLINK
        uri.contains("chID=", true) -> Brand.PROVISION
        else -> null
    }

    /** RTSP formats to try, most likely first. Single-camera formats go last. */
    fun candidates(brand: Brand?): List<Preset> {
        val all = Presets.all.filter { it.main.isNotEmpty() && it.sub.isNotEmpty() }
        val order = listOfNotNull(brand, Brand.REOLINK, Brand.PROVISION, Brand.GENERIC).distinct()
        val recorders = order.flatMap { b -> all.filter { it.brand == b && !it.cameraDirect } }
        return recorders + all.filter { it.cameraDirect }
    }

    /** Highest channel that plays, probing in batches; stops after a whole batch fails past the last success. */
    private suspend fun countChannels(nvr: Nvr, p: Preset, password: String): Int = coroutineScope {
        var highest = 1
        var start = 2
        while (start <= 64) {
            val batch = (start until minOf(start + 8, 65)).toList()
            val ok = batch.map { ch -> async(Dispatchers.IO) { ch to RtspProbe.describe(UrlBuilder.render(p.sub, nvr, password, ch, StreamKind.SUB), 3000).ok } }
                .awaitAll().filter { it.second }.map { it.first }
            if (ok.isEmpty()) break
            highest = maxOf(highest, ok.max())
            start += 8
        }
        highest
    }

    private fun wrongLoginMessage(user: String, brand: Brand?): String =
        "The recorder rejected username \"$user\" with that password. Check both and try again. " +
            (if (brand == Brand.REOLINK) "Careful: Reolink locks the login for a while after several wrong tries."
            else "Some recorders lock the login for a while after several wrong tries.")

    private fun rtspOffMessage(host: String, brand: Brand?): String = when (brand) {
        Brand.REOLINK -> "The Reolink recorder at $host answered, but its video streaming (RTSP) is switched off. On the recorder or in the Reolink app: Settings › Network › Advanced › Server Settings (or Port Settings): turn on RTSP and ONVIF, save, then try again."
        Brand.PROVISION -> "The Provision recorder at $host answered, but its video streaming (RTSP) is switched off. On the recorder: Network › Port (or Network › Advanced): turn on RTSP (port 554), save, then try again."
        else -> "Something answered at $host, but not on the video streaming port (RTSP, 554). Turn on RTSP in the recorder's network settings, or check the IP is the recorder's and not the router's."
    }

    // ------------------------------------------------------------------ Reolink HTTP API

    private sealed interface Reolink {
        data class Info(val model: String?, val channelCount: Int, val channels: Map<Int, ChannelInfo>) : Reolink
        data class WrongLogin(val message: String) : Reolink
    }

    /** Logs in with a POST body (the password never goes in a URL), reads device info and channel status, logs out. */
    private fun reolinkInfo(host: String, openPorts: Set<Int>, user: String, password: String): Reolink? {
        val bases = buildList { if (443 in openPorts) add("https://$host"); if (80 in openPorts) add("http://$host") }   // encrypted first
        for (base in bases) {
            val login = buildJsonArray {
                add(buildJsonObject {
                    put("cmd", "Login")
                    putJsonObject("param") { putJsonObject("User") { put("Version", "0"); put("userName", user); put("password", password) } }
                })
            }
            val resp = runCatching { reolinkPost("$base/api.cgi?cmd=Login", login.toString()) }.getOrNull() ?: continue
            val first = runCatching { json.parseToJsonElement(resp).jsonArray[0].jsonObject }.getOrNull() ?: continue
            val code = first["code"]?.jsonPrimitive?.intOrNull
            if (code != 0) {
                val rsp = first["error"]?.jsonObject?.get("rspCode")?.jsonPrimitive?.intOrNull
                AppLog.i(TAG, "Reolink login refused (rspCode $rsp)")
                // -6/-7: wrong user or password; -5: too many tries (locked).
                return when (rsp) {
                    -5 -> Reolink.WrongLogin("The Reolink recorder has locked the login after too many wrong tries. Wait about 5 minutes, then try again with the right password.")
                    -6, -7, -27 -> Reolink.WrongLogin(wrongLoginMessage(user, Brand.REOLINK))
                    else -> null
                }
            }
            val token = first["value"]?.jsonObject?.get("Token")?.jsonObject?.get("name")?.jsonPrimitive?.content ?: return null
            try {
                val body = """[{"cmd":"GetDevInfo","action":0,"param":{}},{"cmd":"GetChannelstatus","action":0,"param":{}}]"""
                val arr = json.parseToJsonElement(reolinkPost("$base/api.cgi?cmd=GetDevInfo&token=$token", body)).jsonArray
                var model: String? = null
                var count = 0
                val chans = mutableMapOf<Int, ChannelInfo>()
                for (el in arr) {
                    val o = el.jsonObject
                    if (o["code"]?.jsonPrimitive?.intOrNull != 0) continue
                    val v = o["value"]?.jsonObject ?: continue
                    when (o["cmd"]?.jsonPrimitive?.content) {
                        "GetDevInfo" -> v["DevInfo"]?.jsonObject?.let { d ->
                            model = d["model"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                            count = maxOf(count, d["channelNum"]?.jsonPrimitive?.intOrNull ?: 0)
                        }
                        "GetChannelstatus" -> {
                            count = maxOf(count, v["count"]?.jsonPrimitive?.intOrNull ?: 0)
                            (v["status"] as? JsonArray)?.forEach { s ->
                                val so = s as? JsonObject ?: return@forEach
                                val ch = (so["channel"]?.jsonPrimitive?.intOrNull ?: return@forEach) + 1
                                chans[ch] = ChannelInfo(
                                    name = so["name"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() },
                                    online = so["online"]?.jsonPrimitive?.int != 0,
                                )
                            }
                        }
                    }
                }
                if (count == 0 && chans.isEmpty()) return null
                // Drop trailing empty channels (an 8-channel NVR with 5 cameras on 1-5 shows 5 tiles).
                val lastOnline = chans.filter { it.value.online }.keys.maxOrNull()
                val n = lastOnline ?: maxOf(count, chans.keys.maxOrNull() ?: 0)
                return Reolink.Info(model, n, chans.filterKeys { it <= n })
            } catch (e: Exception) {
                AppLog.i(TAG, "Reolink info failed: ${e.javaClass.simpleName}: ${e.message?.take(160)} at ${e.stackTrace.firstOrNull { it.className.contains("nvrview") }}")
                return null
            } finally {
                runCatching { reolinkPost("$base/api.cgi?cmd=Logout&token=$token", """[{"cmd":"Logout","action":0,"param":{}}]""") }
            }
        }
        return null
    }

    private fun reolinkPost(url: String, body: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        if (c is HttpsURLConnection) {
            // Recorders use self-signed certificates. Trust is limited to this one connection to the address the user typed.
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(null, arrayOf<TrustManager>(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }), null)
            c.sslSocketFactory = ctx.socketFactory
            c.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
        }
        c.connectTimeout = 3000; c.readTimeout = 5000
        c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(body.toByteArray()) }
        try {
            if (c.responseCode != 200) error("HTTP ${c.responseCode}")
            return c.inputStream.use { Safe.read(it, 1024 * 1024) }.decodeToString()
        } finally { c.disconnect() }
    }
}
