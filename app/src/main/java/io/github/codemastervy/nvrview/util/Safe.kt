package io.github.codemastervy.nvrview.util

import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest

/** Small checks for anything that arrives from outside the app: addresses, ids, sizes. */
object Safe {
    private val ID = Regex("""[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}""")
    private val GITHUB_HOSTS = setOf("raw.githubusercontent.com", "api.github.com", "github.com")
    private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home", ".home.arpa", ".internal", ".localdomain")

    /** Ids end up in file names and in the phone page's buttons, so only plain characters are allowed. */
    fun id(s: String): Boolean = ID.matches(s) && !s.contains("..")

    /** True for addresses that can only be on the home network (or a VPN into it). Never looks a name up. */
    fun privateHost(host: String): Boolean {
        val h = host.trim().removeSurrounding("[", "]").substringBefore('%').lowercase()
        if (h.isEmpty()) return false
        val v4 = h.split('.').takeIf { it.size == 4 }?.map { p -> p.toIntOrNull()?.takeIf { it in 0..255 && p.all(Char::isDigit) } }
        if (v4 != null && v4.all { it != null }) {
            val a = v4[0]!!; val b = v4[1]!!
            return a == 10 || a == 127 || a == 192 && b == 168 || a == 172 && b in 16..31 || a == 169 && b == 254 || a == 100 && b in 64..127
        }
        if (h.contains(':')) return h == "::1" || Regex("^f[cd][0-9a-f]{2}:").containsMatchIn(h) || Regex("^fe[89ab][0-9a-f]:").containsMatchIn(h)
        // "123456" is a valid way to write a public IPv4 address, so a bare name needs a letter first.
        if (!h.contains('.')) return h.first().isLetter()
        return LOCAL_SUFFIXES.any { h.endsWith(it) }
    }

    fun hostOf(url: String): String? = runCatching { URI(url.trim()).host }.getOrNull()?.lowercase()

    /** https anywhere, plain http only inside the home network. */
    fun webAddress(url: String): Boolean {
        val u = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        val host = u.host ?: return false
        return when (u.scheme?.lowercase()) { "https" -> true; "http" -> privateHost(host); else -> false }
    }

    /** The GitHub token may only ever go to GitHub itself, over https. */
    fun isGitHub(url: String): Boolean {
        val u = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        return u.scheme.equals("https", true) && u.rawUserInfo == null && u.host?.lowercase() in GITHUB_HOSTS
    }

    /** The recorder's password may go to the recorder's own address or to another device at home, nowhere else. */
    fun mayGetPassword(host: String?, recorderHost: String): Boolean =
        host != null && (host.equals(recorderHost.trim().removeSurrounding("[", "]"), true) ||
            host.removeSurrounding("[", "]").equals(recorderHost.trim().removeSurrounding("[", "]"), true) || privateHost(host))

    fun sameSecret(a: String?, b: String): Boolean =
        a != null && MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    fun read(input: InputStream, max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > max) throw IOException("The answer was too large")
            out.write(buf, 0, n)
        }
    }

    /** Writes next to the target and swaps it in, so a power cut never leaves half a file. */
    fun writeAtomically(f: File, text: String) {
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        java.io.FileOutputStream(tmp).use { it.write(text.toByteArray()); it.flush(); runCatching { it.fd.sync() } }
        if (!tmp.renameTo(f)) { tmp.copyTo(f, overwrite = true); tmp.delete() }
    }
}

fun ResponseBody.limitedString(max: Int = 2 * 1024 * 1024): String = Safe.read(byteStream(), max).decodeToString()
