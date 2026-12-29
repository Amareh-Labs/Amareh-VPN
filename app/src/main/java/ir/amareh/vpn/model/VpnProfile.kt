package ir.amareh.vpn.model

import org.json.JSONObject
import java.util.UUID

data class VpnProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val serverRaw: String,
    val username: String,
    val password: String,
    val domain: String = "",
    val ignoreSslCert: Boolean = true,
    val lastPingMs: Int = -1,
    val isFavorite: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
) {
    val parsedEndpoint: ParsedEndpoint
        get() = parseServerAddress(serverRaw)

    val host: String
        get() = parsedEndpoint.host

    val port: Int
        get() = parsedEndpoint.port

    val displayEndpoint: String
        get() = if (port == 443) host else "$host:$port"

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("serverRaw", serverRaw)
        put("username", username)
        put("password", password)
        put("domain", domain)
        put("ignoreSslCert", ignoreSslCert)
        put("lastPingMs", lastPingMs)
        put("isFavorite", isFavorite)
        put("createdAt", createdAt)
    }

    /**
     * Compact shareable string format:
     * sstp://username:password@host:port#Name
     * Also accepts pipe format: host:port|username|password|name
     */
    fun toShareString(): String {
        val u = encodeComponent(username)
        val p = encodeComponent(password)
        val n = encodeComponent(name)
        val certFlag = if (ignoreSslCert) "1" else "0"
        val dom = encodeComponent(domain)
        return "sstp://$u:$p@$host:$port?insecure=$certFlag&domain=$dom#$n"
    }

    companion object {
        private fun encodeComponent(s: String): String =
            java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        private fun decodeComponent(s: String): String =
            try {
                java.net.URLDecoder.decode(s, "UTF-8")
            } catch (_: Exception) {
                s
            }

        fun fromJson(obj: JSONObject): VpnProfile = VpnProfile(
            id = obj.optString("id", UUID.randomUUID().toString()),
            name = obj.optString("name", "SSTP Server"),
            serverRaw = obj.optString("serverRaw", ""),
            username = obj.optString("username", ""),
            password = obj.optString("password", ""),
            domain = obj.optString("domain", ""),
            ignoreSslCert = obj.optBoolean("ignoreSslCert", true),
            lastPingMs = obj.optInt("lastPingMs", -1),
            isFavorite = obj.optBoolean("isFavorite", false),
            createdAt = obj.optLong("createdAt", System.currentTimeMillis())
        )

        /**
         * Parses user input in many forgiving formats:
         * - vpn630461743.opengw.net:1378
         * - public-vpn-85.opengw.net
         * - https://example.com:4443/path
         * - sstp://host:port
         * - [2001:db8::1]:443
         */
        fun parseServerAddress(raw: String): ParsedEndpoint {
            var clean = raw.trim()
                .replace('\u200E'.toString(), "")
                .replace('\u200F'.toString(), "")
                .replace("：", ":")

            // Strip scheme if pasted
            clean = clean
                .removePrefix("https://")
                .removePrefix("http://")
                .removePrefix("sstp://")
                .removePrefix("SSTPS://")
                .removePrefix("sstps://")

            // Strip userinfo if someone accidentally pasted user:pass@host:port
            val atIdx = clean.lastIndexOf('@')
            if (atIdx >= 0) {
                clean = clean.substring(atIdx + 1)
            }

            // Strip trailing path/query/fragment
            val slashIdx = clean.indexOfAny(charArrayOf('/', '?', '#'))
            if (slashIdx >= 0) {
                clean = clean.substring(0, slashIdx)
            }

            clean = clean.trim()
            if (clean.isEmpty()) return ParsedEndpoint("", 443)

            // IPv6 bracketed notation [::1]:443
            if (clean.startsWith("[")) {
                val close = clean.indexOf(']')
                if (close > 1) {
                    val host = clean.substring(1, close)
                    val rest = clean.substring(close + 1)
                    val port = if (rest.startsWith(":")) {
                        rest.substring(1).toIntOrNull()?.takeIf { it in 1..65535 } ?: 443
                    } else 443
                    return ParsedEndpoint(host, port)
                }
            }

            val colonIdx = clean.lastIndexOf(':')
            return if (colonIdx > 0 && clean.indexOf(':') == colonIdx) {
                val host = clean.substring(0, colonIdx).trim()
                val portStr = clean.substring(colonIdx + 1).trim()
                val port = portStr.toIntOrNull()?.takeIf { it in 1..65535 } ?: 443
                ParsedEndpoint(host, port)
            } else {
                ParsedEndpoint(clean, 443)
            }
        }

        /**
         * Parses quick-import strings:
         * 1. sstp://user:pass@host:port?insecure=1&domain=DOM#Label
         * 2. host:port|user|pass|label
         * 3. host:port user pass
         * 4. multi-line key: value (Windows / provider style)
         */
        fun parseImportText(input: String): VpnProfile? {
            val trimmed = input.trim()
            if (trimmed.isEmpty()) return null

            // Format 1: sstp:// URI
            if (trimmed.startsWith("sstp://", ignoreCase = true) ||
                trimmed.startsWith("sstps://", ignoreCase = true)
            ) {
                val body = trimmed.substringAfter("://")
                val fragment = if ('#' in body) decodeComponent(body.substringAfter('#')) else ""
                val withoutFrag = body.substringBefore('#')
                val query = if ('?' in withoutFrag) withoutFrag.substringAfter('?') else ""
                val authorityAndPath = withoutFrag.substringBefore('?')
                val authority = authorityAndPath.substringBefore('/')

                var user = ""
                var pass = ""
                val hostPort = if ('@' in authority) {
                    val userInfo = authority.substringBeforeLast('@')
                    user = decodeComponent(userInfo.substringBefore(':'))
                    pass = if (':' in userInfo) decodeComponent(userInfo.substringAfter(':')) else ""
                    authority.substringAfterLast('@')
                } else authority

                val ep = parseServerAddress(hostPort)
                if (ep.host.isEmpty()) return null

                var insecure = true
                var domain = ""
                if (query.isNotEmpty()) {
                    for (pair in query.split('&')) {
                        val k = pair.substringBefore('=').lowercase()
                        val v = if ('=' in pair) decodeComponent(pair.substringAfter('=')) else ""
                        when (k) {
                            "insecure", "ignoressl", "ignorecert" -> insecure = v != "0" && !v.equals("false", true)
                            "domain" -> domain = v
                        }
                    }
                }
                val label = fragment.ifBlank { ep.host.substringBefore('.') }
                return VpnProfile(
                    name = label,
                    serverRaw = if (ep.port == 443) ep.host else "${ep.host}:${ep.port}",
                    username = user,
                    password = pass,
                    domain = domain,
                    ignoreSslCert = insecure
                )
            }

            // Format 2: pipe separated host:port|user|pass(|name)
            if ('|' in trimmed && '\n' !in trimmed) {
                val parts = trimmed.split('|').map { it.trim() }
                if (parts.size >= 3) {
                    val ep = parseServerAddress(parts[0])
                    if (ep.host.isNotEmpty()) {
                        val label = parts.getOrNull(3)?.takeIf { it.isNotBlank() } ?: ep.host.substringBefore('.')
                        return VpnProfile(
                            name = label,
                            serverRaw = if (ep.port == 443) ep.host else "${ep.host}:${ep.port}",
                            username = parts[1],
                            password = parts[2],
                            ignoreSslCert = true
                        )
                    }
                }
            }

            // Format 3: multiline provider style (Server: ..., Username: ..., Password: ...)
            if ('\n' in trimmed) {
                var host = ""
                var user = ""
                var pass = ""
                var name = ""
                var domain = ""
                for (rawLine in trimmed.lines()) {
                    val line = rawLine.trim()
                    if (line.isEmpty()) continue
                    val idx = line.indexOfAny(charArrayOf(':', '='))
                    if (idx > 0) {
                        val key = line.substring(0, idx).trim().lowercase()
                        val valStr = line.substring(idx + 1).trim()
                        when {
                            key in listOf("server", "host", "address", "hostname", "آدرس", "سرور", "کد") -> host = valStr
                            key in listOf("user", "username", "login", "یوزرنیم", "نام کاربری") -> user = valStr
                            key in listOf("pass", "password", "pwd", "پسورد", "رمز", "رمز عبور") -> pass = valStr
                            key in listOf("name", "label", "title", "نام") -> name = valStr
                            key in listOf("domain", "دامنه") -> domain = valStr
                        }
                    }
                }
                if (host.isNotEmpty()) {
                    val ep = parseServerAddress(host)
                    if (ep.host.isNotEmpty()) {
                        return VpnProfile(
                            name = name.ifBlank { ep.host.substringBefore('.') },
                            serverRaw = if (ep.port == 443) ep.host else "${ep.host}:${ep.port}",
                            username = user,
                            password = pass,
                            domain = domain,
                            ignoreSslCert = true
                        )
                    }
                }
            }

            // Format 4: space/tab separated host:port user pass
            val tokens = trimmed.split(Regex("\\s+"))
            if (tokens.size == 1 && ('.' in tokens[0] || ':' in tokens[0])) {
                val ep = parseServerAddress(tokens[0])
                if (ep.host.isNotEmpty()) {
                    return VpnProfile(
                        name = ep.host.substringBefore('.'),
                        serverRaw = if (ep.port == 443) ep.host else "${ep.host}:${ep.port}",
                        username = "vpn",
                        password = "vpn",
                        ignoreSslCert = true
                    )
                }
            }
            if (tokens.size >= 3 && ('.' in tokens[0] || ':' in tokens[0])) {
                val ep = parseServerAddress(tokens[0])
                if (ep.host.isNotEmpty()) {
                    return VpnProfile(
                        name = tokens.getOrNull(3)?.takeIf { it.isNotBlank() } ?: ep.host.substringBefore('.'),
                        serverRaw = if (ep.port == 443) ep.host else "${ep.host}:${ep.port}",
                        username = tokens[1],
                        password = tokens[2],
                        ignoreSslCert = true
                    )
                }
            }
            return null
        }
    }
}

data class ParsedEndpoint(val host: String, val port: Int)
