package io.github.codemastervy.nvrview.data

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Hides credentials in any text before it is logged, shown or uploaded. */
object Mask {
    private val userInfo = Regex("""(rtsp|rtsps|http|https)://([^/@\s:]*):([^@\s]*)@""")
    private val query = Regex("""(?i)(password|pass|pwd|token)=([^&\s"]+)""")
    private val bearer = Regex("""(?i)(authorization:\s*\w+\s+)\S+""")
    private val secrets = mutableSetOf<String>()

    /** Register known secrets (decrypted passwords) so they are masked anywhere they appear. */
    @Synchronized fun register(secret: String) { if (secret.length >= 3) secrets += secret }

    fun text(s: String): String {
        var out = s.replace(userInfo) { "${it.groupValues[1]}://${it.groupValues[2]}:****@" }
            .replace(query) { "${it.groupValues[1]}=****" }
            .replace(bearer) { "${it.groupValues[1]}****" }
        synchronized(this) { for (sec in secrets) out = out.replace(sec, "****") }
        return out
    }
}

data class LogLine(val time: Long, val level: Char, val tag: String, val msg: String) {
    override fun toString() = "${fmt(time)} $level/$tag: $msg"
    companion object {
        fun fmt(t: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(t))
    }
}

/** In-memory ring buffers: all log lines (for diagnostics) and recent errors (persisted). */
object AppLog {
    private const val MAX_LINES = 800
    private const val MAX_ERRORS = 60
    private val lines = ArrayDeque<LogLine>()
    private val _errors = MutableStateFlow<List<LogLine>>(emptyList())
    val errors: StateFlow<List<LogLine>> = _errors
    private var errorFile: File? = null

    fun init(dir: File) {
        errorFile = File(dir, "errors.log")
        val restored = runCatching {
            errorFile!!.readLines().takeLast(MAX_ERRORS).mapNotNull { l ->
                val p = l.split('\t', limit = 3)
                if (p.size == 3) LogLine(p[0].toLong(), 'E', p[1], p[2]) else null
            }
        }.getOrDefault(emptyList())
        _errors.value = restored
    }

    fun i(tag: String, msg: String) = add('I', tag, msg)
    fun w(tag: String, msg: String) = add('W', tag, msg)
    fun e(tag: String, msg: String, t: Throwable? = null) {
        val full = if (t != null) "$msg (${t.javaClass.simpleName}: ${t.message})" else msg
        val line = add('E', tag, full)
        synchronized(this) {
            _errors.value = (_errors.value + line).takeLast(MAX_ERRORS)
            runCatching {
                errorFile?.let { f ->
                    f.writeText(_errors.value.joinToString("\n") { "${it.time}\t${it.tag}\t${it.msg.replace('\n', ' ')}" })
                }
            }
        }
    }

    private fun add(level: Char, tag: String, msg: String): LogLine {
        val line = LogLine(System.currentTimeMillis(), level, tag, Mask.text(msg))
        synchronized(this) {
            lines.addLast(line)
            while (lines.size > MAX_LINES) lines.removeFirst()
        }
        when (level) {
            'E' -> Log.e("NvrView/$tag", line.msg)
            'W' -> Log.w("NvrView/$tag", line.msg)
            else -> Log.i("NvrView/$tag", line.msg)
        }
        return line
    }

    fun snapshot(): List<LogLine> = synchronized(this) { lines.toList() }

    fun clearErrors() = synchronized(this) {
        _errors.value = emptyList()
        errorFile?.delete()
    }
}
