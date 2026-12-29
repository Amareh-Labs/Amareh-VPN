package ir.amareh.vpn.protocol

import ir.amareh.vpn.model.VpnProfile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Measures real TCP connect latency to an SSTP server endpoint.
 */
object ServerProbe {
    fun pingTcpMs(profile: VpnProfile, timeoutMs: Int = 3500): Int {
        val host = profile.host
        val port = profile.port
        if (host.isBlank()) return -1
        return try {
            val addr = InetAddress.getByName(host)
            val startNs = System.nanoTime()
            Socket().use { s ->
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(addr, port), timeoutMs)
            }
            ((System.nanoTime() - startNs) / 1_000_000L).toInt().coerceAtLeast(1)
        } catch (_: Exception) {
            -1
        }
    }
}
