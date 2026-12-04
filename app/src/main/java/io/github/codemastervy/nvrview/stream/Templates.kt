package io.github.codemastervy.nvrview.stream

import io.github.codemastervy.nvrview.model.Brand
import io.github.codemastervy.nvrview.model.Camera
import io.github.codemastervy.nvrview.model.Nvr
import io.github.codemastervy.nvrview.model.StreamKind
import java.net.URLEncoder

/**
 * A selectable URL preset. Placeholders:
 *  {user} {pass}  URL-encoded credentials
 *  {ip} {port}    host and RTSP port
 *  {ch}           channel, 1-based (1, 2, ... 12)
 *  {ch2}          channel, 2-digit 1-based (01, 02, ... 12)
 *  {ch0}          channel, 0-based (0, 1, ...)
 *  {stream}       "main" / "sub"
 *  {streamnum}    1 = main, 2 = sub
 *  {stream0}      0 = main, 1 = sub
 */
data class Preset(
    val id: String,
    val brand: Brand,
    val label: String,
    val main: String,
    val sub: String,
    val note: String,
    val rtspPort: Int = 554,
    val onvifPort: Int = 80,
    /** True when the URL points at one camera (add it as a 1-channel device with the camera's IP). */
    val cameraDirect: Boolean = false,
)

object Presets {
    private const val CRED = "rtsp://{user}:{pass}@{ip}:{port}"

    val all: List<Preset> = listOf(
        // ---- Reolink (tested) ----
        Preset("reolink-preview", Brand.REOLINK, "Reolink NVR (official)",
            "$CRED/Preview_{ch2}_main", "$CRED/Preview_{ch2}_sub",
            "Reolink support article 900000630706. Channels are 2-digit, from 01.", onvifPort = 8000),
        Preset("reolink-h264preview", Brand.REOLINK, "Reolink (older h264Preview)",
            "$CRED/h264Preview_{ch2}_main", "$CRED/h264Preview_{ch2}_sub",
            "Older firmware / community form.", onvifPort = 8000),
        Preset("reolink-h265preview", Brand.REOLINK, "Reolink 4K (h265Preview)",
            "$CRED/h265Preview_{ch2}_main", "$CRED/h264Preview_{ch2}_sub",
            "Some 4K Reolink cameras stream the main stream as H.265 only.", onvifPort = 8000),

        // ---- Provision-ISR NVR (Ossia / TVT-based firmware) ----
        Preset("provision-chid-tcp", Brand.PROVISION, "Provision NVR: chID (recommended)",
            "$CRED/chID={ch}&streamType=main&linkType=tcp", "$CRED/chID={ch}&streamType=sub&linkType=tcp",
            "chID is 1-based. From the Provision-ISR NVR HTTP API guide and field reports. Try this first."),
        Preset("provision-chid", Brand.PROVISION, "Provision NVR: chID (no linkType)",
            "$CRED/chID={ch}&streamType=main", "$CRED/chID={ch}&streamType=sub",
            "Same as above without linkType."),
        Preset("provision-chid-query", Brand.PROVISION, "Provision NVR: ?chID query form",
            "$CRED?chID={ch}&streamType=main", "$CRED?chID={ch}&streamType=sub",
            "Form written in the Provision-ISR API guide (rtsp://host:port?chID=..&streamType=..)."),
        Preset("provision-chid2", Brand.PROVISION, "Provision NVR: chID 2-digit",
            "$CRED/chID={ch2}&streamType=main&linkType=tcp", "$CRED/chID={ch2}&streamType=sub&linkType=tcp",
            "Variant in case the firmware wants 01, 02, ..."),
        Preset("provision-streaming-channels", Brand.PROVISION, "Provision NVR: /Streaming/channels",
            "$CRED/Streaming/channels/{ch}01", "$CRED/Streaming/channels/{ch}02",
            "Hikvision-style path used by some rebadged recorders (101 = ch1 main, 102 = ch1 sub)."),
        Preset("provision-cam-profile", Brand.PROVISION, "Provision camera direct: /profile1 + /profile2",
            "$CRED/profile1", "$CRED/profile2",
            "Fallback: connect to each camera's own IP (camera username/password). profile1 = main.", cameraDirect = true),
        Preset("provision-cam-profile3", Brand.PROVISION, "Provision camera direct: /profile1 + /profile3",
            "$CRED/profile1", "$CRED/profile3",
            "Some Provision cameras list /profile3 as their second stream.", cameraDirect = true),
        Preset("provision-cam-11", Brand.PROVISION, "Provision camera direct: /11 + /12",
            "$CRED/11", "$CRED/12",
            "Seen on DI-350IP5S28-style cameras.", cameraDirect = true),
        Preset("provision-cam-av0", Brand.PROVISION, "Provision older camera: /tcp/av0_0 (port 10554)",
            "rtsp://{user}:{pass}@{ip}:{port}/tcp/av0_0", "rtsp://{user}:{pass}@{ip}:{port}/tcp/av0_1",
            "Older PT/PV models. Usually RTSP port 10554.", rtspPort = 10554, cameraDirect = true),

        // ---- Generic ----
        Preset("generic-custom", Brand.GENERIC, "Custom (type your own)", "", "",
            "Enter your own URL using the placeholders."),
        Preset("generic-hikvision", Brand.GENERIC, "Hikvision-style /Streaming/Channels",
            "$CRED/Streaming/Channels/{ch}01", "$CRED/Streaming/Channels/{ch}02", "Hikvision and many OEMs."),
        Preset("generic-dahua", Brand.GENERIC, "Dahua-style cam/realmonitor",
            "$CRED/cam/realmonitor?channel={ch}&subtype=0", "$CRED/cam/realmonitor?channel={ch}&subtype=1",
            "Dahua and many OEMs."),
        Preset("onvif", Brand.ONVIF, "ONVIF discovery (fills each camera's URL)", "", "",
            "Press \"Discover via ONVIF\" after saving. URLs come from the device."),
    )

