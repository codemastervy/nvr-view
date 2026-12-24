package io.github.codemastervy.nvrview.player

import android.content.Context
import android.graphics.Bitmap
import android.view.TextureView
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import io.github.codemastervy.nvrview.data.AppLog
import io.github.codemastervy.nvrview.data.ConfigStore
import io.github.codemastervy.nvrview.data.Mask
import io.github.codemastervy.nvrview.data.SecretBox
import io.github.codemastervy.nvrview.model.AppConfig
import io.github.codemastervy.nvrview.model.Camera
import io.github.codemastervy.nvrview.model.Nvr
import io.github.codemastervy.nvrview.model.StreamKind
import io.github.codemastervy.nvrview.model.Transport
import io.github.codemastervy.nvrview.stream.ErrorText
import io.github.codemastervy.nvrview.stream.UrlBuilder
import io.github.codemastervy.nvrview.util.WakeOnLan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

enum class LiveState { CONNECTING, LIVE, RECONNECTING, OFFLINE, LIMITED, NO_URL }

data class StreamStatus(
    val state: LiveState = LiveState.CONNECTING,
    val message: String? = null,
    val technical: String? = null,
    val attempt: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    val aspect: Float = 16f / 9f,
    val fps: Float = 0f,
    val bitrateKbps: Int = 0,
    val codec: String? = null,
    val transport: String = "TCP",
    val maskedUrl: String = "",
)

/** Last known health of a camera, from live players and background probes. */
data class CameraHealth(
    val online: Boolean? = null,
    val since: Long = 0,
    val lastSeen: Long = 0,
    val lastError: String? = null,
    val lastTechnical: String? = null,
    val codec: String? = null,
    val resolution: String? = null,
)

@UnstableApi
class StreamEntry internal constructor(
    val key: String,
    val cameraId: String,
    val kind: StreamKind,
) {
    val status = MutableStateFlow(StreamStatus())
    internal var player: ExoPlayer? = null
    internal var refs = 0
    internal var url: String? = null
    internal var transport: Transport = Transport.TCP
    internal var watchdog: Job? = null
    internal var retryJob: Job? = null
    internal var releaseJob: Job? = null
    internal var view: TextureView? = null
    internal var lastRendered = 0
    internal var lastFrameAt = 0L
    /** Frames stopped for a few seconds but the player hasn't given up yet. */
    internal var stalled = false
    internal var startedAt = 0L
    internal var lastThumbAt = 0L
    internal var wolSentAt = 0L
    internal var audio = false
    internal var starting: Job? = null
    internal var decodeFailures = 0
    internal var preferSoftware = false
    /** The audio track was left out of the SDP (sound off); turning sound on needs a restart. */
    internal var audioStripped = false
    val exoPlayer: ExoPlayer? get() = player

    fun bitmap(): Bitmap? = view?.takeIf { it.isAvailable }?.bitmap
}

