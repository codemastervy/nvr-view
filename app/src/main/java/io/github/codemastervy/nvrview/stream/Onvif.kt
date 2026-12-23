package io.github.codemastervy.nvrview.stream

import io.github.codemastervy.nvrview.util.limitedString
import io.github.codemastervy.nvrview.data.AppLog
import io.github.codemastervy.nvrview.data.NvrOps
import io.github.codemastervy.nvrview.model.AppConfig
import io.github.codemastervy.nvrview.model.Nvr
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

class OnvifException(val plain: String, msg: String) : Exception(msg)

/** ONVIF Profile S client: GetCapabilities → GetProfiles → GetStreamUri, WS-Security UsernameToken digest. */
class OnvifClient(
    private val host: String,
    private val port: Int,
    private val user: String,
    private val pass: String,
    private val http: OkHttpClient = defaultHttp,
) {
    data class Profile(
        val token: String,
        val name: String,
        val sourceToken: String,
        val encoding: String,
        val width: Int,
        val height: Int,
        var uri: String? = null,
    )

    private var clockOffsetMs = 0L
    private var useHttpDigest = false
    val deviceUrl = "http://$host:$port/onvif/device_service"

    fun syncClock() {
        runCatching {
            val doc = post(deviceUrl, "<tds:GetSystemDateAndTime/>", auth = false)
            val utc = doc.first("UTCDateTime") ?: return
            val d = utc.first("Date")!!; val t = utc.first("Time")!!
            val cal = java.util.Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                set(d.int("Year"), d.int("Month") - 1, d.int("Day"), t.int("Hour"), t.int("Minute"), t.int("Second"))
            }
            clockOffsetMs = cal.timeInMillis - System.currentTimeMillis()
        }
    }

    fun mediaUrl(): String {
        val doc = post(deviceUrl, "<tds:GetCapabilities><tds:Category>All</tds:Category></tds:GetCapabilities>")
        val media = doc.first("Media")?.first("XAddr")?.textContent?.trim()
        return fixHost(media ?: deviceUrl)
    }

    fun profiles(mediaUrl: String): List<Profile> {
        val doc = post(mediaUrl, "<trt:GetProfiles/>")
        return doc.all("Profiles").map { p ->
            val vsc = p.first("VideoSourceConfiguration")
            val enc = p.first("VideoEncoderConfiguration")
            val res = enc?.first("Resolution")
            Profile(
                token = p.getAttribute("token"),
                name = p.first("Name")?.textContent?.trim().orEmpty(),
                sourceToken = vsc?.first("SourceToken")?.textContent?.trim().orEmpty(),
                encoding = enc?.first("Encoding")?.textContent?.trim().orEmpty(),
                width = res?.int("Width") ?: 0,
                height = res?.int("Height") ?: 0,
            )
        }
    }

    fun streamUri(mediaUrl: String, profileToken: String): String {
        val body = """<trt:GetStreamUri><trt:StreamSetup><tt:Stream>RTP-Unicast</tt:Stream><tt:Transport><tt:Protocol>RTSP</tt:Protocol></tt:Transport></trt:StreamSetup><trt:ProfileToken>${xmlEscape(profileToken)}</trt:ProfileToken></trt:GetStreamUri>"""
        val doc = post(mediaUrl, body)
        val uri = doc.first("MediaUri")?.first("Uri")?.textContent?.trim()
            ?: throw OnvifException("The recorder didn't return a stream address.", "no Uri in GetStreamUriResponse")
        return fixHost(uri.replace("&amp;", "&"))
    }

    /** Devices sometimes report an internal/other IP; use the address we reached them on. */
    private fun fixHost(url: String): String = runCatching {
        val u = URI(url)
        if (u.host == null || u.host == host) url
        else URI(u.scheme, u.userInfo, host, u.port, u.path, u.query, u.fragment).toString()
    }.getOrDefault(url)

    // ---------- SOAP ----------
    private fun envelope(body: String, auth: Boolean): String {
        val header = if (auth && user.isNotEmpty()) securityHeader() else ""
        return """<?xml version="1.0" encoding="UTF-8"?><s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope" xmlns:tds="http://www.onvif.org/ver10/device/wsdl" xmlns:trt="http://www.onvif.org/ver10/media/wsdl" xmlns:tt="http://www.onvif.org/ver10/schema"><s:Header>$header</s:Header><s:Body>$body</s:Body></s:Envelope>"""
    }

    internal fun securityHeader(nonce: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }, created: String = isoNow()): String {
        val digest = passwordDigest(nonce, created, pass)
        val n64 = Base64.getEncoder().encodeToString(nonce)
        return """<wsse:Security s:mustUnderstand="1" xmlns:wsse="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd" xmlns:wsu="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-utility-1.0.xsd"><wsse:UsernameToken><wsse:Username>${xmlEscape(user)}</wsse:Username><wsse:Password Type="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0#PasswordDigest">$digest</wsse:Password><wsse:Nonce EncodingType="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-soap-message-security-1.0#Base64Binary">$n64</wsse:Nonce><wsu:Created>$created</wsu:Created></wsse:UsernameToken></wsse:Security>"""
    }

    private fun isoNow(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(System.currentTimeMillis() + clockOffsetMs))

    private fun post(url: String, body: String, auth: Boolean = true): org.w3c.dom.Document {
        val xml = envelope(body, auth && !useHttpDigest)
        val type = "application/soap+xml; charset=utf-8".toMediaType()
        var req = Request.Builder().url(url).post(xml.toRequestBody(type)).build()
        var resp = http.newCall(req).execute()
        if (resp.code == 401 && auth && user.isNotEmpty()) {
            val challenges = resp.headers("WWW-Authenticate")
            resp.close()
            val path = URI(url).rawPath.ifEmpty { "/" }
            val header = RtspProbe.buildAuth(challenges, user, pass, "POST", path)
                ?: throw OnvifException(ErrorText.AUTH, "401 without usable challenge")
            useHttpDigest = true
            req = Request.Builder().url(url).header("Authorization", header).post(envelope(body, true).toRequestBody(type)).build()
            resp = http.newCall(req).execute()
        }
        resp.use { r ->
            val text = r.body.limitedString()
            if (r.code == 401) throw OnvifException(ErrorText.AUTH, "HTTP 401")
            val doc = parse(text)
            doc.documentElement.first("Fault")?.let { f ->
                val reason = f.textContent.replace(Regex("\\s+"), " ").trim()
                if (AUTH_FAULT.containsMatchIn(reason))
                    throw OnvifException(ErrorText.AUTH, "SOAP fault: $reason")
                throw OnvifException("The recorder refused the ONVIF request.", "SOAP fault: $reason")
            }
            if (!r.isSuccessful) throw OnvifException("The recorder's ONVIF service answered with error ${r.code}.", "HTTP ${r.code}")
            return doc
        }
    }

    companion object {
        // Not simply "auth": a fault that mentions an author or "authority" isn't about the password.
        private val AUTH_FAULT = Regex("not\\s*authori[sz]ed|unauthori[sz]ed|authenticat|failedauth|invalid\\s+(username|password|security)", RegexOption.IGNORE_CASE)

        val defaultHttp: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()

        fun passwordDigest(nonce: ByteArray, created: String, password: String): String {
            val sha = MessageDigest.getInstance("SHA-1")
            sha.update(nonce); sha.update(created.toByteArray()); sha.update(password.toByteArray())
            return Base64.getEncoder().encodeToString(sha.digest())
        }

        fun xmlEscape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

        /** ONVIF answers never carry a DOCTYPE; one can only be there to pull in files or blow up in memory. */
        fun parse(text: String): org.w3c.dom.Document {
            if (text.contains("<!DOCTYPE", true) || text.contains("<!ENTITY", true)) throw org.xml.sax.SAXException("DOCTYPE not allowed")
            return DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true; isExpandEntityReferences = false }
                .newDocumentBuilder().parse(text.byteInputStream())
        }
    }
}

