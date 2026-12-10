package io.github.codemastervy.nvrview.player

import android.util.Base64 as AndroidBase64
import java.util.concurrent.ConcurrentHashMap

/**
 * Rewrites a recorder's SDP (the stream description) into a form Media3 1.11 accepts.
 *
 * Every rule here is for a failure seen on real devices:
 *  - Line endings: Reolink sends "\n\r" (seen on an RLN36), BambuLab stray "\n" (androidx/media#2357).
 *  - H.264 without sprop-parameter-sets / profile-level-id, or with no fmtp line at all (Reolink B800 behind
 *    a Reolink NVR, PiPup#86; common on TVT/Hisilicon recorders that send SPS/PPS only inside the video).
 *    Media3 refuses these; the values are filled in from [VideoParams], read from the stream by [SpropProbe].
 *  - H.265 without sprop-vps/sps/pps: same thing.
 *  - "a=range:clock=…" absolute ranges (Hikvision, androidx/media#2322): replaced with npt.
 *  - Audio: AAC without "config" fails the whole stream, and some AAC streams buffer forever (androidx/media#893).
 *    Audio is removed when the camera's sound is off (the default), and broken AAC is always removed.
 *  - Metadata/application tracks (ONVIF analytics etc.) are never needed and are removed.
 */
object SdpFixer {
    /** Codec setup data for one stream, as base64 strings. */
    data class VideoParams(
        val codec: String,                 // "H264" or "H265"
        val sps: String, val pps: String,
        val vps: String? = null,
    )

    /** Learned params, keyed by [key] of the stream URL. */
    val learned = ConcurrentHashMap<String, VideoParams>()

    /** The last raw stream description seen per stream (for the diagnostic report), keyed by [key]. */
    val lastSdp = ConcurrentHashMap<String, String>()
    private const val MAX_SDP = 32

    fun recordSdp(key: String, sdp: String) {
        if (lastSdp.size >= MAX_SDP && !lastSdp.containsKey(key)) lastSdp.keys.firstOrNull()?.let { lastSdp.remove(it) }
        lastSdp[key] = sdp.take(4000)
    }

    /** host:port/path?query, without credentials, so Media3's request URL and ours match. */
    fun key(url: String): String {
        val noScheme = url.trim().substringAfter("://")
        val hostAndRest = noScheme.substringAfter('@', noScheme)
        val hostPort = hostAndRest.substringBefore('/').lowercase()
        val rest = hostAndRest.substring(hostPort.length).trimEnd('/')
        val withPort = if (hostPort.contains(':')) hostPort else "$hostPort:554"
        return withPort + rest
    }

    data class Result(val sdp: String, val changes: List<String>, val needsParams: Boolean)

    private class Media(val lines: MutableList<String>) {
        val m get() = lines.first()
        val kind get() = m.removePrefix("m=").substringBefore(' ').lowercase()
        val payload get() = m.split(Regex("\\s+")).getOrNull(3)
        fun rtpmap(): String? = payload?.let { pt -> lines.firstOrNull { it.startsWith("a=rtpmap:$pt ") || it.startsWith("a=rtpmap:$pt\t") } }
        val encoding get() = rtpmap()?.substringAfter(' ')?.trim()?.substringBefore('/')?.uppercase()
        fun fmtpIndex(): Int {
            val pt = payload ?: return -1
            val exact = lines.indexOfFirst { it.startsWith("a=fmtp:$pt ") || it == "a=fmtp:$pt" }
            if (exact >= 0) return exact
            // Some recorders (TVT/Provision H.265) tag the only fmtp line with a payload type that
            // differs from the m=/rtpmap format. Media3 keeps just the last fmtp line in a media block,
            // so a stray mismatched fmtp would clobber the one we add. Reuse it in place (rebuilt with the
            // real payload type) instead of inserting a duplicate.
            return lines.indexOfFirst { it.startsWith("a=fmtp:") }
        }
    }

