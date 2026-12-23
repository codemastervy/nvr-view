package io.github.codemastervy.nvrview.stream

import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Plain-English messages shown to the viewer. Technical detail goes to the diagnostics log only. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object ErrorText {
    const val AUTH = "Wrong username or password for the recorder."
    const val BAD_URL = "The camera address isn't valid. Check the NVR's IP address."
    const val NO_URL = "No stream address set for this camera."
    const val CODEC = "This TV can't play this camera's video format. Try the sub stream or set the camera to H.264."
    const val NO_PASSWORD = "The recorder password isn't saved on this TV yet."

    fun unknownHost(h: String) = "Can't find \"$h\" on the network."
    fun refused(h: String, p: Int) = "The recorder at $h answered, but nothing is listening on port $p."
    fun unreachable(h: String) = "Can't reach $h. Is the recorder switched on and on the same network?"
    fun timeout(h: String, p: Int) = "No answer from $h:$p. Is the recorder switched on?"
    fun network(detail: String?) = "Network problem talking to the recorder${detail?.let { " ($it)" } ?: ""}."

    fun forRtspStatus(code: Int) = when (code) {
        401, 403 -> AUTH
        404 -> "The recorder doesn't know this camera address (404). Try another URL preset or channel."
        454, 455, 459 -> "The recorder refused this stream ($code). Try another URL preset."
        453 -> "The recorder is busy (too many viewers). Try fewer cameras at once."
        500, 503 -> "The recorder had an internal error ($code). It may need a restart."
        else -> "The recorder answered with error $code."
    }

    fun forPlayback(e: PlaybackException): String {
        var t: Throwable? = e
        while (t != null) {
            when (t) {
                is UnknownHostException -> return "Can't find the recorder on the network."
                is ConnectException -> return "The recorder isn't answering. Is it switched on?"
                is NoRouteToHostException -> return "Can't reach the recorder. Is it on the same network?"
                is SocketTimeoutException -> return "The recorder stopped answering."
                is MediaCodecRenderer.DecoderInitializationException -> return CODEC
            }
            val m = t.message.orEmpty()
            if (Regex("""\b401\b|Unauthorized""", RegexOption.IGNORE_CASE).containsMatchIn(m)) return AUTH
            if (Regex("""\b404\b""").containsMatchIn(m)) return forRtspStatus(404)
            if (Regex("""\b(454|455|459)\b""").containsMatchIn(m)) return forRtspStatus(454)
            if (Regex("""\b453\b""").containsMatchIn(m)) return forRtspStatus(453)
            t = t.cause
        }
        return when (e.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> "Lost the connection to the recorder."
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "The recorder stopped answering."
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> CODEC
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> "The camera sent video the TV couldn't read."
            else -> "The camera stopped sending video."
        }
    }

    /** Technical one-liner for diagnostics (no credentials). */
    fun technical(e: PlaybackException): String {
        val chain = generateSequence<Throwable>(e) { it.cause }.take(5)
            .joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message}" }
        return "${e.errorCodeName}: $chain"
    }
}
