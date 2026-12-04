package io.github.codemastervy.nvrview.util

import io.github.codemastervy.nvrview.data.AppLog
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

object WakeOnLan {
    fun parseMac(mac: String): ByteArray? {
        val hex = mac.replace(Regex("[^0-9A-Fa-f]"), "")
        if (hex.length != 12) return null
        return ByteArray(6) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    fun packet(mac: ByteArray): ByteArray = ByteArray(6) { 0xFF.toByte() } + (1..16).flatMap { mac.toList() }.toByteArray()

    /** Sends the magic packet to the subnet broadcast (and directly to the host). */
    fun send(mac: String, host: String?): Boolean {
        val m = parseMac(mac) ?: return false.also { AppLog.w("WoL", "Bad MAC address") }
        val data = packet(m)
        return runCatching {
            DatagramSocket().use { s ->
                s.broadcast = true
                val targets = buildList {
                    add(InetAddress.getByName("255.255.255.255"))
                    host?.takeIf { it.isNotBlank() }?.let { h ->
                        val parts = h.split('.')
                        if (parts.size == 4) add(InetAddress.getByName(parts.take(3).joinToString(".") + ".255"))
                        add(InetAddress.getByName(h))
                    }
                }
                for (t in targets) for (port in intArrayOf(9, 7)) s.send(DatagramPacket(data, data.size, t, port))
            }
            AppLog.i("WoL", "Magic packet sent to ${host ?: "broadcast"}")
            true
        }.getOrElse { AppLog.e("WoL", "Wake-on-LAN failed", it); false }
    }
}
