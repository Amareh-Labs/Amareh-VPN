package ir.amareh.vpn.model

import org.json.JSONObject
import java.net.URLDecoder
import java.util.UUID

data class VlessConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val rawUri: String,
    val host: String,
    val port: Int,
    val uuid: String,
    val security: String = "reality",
    val network: String = "tcp",
    val sni: String = "",
    val flow: String = "",
    val publicKey: String = "",
    val shortId: String = "",
    val fingerprint: String = "chrome",
    val hostHeader: String = "",
    val path: String = "",
    val serviceName: String = "",
    val alpn: String = "",
    val spiderX: String = "",
    val countryName: String = "Global",
    val countryCode: String = "UN",
    val lastPingMs: Int = -1
) {
    val displayEndpoint: String
        get() = "$host:$port"

    val flagEmoji: String
        get() {
            val cc = countryCode.uppercase().trim()
            if (cc.length != 2 || !cc[0].isLetter() || !cc[1].isLetter()) return "🌐"
            val first = 0x1F1E6 + (cc[0].code - 'A'.code)
            val second = 0x1F1E6 + (cc[1].code - 'A'.code)
            return String(Character.toChars(first)) + String(Character.toChars(second))
        }

    val badgeText: String
        get() = buildString {
            append(network.uppercase())
            if (security.isNotBlank() && security != "none") {
                append(" • ").append(security.uppercase())
            }
            if (flow.isNotBlank()) {
                append(" • ").append(flow.substringAfterLast('-').uppercase())
            }
        }

    /** Generates a clean Xray-core JSON config with native TUN inbound (fd) or SOCKS inbound. */
    fun toXrayJson(tunFd: Int? = null, mtu: Int = 1380): String {
        val outStream = JSONObject().apply {
            put("network", if (network == "raw") "tcp" else network.ifBlank { "tcp" })
            put("security", security.ifBlank { "none" })
            when (security.lowercase()) {
                "reality" -> {
                    put("realitySettings", JSONObject().apply {
                        put("serverName", sni.ifBlank { host })
                        put("fingerprint", fingerprint.ifBlank { "chrome" })
                        put("publicKey", publicKey)
                        put("shortId", shortId)
                        put("spiderX", spiderX.ifBlank { "/" })
                        put("show", false)
                    })
                }
                "tls" -> {
                    put("tlsSettings", JSONObject().apply {
                        put("serverName", sni.ifBlank { host })
                        put("fingerprint", fingerprint.ifBlank { "chrome" })
                        put("allowInsecure", false)
                        if (alpn.isNotBlank() && !alpn.contains("@")) {
                            put("alpn", org.json.JSONArray(alpn.split(',').map { it.trim() }.filter { it.isNotBlank() }))
                        }
                    })
                }
            }
            when (network.lowercase()) {
                "ws" -> {
                    put("wsSettings", JSONObject().apply {
                        put("path", path.ifBlank { "/" })
                        if (hostHeader.isNotBlank() || sni.isNotBlank()) {
                            put("headers", JSONObject().apply {
                                put("Host", hostHeader.ifBlank { sni })
                            })
                        }
                    })
                }
                "grpc" -> {
                    put("grpcSettings", JSONObject().apply {
                        put("serviceName", serviceName.ifBlank { path })
                    })
                }
            }
        }

        val proxyOutbound = JSONObject().apply {
            put("tag", "proxy")
            put("protocol", "vless")
            put("settings", JSONObject().apply {
                put("address", host)
                put("port", port)
                put("id", uuid)
                put("encryption", "none")
                if (flow.isNotBlank()) put("flow", flow)
            })
            put("streamSettings", outStream)
        }

        val inbounds = org.json.JSONArray()
        if (tunFd != null && tunFd >= 0) {
            inbounds.put(JSONObject().apply {
                put("tag", "tun-in")
                put("protocol", "tun")
                put("settings", JSONObject().apply {
                    put("name", "xray0")
                    put("MTU", mtu.coerceIn(1280, 1500))
                })
                put("sniffing", JSONObject().apply {
                    put("enabled", true)
                    put("destOverride", org.json.JSONArray().put("http").put("tls").put("quic"))
                    put("routeOnly", true)
                })
            })
        } else {
            inbounds.put(JSONObject().apply {
                put("tag", "socks")
                put("port", 10808)
                put("listen", "127.0.0.1")
                put("protocol", "socks")
                put("settings", JSONObject().apply {
                    put("auth", "noauth")
                    put("udp", true)
                })
            })
        }

        val outbounds = org.json.JSONArray()
            .put(proxyOutbound)
            .put(JSONObject().apply {
                put("tag", "direct")
                put("protocol", "freedom")
            })
            .put(JSONObject().apply {
                put("tag", "block")
                put("protocol", "blackhole")
            })

        return JSONObject().apply {
            put("log", JSONObject().apply { put("loglevel", "warning") })
            put("dns", JSONObject().apply {
                put("servers", org.json.JSONArray().put("1.1.1.1").put("8.8.8.8"))
            })
            put("inbounds", inbounds)
            put("outbounds", outbounds)
            put("routing", JSONObject().apply {
                put("domainStrategy", "AsIs")
                put("rules", org.json.JSONArray().apply {
                    put(JSONObject().apply {
                        put("type", "field")
                        put("network", "udp")
                        put("port", "443")
                        put("outboundTag", "block")
                    })
                    put(JSONObject().apply {
                        put("type", "field")
                        put("port", "0-65535")
                        put("outboundTag", "proxy")
                    })
                })
            })
        }.toString()
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("rawUri", rawUri)
        put("host", host)
        put("port", port)
        put("uuid", uuid)
        put("security", security)
        put("network", network)
        put("sni", sni)
        put("flow", flow)
        put("publicKey", publicKey)
        put("shortId", shortId)
        put("fingerprint", fingerprint)
        put("hostHeader", hostHeader)
        put("path", path)
        put("serviceName", serviceName)
        put("alpn", alpn)
        put("spiderX", spiderX)
        put("countryName", countryName)
        put("countryCode", countryCode)
        put("lastPingMs", lastPingMs)
    }

    companion object {
        private val COUNTRY_MAP = mapOf(
            "au" to ("Australia" to "AU"),
            "ca" to ("Canada" to "CA"),
            "de" to ("Germany" to "DE"),
            "fr" to ("France" to "FR"),
            "gb" to ("United Kingdom" to "GB"),
            "uk" to ("United Kingdom" to "GB"),
            "hk" to ("Hong Kong" to "HK"),
            "in" to ("India" to "IN"),
            "jp" to ("Japan" to "JP"),
            "kr" to ("South Korea" to "KR"),
            "mx" to ("Mexico" to "MX"),
            "nl" to ("Netherlands" to "NL"),
            "ru" to ("Russia" to "RU"),
            "sg" to ("Singapore" to "SG"),
            "th" to ("Thailand" to "TH"),
            "tr" to ("Turkey" to "TR"),
            "us" to ("United States" to "US"),
            "vn" to ("Vietnam" to "VN")
        )

        private fun decode(s: String): String =
            try {
                URLDecoder.decode(s, "UTF-8")
            } catch (_: Exception) {
                s
            }

        private fun parseCountryFromRemarkOrName(name: String, host: String): Pair<String, String> {
            val lower = name.lowercase()
            val match = Regex("vless-([a-z]{2})[_\\-\\s]").find(lower)
            if (match != null) {
                val cc = match.groupValues[1]
                COUNTRY_MAP[cc]?.let { return it }
            }
            for ((_, pair) in COUNTRY_MAP) {
                if (lower.contains(pair.first.lowercase())) return pair
            }
            return "Global" to "UN"
        }

        fun fromJson(o: JSONObject): VlessConfig {
            val raw = o.optString("rawUri", "")
            val parsedFallback = if (raw.isNotBlank() && o.optString("publicKey").isBlank()) parseUri(raw) else null
            val name = o.optString("name", "VLESS Server")
            val host = o.optString("host", "")
            val guessed = parseCountryFromRemarkOrName(name, host)
            return VlessConfig(
                id = o.optString("id", UUID.randomUUID().toString()),
                name = name,
                rawUri = raw,
                host = host,
                port = o.optInt("port", 443),
                uuid = o.optString("uuid", ""),
                security = o.optString("security", parsedFallback?.security ?: "none"),
                network = o.optString("network", parsedFallback?.network ?: "tcp"),
                sni = o.optString("sni", parsedFallback?.sni ?: ""),
                flow = o.optString("flow", parsedFallback?.flow ?: ""),
                publicKey = o.optString("publicKey", parsedFallback?.publicKey ?: ""),
                shortId = o.optString("shortId", parsedFallback?.shortId ?: ""),
                fingerprint = o.optString("fingerprint", parsedFallback?.fingerprint ?: "chrome"),
                hostHeader = o.optString("hostHeader", parsedFallback?.hostHeader ?: ""),
                path = o.optString("path", parsedFallback?.path ?: ""),
                serviceName = o.optString("serviceName", parsedFallback?.serviceName ?: ""),
                alpn = o.optString("alpn", parsedFallback?.alpn ?: ""),
                spiderX = o.optString("spiderX", parsedFallback?.spiderX ?: ""),
                countryName = o.optString("countryName", "").ifBlank { guessed.first },
                countryCode = o.optString("countryCode", "").ifBlank { guessed.second },
                lastPingMs = o.optInt("lastPingMs", -1)
            )
        }

        /**
         * Parses standard vless://uuid@host:port?type=tcp&security=reality&sni=...&pbk=...&sid=...#Name URIs.
         */
        fun parseUri(input: String): VlessConfig? {
            val trimmed = input.trim()
            if (!trimmed.startsWith("vless://", ignoreCase = true)) return null
            val body = trimmed.substring(8)
            val hashIdx = body.indexOf('#')
            val remark = if (hashIdx >= 0) decode(body.substring(hashIdx + 1)).trim() else ""
            val beforeHash = if (hashIdx >= 0) body.substring(0, hashIdx) else body

            val qIdx = beforeHash.indexOf('?')
            val queryStr = if (qIdx >= 0) beforeHash.substring(qIdx + 1) else ""
            val authority = if (qIdx >= 0) beforeHash.substring(0, qIdx) else beforeHash

            val atIdx = authority.lastIndexOf('@')
            if (atIdx <= 0) return null
            val uuid = authority.substring(0, atIdx).trim()
            val hostPort = authority.substring(atIdx + 1).trim().substringBefore('/')
            val ep = VpnProfile.parseServerAddress(hostPort)
            if (ep.host.isEmpty() || uuid.isEmpty()) return null

            val params = mutableMapOf<String, String>()
            if (queryStr.isNotBlank()) {
                for (pair in queryStr.split('&')) {
                    val eq = pair.indexOf('=')
                    if (eq > 0) {
                        val k = pair.substring(0, eq).lowercase()
                        val v = decode(pair.substring(eq + 1))
                        params[k] = v
                    }
                }
            }

            val security = params["security"].orEmpty().ifBlank { "none" }.lowercase()
            val network = params["type"].orEmpty().ifBlank { "tcp" }.lowercase()
            val sni = params["sni"].orEmpty().ifBlank { params["host"].orEmpty() }
            val flow = params["flow"].orEmpty()
            val name = remark.ifBlank { "${ep.host}:${ep.port}" }
            val (countryName, countryCode) = parseCountryFromRemarkOrName(name, ep.host)

            return VlessConfig(
                name = name,
                rawUri = trimmed,
                host = ep.host,
                port = ep.port,
                uuid = uuid,
                security = security,
                network = network,
                sni = sni,
                flow = flow,
                publicKey = params["pbk"].orEmpty(),
                shortId = params["sid"].orEmpty(),
                fingerprint = params["fp"].orEmpty().ifBlank { "chrome" },
                hostHeader = params["host"].orEmpty(),
                path = params["path"].orEmpty(),
                serviceName = params["servicename"].orEmpty(),
                alpn = params["alpn"].orEmpty(),
                spiderX = params["spx"].orEmpty(),
                countryName = countryName,
                countryCode = countryCode
            )
        }

        fun parseMany(text: String): List<VlessConfig> =
            text.lines()
                .mapNotNull { parseUri(it) }
                .distinctBy { "${it.host}:${it.port}:${it.uuid}" }
    }
}