    fun forBrand(b: Brand) = all.filter { it.brand == b }
    fun byId(id: String) = all.firstOrNull { it.id == id }
    fun defaultFor(b: Brand): Preset = forBrand(b).first()
}

object UrlBuilder {
    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun render(template: String, nvr: Nvr, password: String, channel: Int, kind: StreamKind): String =
        template
            .replace("{user}", enc(nvr.username))
            .replace("{pass}", enc(password))
            .replace("{ip}", nvr.host.trim())
            .replace("{port}", nvr.rtspPort.toString())
            .replace("{ch2}", channel.toString().padStart(2, '0'))
            .replace("{ch0}", (channel - 1).toString())
            .replace("{ch}", channel.toString())
            .replace("{streamnum}", if (kind == StreamKind.MAIN) "1" else "2")
            .replace("{stream0}", if (kind == StreamKind.MAIN) "0" else "1")
            .replace("{stream}", if (kind == StreamKind.MAIN) "main" else "sub")

    /** Adds credentials to an ONVIF-returned URI that has none. */
    fun withCredentials(uri: String, user: String, password: String): String {
        if (user.isEmpty() || !uri.startsWith("rtsp://", true)) return uri
        val rest = uri.substring(7)
        val hostPart = rest.substringBefore('/')
        if (hostPart.contains('@')) return uri
        return "rtsp://${enc(user)}:${enc(password)}@$rest"
    }

    fun forCamera(nvr: Nvr, cam: Camera, password: String, kind: StreamKind): String? {
        val onvif = if (kind == StreamKind.MAIN) cam.onvifMainUri else cam.onvifSubUri ?: cam.onvifMainUri
        if (!onvif.isNullOrBlank()) return withCredentials(onvif, nvr.username, password)
        val t = if (kind == StreamKind.MAIN) nvr.mainTemplate else nvr.subTemplate.ifBlank { nvr.mainTemplate }
        if (t.isBlank()) return null
        return render(t, nvr, password, cam.channel, kind)
    }
}
