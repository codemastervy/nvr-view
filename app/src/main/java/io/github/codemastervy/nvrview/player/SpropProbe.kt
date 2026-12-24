package io.github.codemastervy.nvrview.player

import io.github.codemastervy.nvrview.data.AppLog
import io.github.codemastervy.nvrview.stream.RtspProbe
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI

/**
 * Reads a stream's codec setup data (H.264 SPS/PPS, H.265 VPS/SPS/PPS) from the video itself, for recorders
 * that leave it out of the SDP. Plays the video track over RTSP/TCP for up to a few seconds, then tears down.
 */
object SpropProbe {
    private const val TAG = "Sprop"
    private const val MAX_NAL = 64 * 1024   // setup data is a few hundred bytes; picture data isn't kept

    /** The video section of [sdp] lacks setup data Media3 needs. */
    fun needed(sdp: String?): Boolean = sdp != null && SdpFixer.fix(sdp, stripAudio = true, params = null).needsParams

    fun fetch(url: String, timeoutMs: Int = 6000): SdpFixer.VideoParams? = runCatching {
        val u = URI(url)
        val host = u.host ?: return null
        val port = if (u.port > 0) u.port else 554
        val (user, pass) = RtspProbe.credentials(u)
        val base = url.replaceFirst(Regex("""^rtsp://[^@/]*@""", RegexOption.IGNORE_CASE), "rtsp://")
        Socket().use { s ->
            s.connect(InetSocketAddress(host, port), 3000)
            s.soTimeout = 3000
            val c = Conn(s, BufferedInputStream(s.getInputStream()), user, pass)
            val d = c.request("DESCRIBE", base, "Accept: application/sdp\r\n")
            if (d.status != 200) return null
            val sdp = d.body
            val video = sdp.split(Regex("\r\n|\n\r|\n|\r")).map { it.trim() }.let { lines ->
                val start = lines.indexOfFirst { it.startsWith("m=video") }
                if (start < 0) return null
                lines.drop(start).takeWhile { it == lines[start] || !it.startsWith("m=") }
            }
            val pt = video.first().split(Regex("\\s+")).getOrNull(3)
            val codec = video.firstOrNull { it.startsWith("a=rtpmap:$pt ") }?.substringAfter(' ')?.substringBefore('/')?.uppercase() ?: "H264"
            val control = video.firstOrNull { it.startsWith("a=control:") }?.removePrefix("a=control:")?.trim() ?: "*"
            val contentBase = d.header("Content-Base") ?: d.header("Content-Location") ?: base
            val trackUrl = when {
                control.startsWith("rtsp://", true) && URI(control).host.equals(host, true) -> control
                control == "*" -> contentBase
                else -> contentBase.trimEnd('/') + "/" + control
            }
            val setup = c.request("SETUP", trackUrl, "Transport: RTP/AVP/TCP;unicast;interleaved=0-1\r\n")
            if (setup.status != 200) return null
            val session = setup.header("Session")?.substringBefore(';')?.trim() ?: return null
            c.send("PLAY", contentBase, "Session: $session\r\nRange: npt=0.000-\r\n")
            val nals = NalCollector(codec == "H265" || codec == "HEVC")
            val end = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < end && !nals.complete()) {
                val first = c.inp.read()
                if (first < 0) break
                if (first == '$'.code) {
                    val ch = c.inp.read(); val len = (c.inp.read() shl 8) or c.inp.read()
                    val pkt = c.readN(len)
                    if (ch == 0) nals.rtp(pkt)
                } else c.readMessage(first)   // the PLAY reply or anything else
            }
            runCatching { c.send("TEARDOWN", contentBase, "Session: $session\r\n") }
            val p = nals.params()
            AppLog.i(TAG, "Setup data from the stream: ${if (p == null) "not found" else "found ($codec)"}")
            p
        }
    }.onFailure { AppLog.w(TAG, "Couldn't read setup data: ${it.javaClass.simpleName}") }.getOrNull()

    private class Resp(val status: Int, val headers: List<Pair<String, String>>, val body: String) {
        fun header(n: String) = headers.firstOrNull { it.first.equals(n, true) }?.second
    }

    private class Conn(val s: Socket, val inp: BufferedInputStream, val user: String, val pass: String) {
        var cseq = 1
        var challenges: List<String> = emptyList()

        fun send(method: String, url: String, extra: String) {
            val auth = if (challenges.isNotEmpty()) RtspProbe.buildAuth(challenges, user, pass, method, url) else null
            val req = "$method $url RTSP/1.0\r\nCSeq: ${cseq++}\r\nUser-Agent: NVRView\r\n$extra" +
                (if (auth != null) "Authorization: $auth\r\n" else "") + "\r\n"
            s.getOutputStream().write(req.toByteArray()); s.getOutputStream().flush()
        }

        fun request(method: String, url: String, extra: String): Resp {
            repeat(2) {
                send(method, url, extra)
                var r = readReply()
                if (r.status == 401 && user.isNotEmpty()) {
                    challenges = r.headers.filter { it.first.equals("WWW-Authenticate", true) }.map { it.second }
                    send(method, url, extra); r = readReply()
                }
                if (r.status != 401) return r
            }
            return Resp(401, emptyList(), "")
        }

        /** Skips interleaved data until an RTSP reply arrives. */
        fun readReply(): Resp {
            while (true) {
                val first = inp.read()
                if (first < 0) return Resp(0, emptyList(), "")
                if (first == '$'.code) { inp.read(); val len = (inp.read() shl 8) or inp.read(); readN(len); continue }
                return readMessage(first)
            }
        }

        fun readMessage(first: Int): Resp {
            val head = ByteArrayOutputStream(); head.write(first)
            var last = first
            while (true) {
                val c = inp.read(); if (c < 0) break
                head.write(c); last = (last shl 8) or c
                if (last == 0x0D0A0D0A || head.size() > 65536) break
            }
            val lines = head.toString("ISO-8859-1").split("\r\n")
            val status = lines.first().split(' ').getOrNull(1)?.toIntOrNull() ?: 0
            val headers = lines.drop(1).filter { it.contains(':') }.map { it.substringBefore(':').trim() to it.substringAfter(':').trim() }
            val len = headers.firstOrNull { it.first.equals("Content-Length", true) }?.second?.toIntOrNull() ?: 0
            val body = if (len in 1..1_000_000) String(readN(len), Charsets.ISO_8859_1) else ""
            return Resp(status, headers, body)
        }

        fun readN(n: Int): ByteArray {
            val b = ByteArray(n); var got = 0
            while (got < n) { val r = inp.read(b, got, n - got); if (r < 0) break; got += r }
            return b
        }
    }

    /** Pulls parameter-set NAL units out of RTP payloads (single NAL, STAP-A / AP, FU-A / FU). */
    class NalCollector(private val hevc: Boolean) {
        private var vps: ByteArray? = null
        private var sps: ByteArray? = null
        private var pps: ByteArray? = null
        private var fu: ByteArrayOutputStream? = null

        fun complete() = sps != null && pps != null && (!hevc || vps != null)

        fun params(): SdpFixer.VideoParams? = if (!complete()) null else SdpFixer.VideoParams(
            if (hevc) "H265" else "H264", SdpFixer.encode(sps!!), SdpFixer.encode(pps!!), vps?.let { SdpFixer.encode(it) })

        fun rtp(pkt: ByteArray) {
            if (pkt.size < 12) return
            val cc = pkt[0].toInt() and 0x0F
            val ext = (pkt[0].toInt() and 0x10) != 0
            var off = 12 + cc * 4
            if (ext && pkt.size >= off + 4) off += 4 + (((pkt[off + 2].toInt() and 0xFF) shl 8) or (pkt[off + 3].toInt() and 0xFF)) * 4
            val padded = (pkt[0].toInt() and 0x20) != 0
            val end = pkt.size - if (padded) (pkt.last().toInt() and 0xFF) else 0
            if (off >= end) return
            payload(pkt.copyOfRange(off, end))
        }

        fun payload(p: ByteArray) = if (hevc) h265(p) else h264(p)

        private fun h264(p: ByteArray) {
            when (val t = p[0].toInt() and 0x1F) {
                24 -> aggregated(p, 1)
                28 -> if (p.size > 2) {
                    val start = (p[1].toInt() and 0x80) != 0; val endBit = (p[1].toInt() and 0x40) != 0
                    if (start) fu = ByteArrayOutputStream().apply { write((p[0].toInt() and 0xE0) or (p[1].toInt() and 0x1F)) }
                    fu?.takeIf { it.size() < MAX_NAL }?.write(p, 2, p.size - 2)
                    if (endBit) { fu?.toByteArray()?.let { nal(it) }; fu = null }
                }
                else -> if (t in 1..23) nal(p)
            }
        }

        private fun h265(p: ByteArray) {
            if (p.size < 3) return
            when ((p[0].toInt() shr 1) and 0x3F) {
                48 -> aggregated(p, 2)
                49 -> {
                    val start = (p[2].toInt() and 0x80) != 0; val endBit = (p[2].toInt() and 0x40) != 0
                    val type = p[2].toInt() and 0x3F
                    if (start) fu = ByteArrayOutputStream().apply { write((p[0].toInt() and 0x81) or (type shl 1)); write(p[1].toInt()) }
                    fu?.takeIf { it.size() < MAX_NAL }?.write(p, 3, p.size - 3)
                    if (endBit) { fu?.toByteArray()?.let { nal(it) }; fu = null }
                }
                else -> nal(p)
            }
        }

        private fun aggregated(p: ByteArray, headerLen: Int) {
            var i = headerLen
            while (i + 2 <= p.size) {
                val n = ((p[i].toInt() and 0xFF) shl 8) or (p[i + 1].toInt() and 0xFF)
                i += 2
                if (n <= 0 || i + n > p.size) break
                nal(p.copyOfRange(i, i + n)); i += n
            }
        }

        fun nal(n: ByteArray) {
            if (n.isEmpty()) return
            if (hevc) when ((n[0].toInt() shr 1) and 0x3F) { 32 -> vps = n; 33 -> sps = n; 34 -> pps = n }
            else when (n[0].toInt() and 0x1F) { 7 -> sps = n; 8 -> pps = n }
        }
    }
}