private fun Node.children(): List<Element> = buildList {
    val nl = childNodes
    for (i in 0 until nl.length) (nl.item(i) as? Element)?.let { add(it) }
}

private fun Node.descendants(): Sequence<Element> = sequence {
    for (c in children()) { yield(c); yieldAll(c.descendants()) }
}

private fun Element.ln() = localName ?: nodeName.substringAfter(':')
private fun Node.first(name: String): Element? = descendants().firstOrNull { it.ln() == name }
private fun Node.all(name: String): List<Element> = descendants().filter { it.ln() == name }.toList()
private fun org.w3c.dom.Document.first(name: String) = documentElement.first(name)
private fun org.w3c.dom.Document.all(name: String) = documentElement.all(name)
private fun Element.int(name: String) = first(name)?.textContent?.trim()?.toIntOrNull() ?: 0

object Onvif {
    data class Channel(val sourceToken: String, val main: OnvifClient.Profile, val sub: OnvifClient.Profile?)

    /** Groups profiles into cameras; highest resolution is main, next is sub.
     *  Prefers the recorder's channel id in the stream URL: TVT/Provision expose a camera's
     *  main and sub as separate ONVIF "sources" (different source tokens), which would otherwise
     *  split one camera into two tiles. Falls back to the video source token (Reolink and most others). */
    fun channels(profiles: List<OnvifClient.Profile>): List<Channel> =
        profiles.groupBy { chIdOf(it.uri) ?: it.sourceToken.ifEmpty { it.token } }.entries
            .sortedBy { it.key.toIntOrNull() ?: Int.MAX_VALUE }
            .map { (src, ps) ->
                val sorted = ps.sortedByDescending { it.width * it.height }
                Channel(src, sorted.first(), sorted.getOrNull(1))
            }

