package io.github.codemastervy.nvrview.support

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import io.github.codemastervy.nvrview.MainActivity
import io.github.codemastervy.nvrview.data.AppLog
import io.github.codemastervy.nvrview.data.RuntimeState
import kotlin.system.exitProcess

/**
 * If the app crashes while it's on screen, it reopens on the home layout (at most 3 times in
 * 10 minutes, so a broken setup can't loop). Crashes in the background just close the app.
 */
object CrashGuard {
    fun install(app: android.app.Application, runtime: RuntimeState) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { AppLog.e("Crash", "App crashed on ${thread.name}: ${error.stackTraceToString().take(1500)}") }
            val foreground = runCatching { ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }.getOrDefault(false)
            val now = System.currentTimeMillis()
            val recent = runtime.crashTimes.split(',').mapNotNull { it.toLongOrNull() }.filter { now - it < 10 * 60_000 }
            runtime.crashTimes = (recent + now).joinToString(",")
            if (foreground && recent.size < 3) {
                runCatching {
                    app.startActivity(Intent(app, RecoveryActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                }
                Process.killProcess(Process.myPid())
                exitProcess(10)
            } else previous?.uncaughtException(thread, error)
        }
    }
}

/** Runs in its own process; reopens the main screen once the crashed process is gone. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class RecoveryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Handler(Looper.getMainLooper()).postDelayed({
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra("recovered", true))
            finish()
            Process.killProcess(Process.myPid())
        }, 700)
    }
}
