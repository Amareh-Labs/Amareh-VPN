package ir.amareh.vpn.data

import android.content.Context
import ir.amareh.vpn.R
import ir.amareh.vpn.model.FreeServer
import ir.amareh.vpn.model.VpnProfile
import org.json.JSONArray
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.regex.Pattern

/**
 * Fetches live free MS-SSTP servers from VPN Gate (official HTML table for exact SSTP host:port,
 * with automatic fallback to the official VPN Gate CSV API).
 * Note: ipspeed.info is behind a Cloudflare browser check, so we provide a direct browser link
 * for manual copy/import instead of bypassing any anti-bot challenge.
 */
object FreeServerRepository {

    private const val PREFS_NAME = "amareh_free_servers_cache"
    private const val KEY_LIST = "servers_v2"
    private const val KEY_UPDATED_AT = "updated_at_ms"

    private const val VPNGATE_HTML_URL = "https://www.vpngate.net/en/"
    private const val VPNGATE_CSV_URL = "https://www.vpngate.net/api/iphone/"
    const val IPSPEED_URL = "https://ipspeed.info/free-sstp.php"

    private val FLAG_PATTERN = Pattern.compile("flags/([A-Za-z]{2})\\.png", Pattern.CASE_INSENSITIVE)
    private val COUNTRY_PATTERN = Pattern.compile("flags/[A-Za-z]{2}\\.png[^>]*><br>([^<]+)", Pattern.CASE_INSENSITIVE)
    private val SSTP_HOST_PATTERN = Pattern.compile("SSTP Hostname\\s*:<br\\s*/?>\\s*<b><span[^>]*>\\s*([a-zA-Z0-9._-]+(?::\\d+)?)\\s*</span></b>", Pattern.CASE_INSENSITIVE)
    private val IP_PATTERN = Pattern.compile("\\b((?:\\d{1,3}\\.){3}\\d{1,3})\\b")
    private val SPEED_PATTERN = Pattern.compile("([0-9.,]+)\\s*Mbps", Pattern.CASE_INSENSITIVE)

