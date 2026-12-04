package io.github.codemastervy.nvrview.ui

import android.view.TextureView
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import io.github.codemastervy.nvrview.NvrViewApp
import io.github.codemastervy.nvrview.model.StreamKind
import io.github.codemastervy.nvrview.player.StreamEntry

/** Acquires a stream for as long as the caller is on screen. */
@UnstableApi
@Composable
fun rememberStream(cameraId: String, kind: StreamKind): StreamEntry {
    val streams = NvrViewApp.instance.streams
    val entry = remember(cameraId, kind) { streams.acquire(cameraId, kind) }
    DisposableEffect(entry) { onDispose { streams.release(entry) } }
    return entry
}

/**
 * Video for one stream. Fit letterboxes; crop fills and trims. Zoom >= 1, pan in -1..1.
 */
@UnstableApi
@Composable
fun VideoSurface(
    entry: StreamEntry,
    crop: Boolean,
    modifier: Modifier = Modifier,
    zoom: Float = 1f,
    panX: Float = 0f,
    panY: Float = 0f,
) {
    val streams = NvrViewApp.instance.streams
    val status by entry.status.collectAsState()
    val context = LocalContext.current
    val view = remember(entry) { TextureView(context) }
    DisposableEffect(entry, view) {
        streams.attach(entry, view)
        onDispose { streams.detach(entry, view) }
    }
    BoxWithConstraints(modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        val ar = status.aspect.takeIf { it > 0.1f } ?: (16f / 9f)
        val boxAr = maxWidth / maxHeight
        val wide = ar > boxAr
        val (w, h) = if (wide xor crop) maxWidth to (maxWidth / ar) else (maxHeight * ar) to maxHeight
        AndroidView(
            factory = { view },
            modifier = Modifier.size(w, h).graphicsLayer {
                scaleX = zoom; scaleY = zoom
                translationX = -panX * size.width * (zoom - 1f) / 2f
                translationY = -panY * size.height * (zoom - 1f) / 2f
            },
        )
    }
}

