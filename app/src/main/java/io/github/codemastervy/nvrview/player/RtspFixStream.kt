package io.github.codemastervy.nvrview.player

import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Repairs RTSP replies that Media3 refuses, without touching video data.
 *
 * Over RTSP-over-TCP one connection carries both text replies and binary '$'-framed RTP packets, so this
 * walks the stream message by message: binary frames pass through byte for byte; an SDP body (the DESCRIBE
 * reply) goes through [SdpFixer] and its Content-Length is rewritten; other text bodies only get their
 * line endings repaired. [requestUrl] gives the URL of the last DESCRIBE, to look up learned setup data.
 */
class RtspFixStream(
    private val src: InputStream,
    private val stripAudio: Boolean = false,
    private val requestUrl: () -> String? = { null },
) : InputStream() {
    private var buf = ByteArray(0)
    private var pos = 0
    private var rawLeft = 0

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (pos < buf.size) return drain(b, off, len)
        if (rawLeft > 0) {
            val n = src.read(b, off, minOf(len, rawLeft))
            if (n > 0) rawLeft -= n
            return n
        }
        val first = src.read()
        if (first < 0) return -1
        buf = if (first == '$'.code) binaryHeader(first) else textMessage(first)
        pos = 0
        return drain(b, off, len)
    }

    override fun available(): Int = (buf.size - pos) + if (rawLeft > 0) minOf(src.available(), rawLeft) else 0
    override fun close() = src.close()

    private fun drain(b: ByteArray, off: Int, len: Int): Int {
        val n = minOf(len, buf.size - pos)
        System.arraycopy(buf, pos, b, off, n)
        pos += n
        return n
    }

    /** '$', channel, 16-bit length; the payload then passes through untouched. */
    private fun binaryHeader(first: Int): ByteArray {
        val h = ByteArray(4); h[0] = first.toByte()
        var got = 1
        while (got < 4) { val c = src.read(); if (c < 0) break; h[got++] = c.toByte() }
        if (got == 4) rawLeft = ((h[2].toInt() and 0xFF) shl 8) or (h[3].toInt() and 0xFF)
        return h.copyOf(got)
    }

    private fun textMessage(first: Int): ByteArray {
        val head = java.io.ByteArrayOutputStream()
        head.write(first)
        var last4 = first
        while (true) {
            val c = src.read()
            if (c < 0) return head.toByteArray()
            head.write(c)
            last4 = (last4 shl 8) or c
            if (last4 == 0x0D0A0D0A) break
            if (head.size() > MAX_HEADER) return head.toByteArray()   // not RTSP after all: pass it on as is
        }
        val headBytes = head.toByteArray()
        val headText = String(headBytes, Charsets.ISO_8859_1)
        val length = LENGTH.find(headText)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        if (length <= 0 || length > MAX_BODY) return headBytes
        val body = ByteArray(length)
        var got = 0
        while (got < length) { val n = src.read(body, got, length - got); if (n < 0) break; got += n }
        val bodyText = String(body, 0, got, Charsets.ISO_8859_1)
        if (bodyText.trimStart().startsWith("v=")) {
            val key = requestUrl()?.let { runCatching { SdpFixer.key(it) }.getOrNull() }
            if (key != null) SdpFixer.recordSdp(key, bodyText)
            val fixed = runCatching {
                val r = SdpFixer.fix(bodyText, stripAudio, key?.let { SdpFixer.learned[it] })
                if (r.changes.isNotEmpty()) io.github.codemastervy.nvrview.data.AppLog.i("Stream", "Fixed the stream description: ${r.changes.joinToString(", ")}")
                r.sdp
            }.getOrNull()
            if (fixed != null) {
                val newBody = fixed.toByteArray(Charsets.ISO_8859_1)
                val newHead = LENGTH.replace(headText) { "Content-Length: ${newBody.size}" }
                return newHead.toByteArray(Charsets.ISO_8859_1) + newBody
            }
        }
        fixLineEndings(body, got)
        return headBytes + body.copyOf(got)
    }

    companion object {
        private const val MAX_HEADER = 64 * 1024
        private const val MAX_BODY = 1024 * 1024
        private val LENGTH = Regex("""(?im)^content-length:[ \t]*(\d+)""")

        /** "\n\r" that isn't the end of "\r\n" becomes "\r\n" (in place; same length). */
        fun fixLineEndings(b: ByteArray, len: Int = b.size) {
            var i = 0
            while (i < len - 1) {
                if (b[i] == '\n'.code.toByte() && b[i + 1] == '\r'.code.toByte() && (i == 0 || b[i - 1] != '\r'.code.toByte())) {
                    b[i] = '\r'.code.toByte(); b[i + 1] = '\n'.code.toByte(); i += 2
                } else i++
            }
        }
    }
}

/** Remembers the URL of the last DESCRIBE written to the socket. */
private class UrlSniffer(private val out: java.io.OutputStream) : java.io.OutputStream() {
    @Volatile var lastDescribe: String? = null
    private val line = StringBuilder()
    override fun write(b: Int) { sniff(b); out.write(b) }
    override fun write(b: ByteArray, off: Int, len: Int) { for (i in off until off + len) sniff(b[i].toInt() and 0xFF); out.write(b, off, len) }
    override fun flush() = out.flush()
    override fun close() = out.close()
    private fun sniff(c: Int) {
        if (c == '\n'.code) {
            val l = line.toString().trim()
            if (l.startsWith("DESCRIBE ")) lastDescribe = l.split(' ').getOrNull(1)
            line.setLength(0)
        } else if (line.length < 2048) line.append(c.toChar())
    }
}

/** A socket whose input goes through [RtspFixStream]. */
class RtspFixSocket(private val stripAudio: Boolean = false) : Socket() {
    private val sniffer by lazy { UrlSniffer(super.getOutputStream()) }
    private val fixed by lazy { RtspFixStream(java.io.BufferedInputStream(super.getInputStream(), 64 * 1024), stripAudio) { sniffer.lastDescribe } }
    override fun getInputStream(): InputStream = fixed
    override fun getOutputStream(): java.io.OutputStream = sniffer
}

/** Media3 RTSP socket factory: connect timeout plus [RtspFixSocket]. */
class RtspFixSocketFactory(private val stripAudio: Boolean = false) : javax.net.SocketFactory() {
    private val timeout = 4000
    override fun createSocket(): Socket = RtspFixSocket(stripAudio)
    override fun createSocket(host: String, port: Int): Socket =
        RtspFixSocket(stripAudio).apply { connect(InetSocketAddress(host, port), timeout) }
    override fun createSocket(host: String, port: Int, localHost: java.net.InetAddress, localPort: Int): Socket =
        RtspFixSocket(stripAudio).apply { bind(InetSocketAddress(localHost, localPort)); connect(InetSocketAddress(host, port), timeout) }
    override fun createSocket(host: java.net.InetAddress, port: Int): Socket =
        RtspFixSocket(stripAudio).apply { connect(InetSocketAddress(host, port), timeout) }
    override fun createSocket(address: java.net.InetAddress, port: Int, localAddress: java.net.InetAddress, localPort: Int): Socket =
        RtspFixSocket(stripAudio).apply { bind(InetSocketAddress(localAddress, localPort)); connect(InetSocketAddress(address, port), timeout) }
}