    fun loadCache(context: Context): List<FreeServer> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_LIST, null)
        val cached = if (raw != null) {
            try {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        add(FreeServer.fromJson(arr.getJSONObject(i)))
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        } else emptyList()
        return cached.ifEmpty { loadSeed(context) }
    }

    /**
     * Loads the bundled snapshot of verified live VPN Gate MS-SSTP servers so the Free tab
     * is ALWAYS populated immediately even when vpngate.net is blocked on mobile data.
     */
    fun loadSeed(context: Context): List<FreeServer> {
        return try {
            val text = context.resources.openRawResource(R.raw.seed_sstp_servers)
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
            val arr = JSONArray(text)
            buildList {
                for (i in 0 until arr.length()) {
                    add(FreeServer.fromJson(arr.getJSONObject(i)))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveCache(context: Context, list: List<FreeServer>) {
        val arr = JSONArray()
        for (s in list) arr.put(s.toJson())
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LIST, arr.toString())
            .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
            .apply()
    }

    fun fetchAllLive(): List<FreeServer> {
        val result = linkedMapOf<String, FreeServer>()

        // 1. Official VPN Gate HTML table (contains exact MS-SSTP hostnames + custom ports!)
        try {
            val html = httpGet(VPNGATE_HTML_URL, 15_000)
            for (s in parseVpnGateHtml(html)) {
                result[s.displayEndpoint.lowercase(Locale.US)] = s
            }
        } catch (_: Exception) {
            // Fall through to CSV API
        }

        // 2. Fallback / supplement from official VPN Gate CSV API
        if (result.size < 10) {
            try {
                val csv = httpGet(VPNGATE_CSV_URL, 15_000)
                for (s in parseVpnGateCsv(csv)) {
                    val key = s.displayEndpoint.lowercase(Locale.US)
                    if (!result.containsKey(key)) {
                        result[key] = s
                    }
                }
            } catch (_: Exception) {
            }
        }

        return result.values.sortedWith(
            compareBy<FreeServer> { it.countryName.lowercase(Locale.US) }
                .thenByDescending { it.speedMbps }
        )
    }

    fun parseVpnGateHtml(html: String): List<FreeServer> {
        val out = mutableListOf<FreeServer>()
        val rows = html.split("<tr", ignoreCase = true)
        for (row in rows) {
            if (!row.contains("SSTP Hostname", ignoreCase = true)) continue

            val sstpM = SSTP_HOST_PATTERN.matcher(row)
            if (!sstpM.find()) continue
            val rawSstp = sstpM.group(1)?.trim() ?: continue
            val ep = VpnProfile.parseServerAddress(rawSstp)
            if (ep.host.isEmpty()) continue

            val flagM = FLAG_PATTERN.matcher(row)
            val cc = if (flagM.find()) flagM.group(1)?.uppercase(Locale.US) ?: "UN" else "UN"

            val countryM = COUNTRY_PATTERN.matcher(row)
            val countryRaw = if (countryM.find()) {
                countryM.group(1)?.replace("&amp;", "&")?.trim().orEmpty()
            } else cc
            val countryName = normalizeCountryName(countryRaw, cc)

            val ipM = IP_PATTERN.matcher(row)
            val ip = if (ipM.find()) ipM.group(1).orEmpty() else ""

            val speedM = SPEED_PATTERN.matcher(row)
            val speed = if (speedM.find()) {
                speedM.group(1)?.replace(",", "")?.toDoubleOrNull() ?: 0.0
            } else 0.0

            val id = "${ep.host}:${ep.port}"
            out.add(
                FreeServer(
                    id = id,
                    host = ep.host,
                    port = ep.port,
                    ip = ip,
                    countryName = countryName,
                    countryCode = cc,
                    speedMbps = speed,
                    source = "VPNGate"
                )
            )
        }
        return out
    }

    fun parseVpnGateCsv(csv: String): List<FreeServer> {
        val out = mutableListOf<FreeServer>()
        for (line in csv.lineSequence()) {
            if (line.isBlank() || line.startsWith("*") || line.startsWith("#")) continue
            val cols = line.split(',')
            if (cols.size < 8) continue
            val hostPart = cols[0].trim()
            val ip = cols[1].trim()
            val speedBps = cols[4].trim().toDoubleOrNull() ?: 0.0
            val countryLong = cols[5].trim()
            val countryShort = cols[6].trim().uppercase(Locale.US)
            if (hostPart.isEmpty() || ip.isEmpty()) continue

            val fqdn = if (hostPart.endsWith(".opengw.net", ignoreCase = true)) {
                hostPart
            } else {
                "$hostPart.opengw.net"
            }
            out.add(
                FreeServer(
                    id = "$fqdn:443",
                    host = fqdn,
                    port = 443,
                    ip = ip,
                    countryName = normalizeCountryName(countryLong, countryShort),
                    countryCode = countryShort.ifBlank { "UN" },
                    speedMbps = speedBps / 1_000_000.0,
                    source = "VPNGate"
                )
            )
        }
        return out
    }

    private fun normalizeCountryName(name: String, code: String): String {
        val clean = name.trim()
        return when {
            clean.contains("Korea", ignoreCase = true) -> "South Korea"
            clean.contains("Russian", ignoreCase = true) -> "Russia"
            clean.contains("United States", ignoreCase = true) -> "United States"
            clean.contains("United Kingdom", ignoreCase = true) -> "United Kingdom"
            clean.contains("Viet Nam", ignoreCase = true) -> "Vietnam"
            clean.isNotBlank() -> clean
            else -> code
        }
    }

    private fun httpGet(urlStr: String, timeoutMs: Int): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36")
            setRequestProperty("Accept", "text/html,text/plain,*/*")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
