package io.github.codemastervy.nvrview.stream

import java.io.BufferedInputStream
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.net.UnknownHostException
import java.security.MessageDigest

/**
 * Minimal RTSP DESCRIBE client: checks reachability, credentials and path, and reads the codec
 * from the SDP. Used by the Test button, background health checks and diagnostics. No media.
 */
object RtspProbe {
    data class Result(
        val ok: Boolean,
        val status: Int = 0,
        val message: String,
        val codec: String? = null,
        val sdp: String? = null,
        val millis: Long = 0,
    )

    fun describe(url: String, timeoutMs: Int = 4000): Result {
        val start = System.currentTimeMillis()
        val uri = try { URI(url) } catch (e: Exception) {
            return Result(false, message = ErrorText.BAD_URL)
        }
        val host = uri.host ?: return Result(false, message = ErrorText.BAD_URL)
        val port = if (uri.port > 0) uri.port else 554
        if (port > 65535) return Result(false, message = ErrorText.BAD_URL)
        val (user, pass) = credentials(uri)
        // Request URL without credentials.
        val reqUrl = url.replaceFirst(Regex("""^rtsp://[^@/]*@""", RegexOption.IGNORE_CASE), "rtsp://")
        try {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
                s.soTimeout = timeoutMs
                val input = BufferedInputStream(s.getInputStream())
                val out = s.getOutputStream()
                var cseq = 1
                var auth: String? = null
                repeat(3) {
                    val req = buildString {
                        append("DESCRIBE $reqUrl RTSP/1.0\r\n")
                        append("CSeq: ${cseq++}\r\n")
                        append("Accept: application/sdp\r\n")
                        append("User-Agent: NVRView\r\n")
                        if (auth != null) append("Authorization: $auth\r\n")
                        append("\r\n")
                    }
                    out.write(req.toByteArray()); out.flush()
                    val resp = readResponse(input)
                    when (resp.status) {
                        200 -> {
                            val codec = codecFromSdp(resp.body)
                            return Result(true, 200, "OK", codec, resp.body, System.currentTimeMillis() - start)
                        }
                        401 -> {
                            if (auth != null || user.isEmpty()) return Result(false, 401, ErrorText.AUTH)
                            val challenge = resp.headers.filter { it.first.equals("WWW-Authenticate", true) }.map { it.second }
                            auth = buildAuth(challenge, user, pass, "DESCRIBE", reqUrl)
                                ?: return Result(false, 401, ErrorText.AUTH)
                        }
                        else -> return Result(false, resp.status, ErrorText.forRtspStatus(resp.status))
                    }
                }
                return Result(false, 401, ErrorText.AUTH)
            }
        } catch (e: UnknownHostException) {
            return Result(false, message = ErrorText.unknownHost(host))
        } catch (e: ConnectException) {
            return Result(false, message = ErrorText.refused(host, port))
        } catch (e: NoRouteToHostException) {
            return Result(false, message = ErrorText.unreachable(host))
        } catch (e: SocketTimeoutException) {
            return Result(false, message = ErrorText.timeout(host, port))
        } catch (e: IOException) {
            return Result(false, message = ErrorText.network(e.message))
        } catch (e: IllegalArgumentException) {   // e.g. a stray % in a typed address
            return Result(false, message = ErrorText.BAD_URL)
        }
    }

    /** The login in the address. A "+" is a plain plus here (URLDecoder would make it a space). */
    fun credentials(uri: URI): Pair<String, String> {
        fun dec(s: String) = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)
        return uri.rawUserInfo?.let { dec(it.substringBefore(':')) to dec(it.substringAfter(':', "")) } ?: ("" to "")
    }

    /** Plain TCP reachability check of host:port. */
    fun reachable(host: String, port: Int, timeoutMs: Int = 2500): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs); true }
    } catch (_: Exception) { false }

    private const val MAX_LINE = 8 * 1024
    private const val MAX_BODY = 256 * 1024

    private class Resp(val status: Int, val headers: List<Pair<String, String>>, val body: String)

    private fun readLine(inp: BufferedInputStream): String {
        val sb = StringBuilder()
        while (true) {
            val b = inp.read()
            if (b < 0) { if (sb.isEmpty()) throw IOException("Connection closed by device"); break }
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > MAX_LINE) throw IOException("The answer wasn't RTSP")
        }
        return sb.toString()
    }

    private fun readResponse(inp: BufferedInputStream): Resp {
        var statusLine = readLine(inp)
        while (statusLine.isBlank()) statusLine = readLine(inp)
        if (!statusLine.startsWith("RTSP/")) throw IOException("Not an RTSP server (got \"${statusLine.take(40)}\")")
        val status = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
        val headers = mutableListOf<Pair<String, String>>()
        while (true) {
            val l = readLine(inp)
            if (l.isEmpty()) break
            if (headers.size >= 100) throw IOException("The answer wasn't RTSP")
            val i = l.indexOf(':')
            if (i > 0) headers += l.substring(0, i).trim() to l.substring(i + 1).trim()
        }
        val len = headers.firstOrNull { it.first.equals("Content-Length", true) }?.second?.trim()?.toIntOrNull() ?: 0
        if (len !in 0..MAX_BODY) throw IOException("The answer was too large")
        val body = ByteArray(len)
        var read = 0
        while (read < len) {
            val n = inp.read(body, read, len - read)
            if (n < 0) break
            read += n
        }
        return Resp(status, headers, String(body, 0, read))
    }

    /**
     * The Authorization header for the best challenge offered. Newer recorders offer SHA-256 as well as MD5;
     * MD5 is picked when it is there because every recorder's MD5 is known to work.
     */
    fun buildAuth(challenges: List<String>, user: String, pass: String, method: String, uri: String): String? {
        val digests = challenges.filter { it.trimStart().startsWith("Digest", true) }.map { parseParams(it.trimStart().substringAfter(' ')) }
        fun algo(p: Map<String, String>) = p["algorithm"]?.uppercase() ?: "MD5"
        val p = digests.firstOrNull { algo(it) == "MD5" } ?: digests.firstOrNull { algo(it) in setOf("SHA-256", "MD5-SESS", "SHA-256-SESS") }
        if (p != null) {
            val algorithm = algo(p)
            val hash: (String) -> String = { hex(if (algorithm.startsWith("SHA-256")) "SHA-256" else "MD5", it) }
            val realm = p["realm"] ?: ""
            val nonce = p["nonce"] ?: ""
            val cnonce = ByteArray(8).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
            val ha1 = hash("$user:$realm:$pass").let { if (algorithm.endsWith("-SESS")) hash("$it:$nonce:$cnonce") else it }
            val ha2 = hash("$method:$uri")
            val qop = p["qop"]?.split(',')?.map { it.trim() }?.firstOrNull { it == "auth" }
            val nc = "00000001"
            val response = if (qop != null) hash("$ha1:$nonce:$nc:$cnonce:$qop:$ha2") else hash("$ha1:$nonce:$ha2")
            return "Digest username=\"${quoted(user)}\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", response=\"$response\"" +
                (if (p.containsKey("algorithm")) ", algorithm=${p["algorithm"]}" else "") +
                (if (qop != null) ", qop=$qop, nc=$nc" else "") +
                (if (qop != null || algorithm.endsWith("-SESS")) ", cnonce=\"$cnonce\"" else "") +
                (p["opaque"]?.let { ", opaque=\"$it\"" } ?: "")
        }
        if (challenges.any { it.trimStart().startsWith("Basic", true) }) {
            return "Basic " + java.util.Base64.getEncoder().encodeToString("$user:$pass".toByteArray())
        }
        return null
    }

    /** A quote or line break in a username must not end the header early. */
    private fun quoted(s: String) = s.filter { it >= ' ' }.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun hex(algorithm: String, s: String): String =
        MessageDigest.getInstance(algorithm).digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    fun parseParams(s: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        Regex("""([\w-]+)\s*=\s*(?:"([^"]*)"|([^,\s]*))""").findAll(s).forEach {
            out[it.groupValues[1].lowercase()] = it.groupValues[2].ifEmpty { it.groupValues[3] }
        }
        return out
    }

    fun md5(s: String): String = hex("MD5", s)

    fun codecFromSdp(sdp: String): String? {
        var inVideo = false
        for (line in sdp.lines()) {
            if (line.startsWith("m=")) inVideo = line.startsWith("m=video")
            if (inVideo && line.startsWith("a=rtpmap:")) {
                val enc = line.substringAfter(' ').substringBefore('/')
                return when (enc.uppercase()) {
                    "H264" -> "H.264"
                    "H265", "HEVC" -> "H.265"
                    "JPEG" -> "MJPEG"
                    else -> enc
                }
            }
        }
        return null
    }
}