    private fun chIdOf(uri: String?): String? =
        uri?.let { Regex("chID=(\\d+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.getOrNull(1) }

    /** We always stream over TCP (RTSP interleaved); ask the recorder for TCP too, so a
     *  linkType=udp hint in the URL doesn't fight the transport we set up. */
    private fun forceTcp(uri: String) = uri.replace(Regex("linkType=udp", RegexOption.IGNORE_CASE), "linkType=tcp")

    fun stripCredentials(uri: String) = uri.replaceFirst(Regex("""^(rtsp://)[^@/]*@""", RegexOption.IGNORE_CASE), "$1")

    fun discover(nvr: Nvr, password: String): List<Channel> {
        val c = OnvifClient(nvr.host, nvr.onvifPort, nvr.username, password)
        AppLog.i("ONVIF", "Discovering ${c.deviceUrl}")
        c.syncClock()
        val media = c.mediaUrl()
        val profiles = c.profiles(media)
        if (profiles.isEmpty()) throw OnvifException("The recorder reported no video profiles.", "GetProfiles empty")
        // Fetch every profile's stream address first, so channels() can group by the channel id in the URL.
        for (p in profiles) {
            p.uri = runCatching { forceTcp(stripCredentials(c.streamUri(media, p.token))) }.getOrNull()
        }
        val chans = channels(profiles)
        for (ch in chans) {
            AppLog.i("ONVIF", "Channel ${ch.sourceToken}: main ${ch.main.width}x${ch.main.height} ${ch.main.encoding} ${ch.main.uri}; sub ${ch.sub?.let { "${it.width}x${it.height} ${it.encoding} ${it.uri}" }}")
        }
        return chans
    }

    fun discoverInto(cfg: AppConfig, nvr: Nvr, password: String): Result<Pair<AppConfig, String>> = runCatching {
        val chans = discover(nvr, password)
        val updatedNvr = nvr.copy(channels = chans.size)
        var c = NvrOps.syncCameras(cfg.copy(nvrs = cfg.nvrs.map { if (it.id == nvr.id) updatedNvr else it }), updatedNvr)
        c = c.copy(cameras = c.cameras.map { cam ->
            if (cam.nvrId != nvr.id) cam else {
                val ch = chans.getOrNull(cam.channel - 1)
                cam.copy(onvifMainUri = ch?.main?.uri, onvifSubUri = ch?.sub?.uri ?: ch?.main?.uri)
            }
        })
        val codecs = chans.map { it.main.encoding }.distinct().joinToString("/")
        c to "Found ${chans.size} camera(s) over ONVIF ($codecs). Stream addresses filled in."
    }.onFailure { AppLog.e("ONVIF", "Discovery failed for ${nvr.host}:${nvr.onvifPort}", it) }

    fun plainError(t: Throwable): String = when (t) {
        is OnvifException -> t.plain
        is UnknownHostException -> ErrorText.unknownHost(t.message ?: "host")
        is ConnectException -> "Nothing answered on the ONVIF port. Check the ONVIF port and that ONVIF is switched on in the recorder."
        is SocketTimeoutException -> "The recorder didn't answer the ONVIF request in time."
        is org.xml.sax.SAXException -> "The recorder's answer wasn't ONVIF. Check the ONVIF port."
        else -> "ONVIF discovery failed (${t.javaClass.simpleName})."
    }
}
