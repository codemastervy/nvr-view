package io.github.codemastervy.nvrview.support

import io.github.codemastervy.nvrview.data.Outages
import android.os.Build
import androidx.media3.common.util.UnstableApi
import io.github.codemastervy.nvrview.BuildConfig
import io.github.codemastervy.nvrview.NvrViewApp
import io.github.codemastervy.nvrview.data.AppJson
import io.github.codemastervy.nvrview.data.AppLog
import io.github.codemastervy.nvrview.data.LogLine
import io.github.codemastervy.nvrview.data.Mask
import io.github.codemastervy.nvrview.model.AppConfig
import io.github.codemastervy.nvrview.model.StreamKind
import io.github.codemastervy.nvrview.player.SdpFixer
import io.github.codemastervy.nvrview.util.NetInfo

/** Builds the diagnostic bundle: version, network, per-camera status, errors, log, masked config. */
@UnstableApi
object Diagnostics {
    fun report(app: NvrViewApp): String {
        val cfg = app.config.current
        val health = app.streams.health.value
        return buildString {
            appendLine("NVR View diagnostic report")
            appendLine("Generated: ${LogLine.fmt(System.currentTimeMillis())}")
            appendLine("Device name: ${cfg.settings.deviceName}")
            appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${BuildConfig.APPLICATION_ID}")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Uptime: ${(System.currentTimeMillis() - app.startedAt) / 60000} min")
            appendLine("Local IP: ${NetInfo.localIp(app) ?: "unknown"}")
            appendLine("Last update check: ${app.runtime.lastUpdateResult}")
            appendLine("Remote config: ${app.runtime.lastRemoteCheck}")
            appendLine()
            appendLine("== Cameras ==")
            for (cam in cfg.cameras.sortedBy { it.order }) {
                val h = health[cam.id]
                val nvr = cfg.nvr(cam.nvrId)
                appendLine("- ${cam.name} [${nvr?.name} ch${cam.channel}] hidden=${cam.hidden} quality=${cam.quality} transport=${cam.transport}")
                appendLine("    status: ${when (h?.online) { true -> "online"; false -> "OFFLINE"; null -> "unknown" }} since ${h?.since?.let { LogLine.fmt(it) } ?: "-"}, last seen ${h?.lastSeen?.takeIf { it > 0 }?.let { LogLine.fmt(it) } ?: "-"}")
                appendLine("    codec ${h?.codec ?: "?"} res ${h?.resolution ?: "?"}")
                h?.lastError?.let { appendLine("    last error: $it") }
                h?.lastTechnical?.let { appendLine("    detail: $it") }
                for (k in StreamKind.entries) {
                    val url = app.streams.urlFor(cfg, cam, k)
                    appendLine("    $k url: ${Mask.text(url ?: "-")}")
                    url?.let { SdpFixer.lastSdp[SdpFixer.key(it)] }?.let { sdp ->
                        appendLine("    $k stream description (as the recorder sent it):")
                        Mask.text(sdp).trim().lines().forEach { appendLine("      $it") }
                    }
                }
            }
            appendLine()
            appendLine("== Times a camera dropped out (while the app was open) ==")
            app.streams.outages.list.value.forEach { o ->
                appendLine("${o.name}: ${LogLine.fmt(o.start)}, " + (if (o.end > 0) Outages.length(o.end - o.start) else "still offline") + " (${o.reason})")
            }
            appendLine()
            appendLine("== Recent errors ==")
            AppLog.errors.value.forEach { appendLine(it.toString()) }
            appendLine()
            appendLine("== Log ==")
            AppLog.snapshot().forEach { appendLine(it.toString()) }
            appendLine()
            appendLine("== Config (no passwords) ==")
            appendLine(Mask.text(AppJson.encodeToString(AppConfig.serializer(), cfg.withoutSecrets())))
        }
    }
}
