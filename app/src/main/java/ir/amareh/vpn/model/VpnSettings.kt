package ir.amareh.vpn.model

enum class AppThemeId(val key: String) {
    OBSIDIAN_EMBER("obsidian_ember"),     // 1. FastDrop signature
    FX_DARK_GLASS("fx_dark_glass"),       // 2. TradePulse signature
    AMAREH_EDITORIAL("amareh_editorial"), // 3. Amareh Labs signature
    MIDNIGHT_VIOLET("midnight_violet"),   // 4. Deep purple + sky
    EMERALD_TERMINAL("emerald_terminal"), // 5. Bloomberg emerald + amber
    TOKYO_NEON("tokyo_neon"),             // 6. Cyber pink + teal
    CRIMSON_VELVET("crimson_velvet"),     // 7. Velvet crimson + gold
    ARCTIC_COBALT("arctic_cobalt"),       // 8. Cobalt blue + aqua
    COPPER_SLATE("copper_slate"),         // 9. Warm copper + mint
    OBSIDIAN_GOLD("obsidian_gold"),       // 10. Luxury obsidian + gold
    SYNTHWAVE_DUSK("synthwave_dusk"),     // 11. Sunset rose + cyan
    NORDIC_FOREST("nordic_forest"),       // 12. Nordic pine + sky
    GRAPHITE_MINT("graphite_mint");       // 13. Minimal graphite + mint

    companion object {
        fun fromKey(key: String?): AppThemeId =
            values().firstOrNull { it.key == key } ?: OBSIDIAN_EMBER
    }
}

data class VpnSettings(
    val theme: AppThemeId = AppThemeId.OBSIDIAN_EMBER,
    val language: String = "fa", // "fa" or "en"
    val dnsPrimary: String = "", // Empty = use fast public Anycast DNS (1.1.1.1 / 8.8.8.8)
    val dnsSecondary: String = "",
    val mtu: Int = 1300,
    val autoReconnect: Boolean = true,
    val bypassLan: Boolean = false,
    val blockIpv6Leak: Boolean = true
)
