package io.github.codemastervy.nvrview.model

import kotlinx.serialization.Serializable

@Serializable
enum class Brand(val label: String) {
    REOLINK("Reolink"),
    PROVISION("Provision-ISR"),
    GENERIC("Generic RTSP"),
    ONVIF("ONVIF (auto-discover)"),
}

@Serializable
enum class StreamKind { MAIN, SUB }

/** Per-camera override of which stream is used. AUTO = sub in grid, main full-screen. */
@Serializable
enum class Quality(val label: String) { AUTO("Auto"), MAIN("Always main"), SUB("Always sub") }

@Serializable
enum class Transport(val label: String) { TCP("TCP (reliable)"), UDP("UDP") }

@Serializable
data class Nvr(
    val id: String,
    val name: String,
    val brand: Brand = Brand.REOLINK,
    val host: String = "",
    val rtspPort: Int = 554,
    val onvifPort: Int = 8000,
    val username: String = "admin",
    /** Android-Keystore encrypted, base64. Never plaintext; never in remote config / exports. */
    val passwordEnc: String = "",
    val channels: Int = 1,
    val presetId: String = "",
    val mainTemplate: String = "",
    val subTemplate: String = "",
    val wolEnabled: Boolean = false,
    val mac: String = "",
)

@Serializable
data class Camera(
    val id: String,
    val nvrId: String,
    /** 1-based channel number. */
    val channel: Int,
    val name: String,
    val hidden: Boolean = false,
    val order: Int = 0,
    val groupId: String? = null,
    val favourite: Boolean = false,
    val audio: Boolean = false,
    val quality: Quality = Quality.AUTO,
    val transport: Transport = Transport.TCP,
    /** Filled by ONVIF discovery; used instead of the NVR template when set. Without credentials. */
    val onvifMainUri: String? = null,
    val onvifSubUri: String? = null,
)

@Serializable
data class Group(val id: String, val name: String, val order: Int = 0)

@Serializable
data class LayoutPreset(
    val id: String,
    val name: String,
    /** Explicit cameras in order; empty means "all visible cameras" (optionally of [groupId]). */
    val cameraIds: List<String> = emptyList(),
    val groupId: String? = null,
)

@Serializable
data class Settings(
    /** "all", "favourites", "group:<id>" or a LayoutPreset id. */
    val homeLayout: String = "all",
    val tourEnabled: Boolean = false,
    val tourSeconds: Int = 20,
    val decoderCap: Int = 9,
    val showClock: Boolean = true,
    val showNames: Boolean = true,
    val showStats: Boolean = false,
    val showStatusBanner: Boolean = true,
    val crop: Boolean = false,
    val updateOwner: String = "",
    val updateRepo: String = "",
    val checkUpdatesOnLaunch: Boolean = true,
    val includePrereleases: Boolean = false,
    val autoUpdate: Boolean = true,
    val remoteConfigEnabled: Boolean = true,
    /** Blank = https://raw.githubusercontent.com/{owner}/{repo}/main/config.json */
    val remoteConfigUrl: String = "",
    val heartbeatEnabled: Boolean = false,
    val heartbeatUrl: String = "",
    val heartbeatGistId: String = "",
    val heartbeatMinutes: Int = 60,
    val snapshotLimit: Int = 10,
    val adminEmail: String = "",
    val logsGistEnabled: Boolean = true,
    val motd: String = "",
    val deviceName: String = "Living room TV",
    /** How much darker the screen gets at night, in percent. 0 = off. */
    val nightDim: Int = 0,
    val nightFrom: Int = 22,
    val nightTo: Int = 7,
) {
    fun isNight(hour: Int): Boolean = nightDim > 0 && nightFrom != nightTo &&
        if (nightFrom < nightTo) hour in nightFrom until nightTo else hour >= nightFrom || hour < nightTo

    /** Numbers a hand-written setup file can get wrong, pulled back into range. */
    fun cleaned() = copy(
        tourSeconds = tourSeconds.coerceIn(5, 3600), decoderCap = decoderCap.coerceIn(1, 16),
        heartbeatMinutes = heartbeatMinutes.coerceIn(15, 7 * 1440), snapshotLimit = snapshotLimit.coerceIn(3, 50),
        nightDim = nightDim.coerceIn(0, 90), nightFrom = nightFrom.coerceIn(0, 23), nightTo = nightTo.coerceIn(0, 23),
    )
}

@Serializable
data class AppConfig(
    val schema: Int = 1,
    val nvrs: List<Nvr> = emptyList(),
    val cameras: List<Camera> = emptyList(),
    val groups: List<Group> = emptyList(),
    val layouts: List<LayoutPreset> = emptyList(),
    val settings: Settings = Settings(),
    /** Encrypted admin secrets (GitHub token for logs/heartbeat). Never exported. */
    val secretsEnc: Map<String, String> = emptyMap(),
) {
    fun nvr(id: String) = nvrs.firstOrNull { it.id == id }
    fun camera(id: String) = cameras.firstOrNull { it.id == id }
    fun visibleCameras(): List<Camera> = cameras.filter { !it.hidden && nvr(it.nvrId) != null }.sortedBy { it.order }

    /** Out-of-range numbers and repeated ids (which would crash the lists on screen) put right. */
    fun cleaned() = copy(
        nvrs = nvrs.distinctBy { it.id }.map { n ->
            n.copy(rtspPort = n.rtspPort.takeIf { it in 1..65535 } ?: 554, onvifPort = n.onvifPort.takeIf { it in 1..65535 } ?: 80, channels = n.channels.coerceIn(1, 128))
        },
        cameras = cameras.distinctBy { it.id },
        groups = groups.distinctBy { it.id },
        layouts = layouts.distinctBy { it.id },
        settings = settings.cleaned(),
    )

    /** For setups that come from outside: ids are used in file names and on the phone page. */
    fun requireSafeIds(): AppConfig {
        val bad = (nvrs.map { it.id } + cameras.map { it.id } + groups.map { it.id } + layouts.map { it.id }).firstOrNull { !io.github.codemastervy.nvrview.util.Safe.id(it) }
        require(bad == null) { "The setup has an id that can't be used: \"${bad?.take(40)}\". Use letters, numbers and dashes." }
        return this
    }

    /** Copy safe to export / show: no passwords, no secrets. */
    fun withoutSecrets() = copy(nvrs = nvrs.map { it.copy(passwordEnc = "") }, secretsEnc = emptyMap())
}

object Ids {
    fun new(prefix: String): String = prefix + "-" + java.util.UUID.randomUUID().toString().substring(0, 8)
}
