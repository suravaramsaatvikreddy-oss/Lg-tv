package com.example.lgremote

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

object Net {

    /** Finds LG webOS TVs on the local WiFi using SSDP. Returns their IP addresses. */
    suspend fun discover(ctx: Context): List<String> = withContext(Dispatchers.IO) {
        val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = wifi.createMulticastLock("lgremote").apply {
            setReferenceCounted(false)
            acquire()
        }
        val found = linkedSetOf<String>()
        try {
            DatagramSocket().use { s ->
                s.soTimeout = 1000
                val msg = ("M-SEARCH * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "MAN: \"ssdp:discover\"\r\n" +
                        "MX: 2\r\n" +
                        "ST: urn:lge-com:service:webos-second-screen:1\r\n\r\n").toByteArray()
                val addr = InetAddress.getByName("239.255.255.250")
                repeat(2) { s.send(DatagramPacket(msg, msg.size, addr, 1900)) }
                val end = System.currentTimeMillis() + 3500
                val buf = ByteArray(2048)
                while (System.currentTimeMillis() < end) {
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        s.receive(p)
                        p.address?.hostAddress?.let { found.add(it) }
                    } catch (_: SocketTimeoutException) {
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            lock.release()
        }
        found.toList()
    }

    /** Wake-on-LAN magic packet. Returns false if the MAC address is invalid. */
    suspend fun wake(mac: String): Boolean = withContext(Dispatchers.IO) {
        val hex = mac.replace(Regex("[^0-9A-Fa-f]"), "")
        if (hex.length != 12) return@withContext false
        val m = ByteArray(6) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        val data = ByteArray(6) { 0xFF.toByte() } + ByteArray(96) { m[it % 6] }
        try {
            DatagramSocket().use {
                it.broadcast = true
                it.send(DatagramPacket(data, data.size, InetAddress.getByName("255.255.255.255"), 9))
                it.send(DatagramPacket(data, data.size, InetAddress.getByName("255.255.255.255"), 7))
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
