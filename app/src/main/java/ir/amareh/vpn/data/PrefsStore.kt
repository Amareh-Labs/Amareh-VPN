package ir.amareh.vpn.data

import android.content.Context
import android.content.SharedPreferences
import ir.amareh.vpn.R
import ir.amareh.vpn.model.AppThemeId
import ir.amareh.vpn.model.VlessConfig
import ir.amareh.vpn.model.VpnProfile
import ir.amareh.vpn.model.VpnSettings
import org.json.JSONArray

class PrefsStore(private val context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadProfiles(): List<VpnProfile> {
        val raw = prefs.getString(KEY_PROFILES, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    add(VpnProfile.fromJson(arr.getJSONObject(i)))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveProfiles(profiles: List<VpnProfile>) {
        val arr = JSONArray()
        for (p in profiles) {
            arr.put(p.toJson())
        }
        prefs.edit().putString(KEY_PROFILES, arr.toString()).apply()
    }

    fun upsertProfile(profile: VpnProfile): List<VpnProfile> {
        val list = loadProfiles().toMutableList()
        val idx = list.indexOfFirst { it.id == profile.id }
        if (idx >= 0) {
            list[idx] = profile
        } else {
            list.add(0, profile)
        }
        saveProfiles(list)
        if (getSelectedProfileId().isNullOrEmpty()) {
            setSelectedProfileId(profile.id)
        }
        return list
    }

    fun deleteProfile(profileId: String): List<VpnProfile> {
        val list = loadProfiles().filterNot { it.id == profileId }
        saveProfiles(list)
        if (getSelectedProfileId() == profileId) {
            setSelectedProfileId(list.firstOrNull()?.id)
        }
        return list
    }

    fun updatePing(profileId: String, pingMs: Int) {
        val list = loadProfiles().map {
            if (it.id == profileId) it.copy(lastPingMs = pingMs) else it
        }
        saveProfiles(list)
    }

    fun getSelectedProfileId(): String? = prefs.getString(KEY_SELECTED_PROFILE, null)

    fun setSelectedProfileId(id: String?) {
        prefs.edit()
            .putString(KEY_SELECTED_PROFILE, id)
            .apply { if (id != null) putString(KEY_ACTIVE_MODE, MODE_SSTP) }
            .apply()
    }

    fun getSelectedVlessId(): String? = prefs.getString(KEY_SELECTED_VLESS, null)

    fun setSelectedVlessId(id: String?) {
        prefs.edit()
            .putString(KEY_SELECTED_VLESS, id)
            .apply { if (id != null) putString(KEY_ACTIVE_MODE, MODE_VLESS) }
            .apply()
    }

    fun getSelectedVless(): VlessConfig? {
        val list = loadVlessConfigs()
        if (list.isEmpty()) return null
        val id = getSelectedVlessId()
        return list.firstOrNull { it.id == id } ?: list.first()
    }

    fun getActiveMode(): String = prefs.getString(KEY_ACTIVE_MODE, MODE_SSTP) ?: MODE_SSTP

    fun setActiveMode(mode: String) {
        prefs.edit().putString(KEY_ACTIVE_MODE, mode).apply()
    }

    fun getSelectedProfile(): VpnProfile? {
        val list = loadProfiles()
        if (list.isEmpty()) return null
        val id = getSelectedProfileId()
        return list.firstOrNull { it.id == id } ?: list.first()
    }

    fun loadSettings(): VpnSettings {
        // One-time migration from v1 defaults that had bypassLan=true (blocked 10.x VPN DNS) and mtu=1400
        if (!prefs.getBoolean(KEY_V2_MIGRATED, false)) {
            prefs.edit()
                .putBoolean(KEY_BYPASS_LAN, false)
                .putBoolean(KEY_BLOCK_IPV6, true)
                .putInt(KEY_MTU, 1300)
                .putBoolean(KEY_V2_MIGRATED, true)
                .apply()
        }
        return VpnSettings(
            theme = AppThemeId.fromKey(prefs.getString(KEY_THEME, AppThemeId.OBSIDIAN_EMBER.key)),
            language = prefs.getString(KEY_LANG, "fa") ?: "fa",
            dnsPrimary = prefs.getString(KEY_DNS_1, "") ?: "",
            dnsSecondary = prefs.getString(KEY_DNS_2, "") ?: "",
            mtu = prefs.getInt(KEY_MTU, 1300).coerceIn(1280, 1500),
            autoReconnect = prefs.getBoolean(KEY_AUTO_RECONNECT, true),
            bypassLan = prefs.getBoolean(KEY_BYPASS_LAN, false),
            blockIpv6Leak = prefs.getBoolean(KEY_BLOCK_IPV6, true)
        )
    }

    fun saveSettings(s: VpnSettings) {
        prefs.edit()
            .putString(KEY_THEME, s.theme.key)
            .putString(KEY_LANG, s.language)
            .putString(KEY_DNS_1, s.dnsPrimary.trim())
            .putString(KEY_DNS_2, s.dnsSecondary.trim())
            .putInt(KEY_MTU, s.mtu.coerceIn(1280, 1500))
            .putBoolean(KEY_AUTO_RECONNECT, s.autoReconnect)
            .putBoolean(KEY_BYPASS_LAN, s.bypassLan)
            .putBoolean(KEY_BLOCK_IPV6, s.blockIpv6Leak)
            .putBoolean(KEY_V2_MIGRATED, true)
            .apply()
    }

    fun loadVlessConfigs(): List<VlessConfig> {
        if (!prefs.getBoolean(KEY_VLESS_SEEDED, false)) {
            val seeded = loadVlessSeed()
            if (seeded.isNotEmpty()) {
                saveVlessConfigs(seeded)
                prefs.edit().putBoolean(KEY_VLESS_SEEDED, true).apply()
                return seeded
            }
        }
        val raw = prefs.getString(KEY_VLESS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    add(VlessConfig.fromJson(arr.getJSONObject(i)))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun loadVlessSeed(): List<VlessConfig> {
        return try {
            val text = context.resources.openRawResource(R.raw.seed_vless_configs)
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
            val arr = JSONArray(text)
            buildList {
                for (i in 0 until arr.length()) {
                    add(VlessConfig.fromJson(arr.getJSONObject(i)))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveVlessConfigs(list: List<VlessConfig>) {
        val arr = JSONArray()
        for (c in list) arr.put(c.toJson())
        prefs.edit().putString(KEY_VLESS, arr.toString()).apply()
    }

    fun upsertVless(config: VlessConfig): List<VlessConfig> {
        val list = loadVlessConfigs().toMutableList()
        val idx = list.indexOfFirst { it.id == config.id || (it.host == config.host && it.port == config.port && it.uuid == config.uuid) }
        if (idx >= 0) list[idx] = config else list.add(0, config)
        saveVlessConfigs(list)
        return list
    }

    fun deleteVless(id: String): List<VlessConfig> {
        val list = loadVlessConfigs().filterNot { it.id == id }
        saveVlessConfigs(list)
        return list
    }

    fun updateVlessPing(id: String, pingMs: Int) {
        saveVlessConfigs(loadVlessConfigs().map { if (it.id == id) it.copy(lastPingMs = pingMs) else it })
    }

    companion object {
        private const val PREFS_NAME = "amareh_vpn_prefs"
        private const val KEY_PROFILES = "profiles_v1"
        private const val KEY_VLESS = "vless_configs_v1"
        private const val KEY_VLESS_SEEDED = "vless_seeded_v1"
        private const val KEY_SELECTED_PROFILE = "selected_profile_id"
        private const val KEY_SELECTED_VLESS = "selected_vless_id"
        private const val KEY_ACTIVE_MODE = "active_mode"
        const val MODE_SSTP = "sstp"
        const val MODE_VLESS = "vless"
        private const val KEY_THEME = "theme_id"
        private const val KEY_LANG = "language"
        private const val KEY_DNS_1 = "dns_primary"
        private const val KEY_DNS_2 = "dns_secondary"
        private const val KEY_MTU = "mtu"
        private const val KEY_AUTO_RECONNECT = "auto_reconnect"
        private const val KEY_BYPASS_LAN = "bypass_lan"
        private const val KEY_BLOCK_IPV6 = "block_ipv6"
        private const val KEY_V2_MIGRATED = "settings_v2_migrated"
    }
}
