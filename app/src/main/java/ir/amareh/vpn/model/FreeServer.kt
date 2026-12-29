package ir.amareh.vpn.model

import org.json.JSONObject

data class FreeServer(
    val id: String,
    val host: String,
    val port: Int,
    val ip: String,
    val countryName: String,
    val countryCode: String,
    val speedMbps: Double = 0.0,
    val source: String = "VPNGate",
    val pingMs: Int = -1,       // -1 = not tested, -2 = timeout/failed, >0 = live ms
    val isTestingPing: Boolean = false
) {
    val displayEndpoint: String
        get() = if (port == 443) host else "$host:$port"

    val flagEmoji: String
        get() {
            val cc = countryCode.uppercase().trim()
            if (cc.length != 2 || !cc[0].isLetter() || !cc[1].isLetter()) return "🌐"
            val first = 0x1F1E6 + (cc[0].code - 'A'.code)
            val second = 0x1F1E6 + (cc[1].code - 'A'.code)
            return String(Character.toChars(first)) + String(Character.toChars(second))
        }

    fun toVpnProfile(): VpnProfile = VpnProfile(
        name = "$flagEmoji $countryName (${host.substringBefore('.')})",
        serverRaw = displayEndpoint,
        username = "vpn",
        password = "vpn",
        domain = "",
        ignoreSslCert = true,
        lastPingMs = if (pingMs > 0) pingMs else -1
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("host", host)
        put("port", port)
        put("ip", ip)
        put("countryName", countryName)
        put("countryCode", countryCode)
        put("speedMbps", speedMbps)
        put("source", source)
        put("pingMs", pingMs)
    }

    companion object {
        fun fromJson(o: JSONObject): FreeServer = FreeServer(
            id = o.optString("id"),
            host = o.optString("host"),
            port = o.optInt("port", 443),
            ip = o.optString("ip"),
            countryName = o.optString("countryName", "Unknown"),
            countryCode = o.optString("countryCode", "UN"),
            speedMbps = o.optDouble("speedMbps", 0.0),
            source = o.optString("source", "VPNGate"),
            pingMs = o.optInt("pingMs", -1)
        )
    }
}
