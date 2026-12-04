package io.github.codemastervy.nvrview.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Text
import io.github.codemastervy.nvrview.NvrViewApp
import io.github.codemastervy.nvrview.data.AppLog
import io.github.codemastervy.nvrview.data.Mask
import io.github.codemastervy.nvrview.model.Camera
import io.github.codemastervy.nvrview.model.StreamKind
import io.github.codemastervy.nvrview.player.LiveState
import io.github.codemastervy.nvrview.stream.ErrorText
import io.github.codemastervy.nvrview.stream.RtspProbe
import io.github.codemastervy.nvrview.ui.Palette
import io.github.codemastervy.nvrview.ui.TvButton
import io.github.codemastervy.nvrview.ui.TvDialog
import io.github.codemastervy.nvrview.ui.VideoSurface
import io.github.codemastervy.nvrview.ui.rememberStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Per-camera test: RTSP check (exact error) + live thumbnail. */
@UnstableApi
@Composable
fun CameraTestDialog(cam: Camera, onDismiss: () -> Unit, onDiagnostics: () -> Unit) {
    val app = NvrViewApp.instance
    var kind by remember { mutableStateOf(StreamKind.SUB) }
    var probe by remember { mutableStateOf<RtspProbe.Result?>(null) }
    val url = remember(kind) { app.streams.urlFor(app.config.current, cam, kind) }
    LaunchedEffect(kind) {
        probe = null
        probe = if (url == null) RtspProbe.Result(false, message = ErrorText.NO_URL)
        else withContext(Dispatchers.IO) { RtspProbe.describe(url) }
        probe?.let { p ->
            if (p.ok) AppLog.i("Test", "${cam.name} $kind OK ${p.codec ?: ""} in ${p.millis} ms")
            else AppLog.e("Test", "${cam.name} $kind failed: ${p.status} ${p.message} — ${Mask.text(url ?: "")}")
        }
    }
    TvDialog(onDismiss, width = 820.dp) {
        Text("Test: ${cam.name}", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(Mask.text(url ?: "No URL"), fontSize = 14.sp, color = Palette.textDim, modifier = Modifier.padding(vertical = 6.dp))
        val p = probe
        Text(
            when {
                p == null -> "Checking the recorder…"
                p.ok -> "✓ Recorder accepted the stream" + (p.codec?.let { " · $it" } ?: "") + " · ${p.millis} ms"
                else -> "✗ ${p.message}" + (if (p.status > 0) " (RTSP ${p.status})" else "")
            },
            fontSize = 18.sp,
            color = when { p == null -> Palette.textDim; p.ok -> Palette.ok; else -> Palette.bad },
        )
        Box(Modifier.fillMaxWidth().height(340.dp).padding(top = 10.dp).background(Color.Black), contentAlignment = Alignment.Center) {
            if (url != null && p?.ok != false) {
                key(kind) {
                    val entry = rememberStream(cam.id, kind)
                    val st by entry.status.collectAsState()
                    VideoSurface(entry, crop = false, modifier = Modifier.fillMaxWidth().height(330.dp))
                    if (st.state != LiveState.LIVE) {
                        Text(st.message ?: "Connecting…", color = Palette.text, fontSize = 18.sp)
                    } else {
                        LaunchedEffect(Unit) { delay(800); app.streams.saveThumb(entry) }
                        Text("${st.width}x${st.height} ${st.codec ?: ""} ${"%.0f".format(st.fps)} fps", color = Palette.text, fontSize = 14.sp,
                            modifier = Modifier.align(Alignment.BottomStart).background(Color(0x99000000)).padding(6.dp))
                    }
                }
            }
        }
        val f = remember { FocusRequester() }
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton(if (kind == StreamKind.SUB) "Try main stream" else "Try sub stream", { kind = if (kind == StreamKind.SUB) StreamKind.MAIN else StreamKind.SUB }, modifier = Modifier.focusRequester(f))
            TvButton("Diagnostics", onDiagnostics)
            TvButton("Close", onDismiss, primary = true)
        }
        LaunchedEffect(Unit) { runCatching { f.requestFocus() } }
    }
}
