package io.github.codemastervy.nvrview.player

import io.github.codemastervy.nvrview.stream.ErrorText
import io.github.codemastervy.nvrview.stream.RtspProbe
import kotlinx.coroutines.sync.Mutex

/**
 * Stops the app hammering a recorder with a password it refuses. Reolink and others lock the login after a
 * handful of wrong tries, and eight cameras starting together would get there at once and keep the right
 * password locked out too. So one camera proves a login before the others use it, and after a refusal
 * nobody tries that login again for a few minutes (or until something is changed by hand).
 */
class LoginGuard(private val now: () -> Long = System::currentTimeMillis) {
    private val until = HashMap<String, Long>()
    private val proven = HashSet<String>()
    private val first = HashMap<String, Mutex>()

    private fun key(nvrId: String, passwordEnc: String) = "$nvrId|$passwordEnc"

    @Synchronized fun isProven(nvrId: String, passwordEnc: String) = key(nvrId, passwordEnc) in proven

    /** What the recorder answered: an RTSP status, or 0 for no answer (which says nothing about the login). */
    @Synchronized fun result(nvrId: String, passwordEnc: String, status: Int) {
        val k = key(nvrId, passwordEnc)
        when {
            status == 0 -> Unit
            status != 401 -> { proven += k; until.remove(k) }
            // It worked before: maybe just this one camera. The next camera to try decides, on its own.
            k in proven -> proven -= k
            else -> until[k] = now() + WAIT_MS
        }
    }

    /** Milliseconds to wait before this login may be tried again; 0 = go ahead. */
    @Synchronized fun waitMs(nvrId: String, passwordEnc: String): Long =
        ((until[key(nvrId, passwordEnc)] ?: 0L) - now()).coerceIn(0L, WAIT_MS)

    /** Runs [describe] unless this login is known to be refused; an unproven login is tried by one camera at a time. */
    suspend fun check(nvrId: String, passwordEnc: String, describe: () -> RtspProbe.Result): RtspProbe.Result {
        fun go() = if (waitMs(nvrId, passwordEnc) > 0) RtspProbe.Result(false, 401, ErrorText.AUTH)
            else describe().also { result(nvrId, passwordEnc, it.status) }
        if (isProven(nvrId, passwordEnc)) return go()
        val gate = synchronized(this) { first.getOrPut(key(nvrId, passwordEnc)) { Mutex() } }
        gate.lock()
        if (isProven(nvrId, passwordEnc)) { gate.unlock(); return go() }
        try { return go() } finally { gate.unlock() }
    }

    /** The person changed something: try straight away. */
    @Synchronized fun reset() { until.clear(); proven.clear() }

    companion object { const val WAIT_MS = 5 * 60_000L }
}