@UnstableApi
class StreamManager(
    private val context: Context,
    private val config: ConfigStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val entries = LinkedHashMap<String, StreamEntry>()
    private val _health = MutableStateFlow<Map<String, CameraHealth>>(emptyMap())
    val health: StateFlow<Map<String, CameraHealth>> = _health
    private val passwordCache = HashMap<String, String>()
    val logins = LoginGuard()
    val outages = io.github.codemastervy.nvrview.data.Outages(File(context.filesDir, "outages.json"))
    private val thumbDir = File(context.cacheDir, "thumbs").apply { mkdirs() }
    private val _thumbs = MutableStateFlow<Map<String, Long>>(emptyMap())
    /** Camera id -> time its still picture was last saved (screens redraw stills when this changes). */
    val thumbs: StateFlow<Map<String, Long>> = _thumbs

    val activeCount: Int get() = entries.values.count { it.player != null || it.starting?.isActive == true }

    fun thumbFile(cameraId: String) = File(thumbDir, "${cameraId.replace(Regex("[^A-Za-z0-9_-]"), "_")}.jpg")

    fun password(nvr: Nvr): String = passwordCache.getOrPut(nvr.id + "|" + nvr.passwordEnc) {
        SecretBox.decrypt(nvr.passwordEnc).also { Mask.register(it) }
    }

    fun urlFor(cfg: AppConfig, cam: Camera, kind: StreamKind): String? {
        val nvr = cfg.nvr(cam.nvrId) ?: return null
        return UrlBuilder.forCamera(nvr, cam, password(nvr), kind)
    }

    /** Resolves the stream kind for a camera, honouring its quality override. */
    fun effectiveKind(cam: Camera, wanted: StreamKind): StreamKind = when (cam.quality) {
        io.github.codemastervy.nvrview.model.Quality.MAIN -> StreamKind.MAIN
        io.github.codemastervy.nvrview.model.Quality.SUB -> StreamKind.SUB
        else -> wanted
    }

    fun acquire(cameraId: String, kind: StreamKind): StreamEntry {
        val key = "$cameraId/$kind"
        val e = entries.getOrPut(key) { StreamEntry(key, cameraId, kind) }
        e.refs++
        e.releaseJob?.cancel(); e.releaseJob = null
        if (e.player == null && e.starting?.isActive != true) start(e)
        return e
    }

    fun release(e: StreamEntry) {
        e.refs = (e.refs - 1).coerceAtLeast(0)
        if (e.refs > 0) return
        e.releaseJob?.cancel()
        e.releaseJob = scope.launch {
            delay(400)
            if (e.refs == 0) {
                stop(e)
                entries.remove(e.key)
                promoteWaiting()
            }
        }
    }

    fun attach(e: StreamEntry, view: TextureView) {
        e.view = view
        e.player?.setVideoTextureView(view)
    }

    fun detach(e: StreamEntry, view: TextureView) {
        if (e.view === view) {
            e.player?.clearVideoTextureView(view)
            e.view = null
        }
    }

    fun setAudio(e: StreamEntry, on: Boolean) {
        e.audio = on
        e.player?.volume = if (on) 1f else 0f
        if (on && e.audioStripped && e.player != null) restart(e, "sound turned on")
    }

    /** Reload everything, e.g. after the config changed. */
    fun restartAll() {
        logins.reset()
        entries.values.toList().forEach { it.status.update { s -> s.copy(attempt = 0) }; restart(it, "config changed") }
    }

    fun restart(e: StreamEntry, why: String) {
        AppLog.i("Stream", "${e.key}: restart ($why)")
        stop(e)
        if (e.refs > 0) start(e)
    }

    private fun start(e: StreamEntry) {
        val cfg = config.current
        val cam = cfg.camera(e.cameraId)
        val nvr = cam?.let { cfg.nvr(it.nvrId) }
        if (cam == null || nvr == null) {
            e.status.value = StreamStatus(LiveState.NO_URL, ErrorText.NO_URL); return
        }
        val url = UrlBuilder.forCamera(nvr, cam, password(nvr), e.kind)
        if (url == null) {
            e.status.value = StreamStatus(LiveState.NO_URL, ErrorText.NO_URL); return
        }
        if (nvr.passwordEnc.isNotEmpty() && password(nvr).isEmpty()) {
            e.status.value = StreamStatus(LiveState.OFFLINE, ErrorText.NO_PASSWORD); markOffline(cam.id, ErrorText.NO_PASSWORD, null); return
        }
        // The recorder just refused this login: don't try again for every camera, or it locks the account.
        val wait = logins.waitMs(nvr.id, nvr.passwordEnc)
        if (wait > 0) {
            markOffline(cam.id, ErrorText.AUTH, null)
            e.status.update { it.copy(state = LiveState.OFFLINE, message = ErrorText.AUTH) }
            e.retryJob?.cancel()
            e.retryJob = scope.launch { delay(wait + 1000); if (e.refs > 0 && e.player == null && e.starting?.isActive != true) start(e) }
            return
        }
        val cap = cfg.settings.decoderCap.coerceIn(1, 16)
        if (activeCount >= cap) {
            e.status.value = StreamStatus(LiveState.LIMITED, "Paused: showing the most cameras this TV can play at once ($cap).")
            return
        }
        e.url = url
        e.transport = cam.transport
        e.startedAt = System.currentTimeMillis()
        val prevState = e.status.value
        e.status.value = prevState.copy(
            state = if (prevState.attempt > 0) LiveState.RECONNECTING else LiveState.CONNECTING,
            transport = cam.transport.name, maskedUrl = Mask.text(url),
        )
        // Never hand an unreachable address to the player: its connect would block the playback
        // thread, and Android then blocks the screen while it waits to release the video surface.
        e.starting?.cancel()
        e.starting = scope.launch {
            val (host, port) = hostPort(url)
            val ok = withContext(Dispatchers.IO) { io.github.codemastervy.nvrview.stream.RtspProbe.reachable(host, port, 3000) }
            if (e.refs == 0) return@launch
            if (!ok) {
                val msg = ErrorText.timeout(host, port)
                AppLog.w("Stream", "${e.key}: $host:$port not reachable")
                markOffline(cam.id, msg, "TCP connect to $host:$port failed")
                scheduleRetry(e, msg, "unreachable", nvr)
                return@launch
            }
            // Recorders that leave the codec setup data out of the SDP: read it from the stream once.
            val refused = withContext(Dispatchers.IO) { prepareSdp(url, nvr) }
            if (e.refs == 0) return@launch
            if (refused) { loginRefused(e, cam, nvr); return@launch }
            createPlayer(e, cam, url)
        }
    }

    private val sdpChecked = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** A wrong password: wait minutes, not seconds. */
    private fun loginRefused(e: StreamEntry, cam: Camera, nvr: Nvr) {
        AppLog.w("Stream", "${e.key}: the recorder refused the login")
        markOffline(cam.id, ErrorText.AUTH, "RTSP 401")
        scheduleRetry(e, ErrorText.AUTH, "RTSP 401", nvr, minDelayMs = LoginGuard.WAIT_MS)
    }

    /**
     * Once per stream: if the SDP lacks codec setup data, read it from the video ([SpropProbe]).
     * Returns true when the recorder refused the login.
     */
    private suspend fun prepareSdp(url: String, nvr: Nvr): Boolean {
        val key = SdpFixer.key(url)
        if (key in sdpChecked && logins.isProven(nvr.id, nvr.passwordEnc)) return false
        val d = logins.check(nvr.id, nvr.passwordEnc) { io.github.codemastervy.nvrview.stream.RtspProbe.describe(url, 4000) }
        if (!d.ok) return d.status == 401
        if (SpropProbe.needed(d.sdp)) {
            AppLog.i("Stream", "SDP has no codec setup data; reading it from the stream")
            SpropProbe.fetch(url)?.let { SdpFixer.learned[key] = it }
        }
        sdpChecked += key
        return false
    }

    private fun hostPort(url: String): Pair<String, Int> = runCatching {
        val u = java.net.URI(url)
        (u.host ?: "") to (if (u.port > 0) u.port else 554)
    }.getOrDefault("" to 554)

    private fun createPlayer(e: StreamEntry, cam: Camera, url: String) {
        val nvr = config.current.nvr(cam.nvrId) ?: return
        e.lastRendered = 0
        e.lastFrameAt = 0
        e.stalled = false
        AppLog.i("Stream", "${e.key}: connecting ${Mask.text(url)} via ${cam.transport}")

        val player = ExoPlayer.Builder(context)
            .setRenderersFactory(
                DefaultRenderersFactory(context).setEnableDecoderFallback(true)
                    .setMediaCodecSelector(if (e.preferSoftware) SoftwareFirstSelector else androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT)
            )
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(800, 3000, 300, 600)
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build()
            )
            .setReleaseTimeoutMs(400)
            .setDetachSurfaceTimeoutMs(800)
            .build()
        player.volume = if (e.audio) 1f else 0f
        player.setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
        val source = RtspMediaSource.Factory()
            .setForceUseRtpTcp(cam.transport == Transport.TCP)
            .setTimeoutMs(8000)
            .setSocketFactory(RtspFixSocketFactory(stripAudio = !e.audio).also { e.audioStripped = !e.audio })
            .setUserAgent("NVRView")
            .createMediaSource(MediaItem.fromUri(url))
        player.setMediaSource(source)
        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onAudioPositionAdvancing(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
                AppLog.i("Stream", "${e.key}: sound is playing")
            }
            override fun onAudioCodecError(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, error: Exception) {
                AppLog.w("Stream", "${e.key}: audio decoder error ${error.javaClass.simpleName}")
            }
            override fun onAudioSinkError(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, error: Exception) {
                AppLog.w("Stream", "${e.key}: audio output error ${error.javaClass.simpleName}")
            }
        })
        player.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                val now = System.currentTimeMillis()
                e.lastFrameAt = now
                e.status.update { it.copy(state = LiveState.LIVE, message = null, attempt = 0) }
                markOnline(cam.id)
                AppLog.i("Stream", "${e.key}: first frame after ${now - e.startedAt} ms")
                // Save a still soon after the picture appears (big grids show these while cycling).
                scope.launch {
                    delay(900)
                    if (e.player != null && e.status.value.state == LiveState.LIVE) { e.lastThumbAt = System.currentTimeMillis(); saveThumb(e) }
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                    e.status.update { it.copy(width = videoSize.width, height = videoSize.height, aspect = aspect) }
                    _health.update { m -> m + (cam.id to (m[cam.id] ?: CameraHealth()).copy(resolution = "${videoSize.width}x${videoSize.height}")) }
                }
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                player.audioFormat?.let { af -> AppLog.i("Stream", "${e.key}: audio ${af.sampleMimeType} ${af.sampleRate} Hz, ${af.channelCount} ch") }
                val f: Format? = player.videoFormat
                if (f != null) {
                    val codec = codecName(f)
                    val kbps = (if (f.averageBitrate > 0) f.averageBitrate else f.bitrate).let { if (it > 0) it / 1000 else 0 }
                    e.status.update { it.copy(codec = codec, bitrateKbps = kbps) }
                    _health.update { m -> m + (cam.id to (m[cam.id] ?: CameraHealth()).copy(codec = codec)) }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED && !e.preferSoftware && ++e.decodeFailures >= 2) {
                    e.preferSoftware = true
                    AppLog.w("Stream", "${e.key}: hardware decoder keeps failing, switching to the software decoder")
                }
                val text = generateSequence(error as Throwable) { it.cause }.mapNotNull { it.message }.joinToString(" ")
                if (Regex("sprop|missing attribute fmtp|profile-level-id", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
                    sdpChecked.remove(SdpFixer.key(url))   // look at the stream again on the next try
                }
                val plain = ErrorText.forPlayback(error)
                val tech = ErrorText.technical(error)
                AppLog.e("Stream", "${e.key} (${cam.name}): $tech")
                if (plain == ErrorText.AUTH) { logins.result(nvr.id, nvr.passwordEnc, 401); sdpChecked.remove(SdpFixer.key(url)); loginRefused(e, cam, nvr); return }
                markOffline(cam.id, plain, tech)
                scheduleRetry(e, plain, tech, nvr)
            }
        })
        e.player = player
        e.view?.let { player.setVideoTextureView(it) }
        player.playWhenReady = true
        player.prepare()
        e.watchdog?.cancel()
        e.watchdog = scope.launch { watchdog(e, cam) }
    }

    private fun stop(e: StreamEntry) {
        e.starting?.cancel(); e.starting = null
        e.watchdog?.cancel(); e.watchdog = null
        e.retryJob?.cancel(); e.retryJob = null
        // release() detaches the surface itself, with a short timeout.
        e.player?.release()
        e.player = null
    }

    private fun scheduleRetry(e: StreamEntry, plain: String, tech: String?, nvr: Nvr, minDelayMs: Long = 0) {
        stop(e)
        val attempt = e.status.value.attempt + 1
        val delayMs = maxOf(minDelayMs, min(30_000L, 1000L shl min(attempt - 1, 5)))
        e.status.update {
            it.copy(
                state = if (attempt >= 4 || minDelayMs > 0) LiveState.OFFLINE else LiveState.RECONNECTING,
                message = plain, technical = tech, attempt = attempt,
            )
        }
        if (nvr.wolEnabled && nvr.mac.isNotBlank() && System.currentTimeMillis() - e.wolSentAt > 10 * 60_000) {
            e.wolSentAt = System.currentTimeMillis()
            scope.launch(Dispatchers.IO) { WakeOnLan.send(nvr.mac, nvr.host) }
        }
        promoteWaiting()
        e.retryJob = scope.launch {
            delay(delayMs)
            if (e.refs > 0 && e.player == null && e.starting?.isActive != true) start(e)
        }
    }

    private suspend fun watchdog(e: StreamEntry, cam: Camera) {
        var lastCount = 0
        var lastT = System.currentTimeMillis()
        while (scope.isActive) {
            delay(2000)
            val p = e.player ?: return
            val counters = p.videoDecoderCounters
            counters?.ensureUpdated()
            val rendered = counters?.renderedOutputBufferCount ?: 0
            val now = System.currentTimeMillis()
            if (rendered > e.lastRendered) {
                e.lastRendered = rendered
                e.lastFrameAt = now
                markSeen(cam.id)
                if (e.stalled) {
                    e.stalled = false
                    e.status.update { it.copy(state = LiveState.LIVE, message = null) }
                }
            }
            val dt = (now - lastT).coerceAtLeast(1)
            val fps = (rendered - lastCount).coerceAtLeast(0) * 1000f / dt
            lastCount = rendered; lastT = now
            e.status.update { it.copy(fps = fps) }
            val st = e.status.value.state
            if (st == LiveState.LIVE && !e.stalled && e.lastFrameAt > 0 && now - e.lastFrameAt > 5_000) {
                e.stalled = true
                e.status.update { it.copy(state = LiveState.RECONNECTING, message = "Picture paused. Waiting for the camera…") }
            }
            if (e.stalled && now - e.lastFrameAt > 12_000) {
                AppLog.w("Stream", "${e.key}: picture frozen for 12 s, reloading")
                markOffline(cam.id, "The picture froze. Reconnecting…", "watchdog: no frames 12 s")
                scheduleRetry(e, "The picture froze. Reconnecting…", "watchdog", config.current.nvr(cam.nvrId) ?: return)
                return
            }
            if (!e.stalled && (st == LiveState.CONNECTING || st == LiveState.RECONNECTING) && now - e.startedAt > 20_000) {
                AppLog.w("Stream", "${e.key}: no picture after 20 s, retrying")
                val msg = "The camera isn't sending video."
                markOffline(cam.id, msg, "watchdog: connect timeout 20 s")
                scheduleRetry(e, msg, "connect timeout", config.current.nvr(cam.nvrId) ?: return)
                return
            }
            if (st == LiveState.LIVE && now - e.lastThumbAt > 60_000) {
                e.lastThumbAt = now
                saveThumb(e)
            }
        }
    }

    fun saveThumb(e: StreamEntry) {
        val bmp = e.bitmap() ?: return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val scaled = Bitmap.createScaledBitmap(bmp, 480, (480 / (bmp.width.toFloat() / bmp.height)).toInt().coerceAtLeast(1), true)
                val tmp = File(thumbDir, thumbFile(e.cameraId).name + ".tmp")
                FileOutputStream(tmp).use { scaled.compress(Bitmap.CompressFormat.JPEG, 80, it) }
                tmp.renameTo(thumbFile(e.cameraId))
                _thumbs.update { it + (e.cameraId to System.currentTimeMillis()) }
            }
        }
    }

    private fun promoteWaiting() {
        val cap = config.current.settings.decoderCap.coerceIn(1, 16)
        for (w in entries.values.filter { it.player == null && it.refs > 0 && it.status.value.state == LiveState.LIMITED }) {
            if (activeCount >= cap) break
            start(w)
        }
    }

    private fun markOnline(id: String) = _health.update { m ->
        outages.online(id, System.currentTimeMillis())
        val old = m[id] ?: CameraHealth()
        val now = System.currentTimeMillis()
        m + (id to old.copy(online = true, since = if (old.online == true) old.since else now, lastSeen = now))
    }

    private fun markSeen(id: String) = _health.update { m ->
        outages.online(id, System.currentTimeMillis())
        val old = m[id] ?: CameraHealth()
        m + (id to old.copy(lastSeen = System.currentTimeMillis(), online = true, since = if (old.online == true) old.since else System.currentTimeMillis()))
    }

    fun markOffline(id: String, plain: String, tech: String?) = _health.update { m ->
        outages.offline(id, config.current.camera(id)?.name ?: id, plain, System.currentTimeMillis())
        val old = m[id] ?: CameraHealth()
        val now = System.currentTimeMillis()
        m + (id to old.copy(online = false, since = if (old.online == false) old.since else now, lastError = plain, lastTechnical = tech ?: old.lastTechnical))
    }

    /** Result from a background probe of a camera that isn't on screen. */
    fun reportProbe(id: String, ok: Boolean, plain: String?, codec: String?) {
        if (entries.values.any { it.cameraId == id && it.player != null }) return
        if (ok) outages.online(id, System.currentTimeMillis())
        if (ok) _health.update { m ->
            val old = m[id] ?: CameraHealth()
            val now = System.currentTimeMillis()
            m + (id to old.copy(online = true, since = if (old.online == true) old.since else now, lastSeen = now, codec = codec ?: old.codec))
        } else markOffline(id, plain ?: "Offline", null)
    }

    fun statusOf(cameraId: String): StreamEntry? = entries.values.firstOrNull { it.cameraId == cameraId && it.player != null }

    fun allEntries(): List<StreamEntry> = entries.values.toList()

    fun releaseAll() {
        entries.values.forEach { stop(it) }
        entries.clear()
    }

    companion object {
        fun codecName(f: Format): String = when (f.sampleMimeType) {
            "video/avc" -> "H.264"
            "video/hevc" -> "H.265"
            "video/mjpeg", "image/jpeg" -> "MJPEG"
            else -> f.sampleMimeType ?: f.codecs ?: "?"
        }
    }
}

@UnstableApi
suspend fun StreamManager.probeOnIo(url: String) = withContext(Dispatchers.IO) {
    io.github.codemastervy.nvrview.stream.RtspProbe.describe(url)
}

/** Puts Android's software decoders first (fallback for streams a TV's hardware decoder rejects). */
@UnstableApi
object SoftwareFirstSelector : androidx.media3.exoplayer.mediacodec.MediaCodecSelector {
    override fun getDecoderInfos(mimeType: String, requiresSecureDecoder: Boolean, requiresTunnelingDecoder: Boolean) =
        androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
            .sortedBy { if (it.softwareOnly) 0 else 1 }
}