    fun fix(sdp: String, stripAudio: Boolean, params: VideoParams?): Result {
        val changes = mutableListOf<String>()
        val raw = sdp.split(Regex("\r\n|\n\r|\n|\r"))
        if (raw.size > 1 && sdp.contains("\n\r") && !sdp.contains("\r\n\r")) changes += "line endings"
        val lines = raw.map { it.trimEnd() }.filter { it.isNotEmpty() }
        val session = mutableListOf<String>()
        val medias = mutableListOf<Media>()
        for (l in lines) {
            val line = if (l.startsWith("a=range:clock=")) { changes += "clock range"; "a=range:npt=now-" } else l
            if (line.startsWith("m=")) medias += Media(mutableListOf(line))
            else if (medias.isEmpty()) session += line else medias.last().lines += line
        }
        var needs = false
        val kept = medias.filter { md ->
            when {
                md.kind == "video" -> true
                md.kind == "audio" && stripAudio -> { changes += "audio removed (sound off)"; false }
                md.kind == "audio" && md.encoding == "MPEG4-GENERIC" && md.fmtpIndex().let { i -> i < 0 || !fmtpMap(md.lines[i]).containsKey("config") } -> {
                    changes += "broken AAC audio removed"; false
                }
                md.kind == "audio" -> true
                else -> { changes += "${md.kind} track removed"; false }
            }
        }
        for (md in kept.filter { it.kind == "video" }) {
            when (md.encoding) {
                "H264" -> needs = fixH264(md, params, changes) || needs
                "H265", "HEVC" -> needs = fixH265(md, params, changes) || needs
            }
        }
        val out = (session + kept.flatMap { it.lines }).joinToString("\r\n", postfix = "\r\n")
        return Result(out, changes.distinct(), needs)
    }

    /** True when the stream still lacks data Media3 needs (and no [params] were given). */
    private fun fixH264(md: Media, params: VideoParams?, changes: MutableList<String>): Boolean {
        val pt = md.payload ?: return false
        val i = md.fmtpIndex()
        val map = if (i >= 0) fmtpMap(md.lines[i]) else linkedMapOf()
        var changed = false
        var sprop = map["sprop-parameter-sets"]?.takeIf { it.isNotBlank() && it.contains(',') }
        if (sprop == null && params?.codec == "H264") { sprop = "${params.sps},${params.pps}"; changes += "H.264 setup data added"; changed = true }
        if (sprop == null) return true
        map["sprop-parameter-sets"] = sprop
        if (map["profile-level-id"].isNullOrBlank()) {
            profileLevelId(sprop.substringBefore(','))?.let { map["profile-level-id"] = it; changes += "profile-level-id added"; changed = true } ?: return true
        }
        if (!changed) return false
        val line = "a=fmtp:$pt " + map.entries.joinToString(";") { if (it.value.isEmpty()) it.key else "${it.key}=${it.value}" }
        if (i >= 0) md.lines[i] = line else {
            val r = md.lines.indexOfFirst { it.startsWith("a=rtpmap:$pt") }
            md.lines.add(if (r >= 0) r + 1 else md.lines.size, line)
        }
        return false
    }

    private fun fixH265(md: Media, params: VideoParams?, changes: MutableList<String>): Boolean {
        val pt = md.payload ?: return false
        val i = md.fmtpIndex()
        val map = if (i >= 0) fmtpMap(md.lines[i]) else linkedMapOf()
        val missing = listOf("sprop-vps", "sprop-sps", "sprop-pps").filter { map[it].isNullOrBlank() }
        if (missing.isNotEmpty()) {
            if (params?.codec != "H265" || params.vps == null) return true
            map["sprop-vps"] = params.vps; map["sprop-sps"] = params.sps; map["sprop-pps"] = params.pps
            changes += "H.265 setup data added"
        } else return false
        val line = "a=fmtp:$pt " + map.entries.joinToString(";") { if (it.value.isEmpty()) it.key else "${it.key}=${it.value}" }
        if (i >= 0) md.lines[i] = line else {
            val r = md.lines.indexOfFirst { it.startsWith("a=rtpmap:$pt") }
            md.lines.add(if (r >= 0) r + 1 else md.lines.size, line)
        }
        return false
    }

    fun fmtpMap(line: String): LinkedHashMap<String, String> {
        val body = line.substringAfter(' ', "")
        val m = linkedMapOf<String, String>()
        body.split(';').map { it.trim() }.filter { it.isNotEmpty() }.forEach { p ->
            m[p.substringBefore('=').trim()] = p.substringAfter('=', "").trim()
        }
        return m
    }

    /** profile-level-id = hex of SPS bytes 1..3 (after the NAL header). */
    fun profileLevelId(spsBase64: String): String? = runCatching {
        val b = decode(spsBase64)
        if (b.size < 4) null else "%02x%02x%02x".format(b[1].toInt() and 0xFF, b[2].toInt() and 0xFF, b[3].toInt() and 0xFF)
    }.getOrNull()

    private fun decode(s: String): ByteArray = try { java.util.Base64.getDecoder().decode(s.trim()) }
        catch (_: Throwable) { AndroidBase64.decode(s.trim(), AndroidBase64.DEFAULT) }

    fun encode(b: ByteArray): String = java.util.Base64.getEncoder().encodeToString(b)
}
