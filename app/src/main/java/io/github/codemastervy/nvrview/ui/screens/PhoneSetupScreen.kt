package io.github.codemastervy.nvrview.ui.screens

import io.github.codemastervy.nvrview.ui.count
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.github.codemastervy.nvrview.NvrViewApp
import io.github.codemastervy.nvrview.data.AppLog
import io.github.codemastervy.nvrview.ui.Palette
import io.github.codemastervy.nvrview.ui.TvButton
import io.github.codemastervy.nvrview.web.SetupServer

fun qrBitmap(text: String, size: Int = 512): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 2, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))
    val px = IntArray(m.width * m.height) { i -> if (m.get(i % m.width, i / m.width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888)
}

@UnstableApi
@Composable
fun PhoneSetupScreen(onDone: () -> Unit) {
    val app = NvrViewApp.instance
    // The server only runs while this screen is actually visible: it stops when the app goes to the
    // background (Home button, another app) and starts again with a new token when it comes back.
    var server by remember { androidx.compose.runtime.mutableStateOf<SetupServer?>(null) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        fun start() {
            if (server == null) server = runCatching { SetupServer.startOn(app) }
                .onFailure { AppLog.e("Web", "Couldn't start the setup page", it) }.getOrNull()
        }
        fun stop() { server?.let { it.stop(); AppLog.i("Web", "Phone setup page stopped") }; server = null }
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_START -> start()
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> stop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); stop() }
    }
    val cfg by app.config.config.collectAsState()
    val noEvents = remember { kotlinx.coroutines.flow.MutableStateFlow<String?>(null) }
    val event by (server?.lastEvent ?: noEvents).collectAsState()
    val url = server?.url()
    val f = remember { FocusRequester() }
    Row(Modifier.fillMaxSize().background(Palette.bg).padding(48.dp), horizontalArrangement = Arrangement.spacedBy(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(320.dp).background(Color.White, RoundedCornerShape(16.dp)).padding(12.dp), contentAlignment = Alignment.Center) {
            if (url != null) {
                val bmp = remember(url) { qrBitmap(url) }
                Image(bmp.asImageBitmap(), "QR code", Modifier.fillMaxSize(), filterQuality = FilterQuality.None)
            } else Text("Not connected to a network", color = Color.Black, fontSize = 20.sp)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Text("Set up from your phone", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Palette.text)
            Text("1. Connect your phone to the same Wi-Fi as this TV.\n2. Point the phone camera at the QR code and open the link.\n3. Add recorders, rename cameras, make rooms. The TV updates as you go.",
                fontSize = 18.sp, color = Palette.textDim, modifier = Modifier.padding(vertical = 12.dp))
            if (url != null) Text("Or type: ${url.substringBefore("?")}  (the QR code includes a one-time key)", fontSize = 15.sp, color = Palette.textDim)
            Text(event ?: "Waiting for your phone…", fontSize = 20.sp, color = Palette.accent, modifier = Modifier.padding(vertical = 16.dp))
            Text("${count(cfg.nvrs.size, "recorder")}, ${count(cfg.cameras.size, "camera")} set up. The page stops working when you leave this screen.",
                fontSize = 16.sp, color = Palette.textDim)
            TvButton("Done", onDone, primary = true, modifier = Modifier.padding(top = 20.dp).focusRequester(f))
        }
    }
    LaunchedEffect(Unit) { runCatching { f.requestFocus() } }
}
