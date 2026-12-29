package ir.amareh.vpn.ui

import android.graphics.Color
import ir.amareh.vpn.model.AppThemeId

data class ThemePalette(
    val id: AppThemeId,
    val displayName: String,
    val bg: Int,
    val bgElevated: Int,
    val card: Int,
    val cardStroke: Int,
    val heroStart: Int,
    val heroEnd: Int,
    val accent: Int,
    val accentDeep: Int,
    val accentSoft: Int,
    val accentFg: Int,
    val connected: Int,
    val connectedSoft: Int,
    val danger: Int,
    val dangerSoft: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val textMuted: Int,
    val navBg: Int
)

object ThemeManager {
    val allIds: List<AppThemeId> = AppThemeId.values().toList()

    fun palette(id: AppThemeId): ThemePalette = when (id) {
        AppThemeId.OBSIDIAN_EMBER -> ThemePalette(
            id, "Ember",
            Color.parseColor("#141213"), Color.parseColor("#1B1819"),
            Color.parseColor("#211D1E"), Color.parseColor("#3E2429"),
            Color.parseColor("#281D1E"), Color.parseColor("#171415"),
            Color.parseColor("#E3651D"), Color.parseColor("#750E21"),
            Color.parseColor("#2DE3651D"), Color.parseColor("#FFFFFF"),
            Color.parseColor("#BED754"), Color.parseColor("#26BED754"),
            Color.parseColor("#F87171"), Color.parseColor("#26F87171"),
            Color.parseColor("#F6F3EF"), Color.parseColor("#ACA3A0"),
            Color.parseColor("#756D6B"), Color.parseColor("#191617")
        )
        AppThemeId.FX_DARK_GLASS -> ThemePalette(
            id, "FX Glass",
            Color.parseColor("#070B14"), Color.parseColor("#0D1526"),
            Color.parseColor("#111B30"), Color.parseColor("#223455"),
            Color.parseColor("#14223B"), Color.parseColor("#0A101E"),
            Color.parseColor("#22D3EE"), Color.parseColor("#2563EB"),
            Color.parseColor("#2622D3EE"), Color.parseColor("#04101B"),
            Color.parseColor("#34D399"), Color.parseColor("#2434D399"),
            Color.parseColor("#FB7185"), Color.parseColor("#26FB7185"),
            Color.parseColor("#F1F5F9"), Color.parseColor("#94A3B8"),
            Color.parseColor("#64748B"), Color.parseColor("#0C1322")
        )
        AppThemeId.AMAREH_EDITORIAL -> ThemePalette(
            id, "Amareh",
            Color.parseColor("#0D0D0B"), Color.parseColor("#141411"),
            Color.parseColor("#1A1915"), Color.parseColor("#353226"),
            Color.parseColor("#211F16"), Color.parseColor("#10100D"),
            Color.parseColor("#F9D824"), Color.parseColor("#B89808"),
            Color.parseColor("#28F9D824"), Color.parseColor("#0D0D0B"),
            Color.parseColor("#4ADE80"), Color.parseColor("#244ADE80"),
            Color.parseColor("#FB7185"), Color.parseColor("#26FB7185"),
            Color.parseColor("#FAF7EC"), Color.parseColor("#AEA998"),
            Color.parseColor("#736E5F"), Color.parseColor("#12120F")
        )
        AppThemeId.MIDNIGHT_VIOLET -> ThemePalette(
            id, "Violet",
            Color.parseColor("#0B0914"), Color.parseColor("#131022"),
            Color.parseColor("#18142B"), Color.parseColor("#34285B"),
            Color.parseColor("#20183D"), Color.parseColor("#0D0B18"),
            Color.parseColor("#A855F7"), Color.parseColor("#581C87"),
            Color.parseColor("#2DA855F7"), Color.parseColor("#FFFFFF"),
            Color.parseColor("#38BDF8"), Color.parseColor("#2438BDF8"),
            Color.parseColor("#FB7185"), Color.parseColor("#26FB7185"),
            Color.parseColor("#F5F3FF"), Color.parseColor("#B2A7CE"),
            Color.parseColor("#7A6F99"), Color.parseColor("#100D1D")
        )
        AppThemeId.EMERALD_TERMINAL -> ThemePalette(
            id, "Emerald",
            Color.parseColor("#060B09"), Color.parseColor("#0C1511"),
            Color.parseColor("#101D17"), Color.parseColor("#213D30"),
            Color.parseColor("#14261E"), Color.parseColor("#08100C"),
            Color.parseColor("#10B981"), Color.parseColor("#047857"),
            Color.parseColor("#2810B981"), Color.parseColor("#060B09"),
            Color.parseColor("#F59E0B"), Color.parseColor("#26F59E0B"),
            Color.parseColor("#FB7185"), Color.parseColor("#26FB7185"),
            Color.parseColor("#ECFDF5"), Color.parseColor("#94B3A5"),
            Color.parseColor("#5F7E70"), Color.parseColor("#0A120E")
        )
        AppThemeId.TOKYO_NEON -> ThemePalette(
            id, "Tokyo",
            Color.parseColor("#090812"), Color.parseColor("#121022"),
            Color.parseColor("#17142B"), Color.parseColor("#3C234A"),
            Color.parseColor("#241535"), Color.parseColor("#0C0B17"),
            Color.parseColor("#FF2E88"), Color.parseColor("#9D174D"),
            Color.parseColor("#2DFF2E88"), Color.parseColor("#FFFFFF"),
            Color.parseColor("#00F5D4"), Color.parseColor("#2400F5D4"),
            Color.parseColor("#FF6B6B"), Color.parseColor("#26FF6B6B"),
            Color.parseColor("#FDF2F8"), Color.parseColor("#C2A7BC"),
            Color.parseColor("#856D81"), Color.parseColor("#0E0C1A")
        )
        AppThemeId.CRIMSON_VELVET -> ThemePalette(
            id, "Crimson",
            Color.parseColor("#12090B"), Color.parseColor("#1B0E11"),
            Color.parseColor("#221216"), Color.parseColor("#4C212A"),
            Color.parseColor("#2C1319"), Color.parseColor("#140B0D"),
            Color.parseColor("#F43F5E"), Color.parseColor("#881337"),
            Color.parseColor("#2DF43F5E"), Color.parseColor("#FFFFFF"),
            Color.parseColor("#FBBF24"), Color.parseColor("#26FBBF24"),
            Color.parseColor("#FCA5A5"), Color.parseColor("#26FCA5A5"),
            Color.parseColor("#FFF1F2"), Color.parseColor("#C0A1A7"),
            Color.parseColor("#85696F"), Color.parseColor("#160C0E")
        )
        AppThemeId.ARCTIC_COBALT -> ThemePalette(
            id, "Cobalt",
            Color.parseColor("#070D17"), Color.parseColor("#0D1729"),
            Color.parseColor("#121F36"), Color.parseColor("#253D66"),
            Color.parseColor("#162847"), Color.parseColor("#09111F"),
            Color.parseColor("#3B82F6"), Color.parseColor("#1D4ED8"),
            Color.parseColor("#2D3B82F6"), Color.parseColor("#FFFFFF"),
            Color.parseColor("#2DD4BF"), Color.parseColor("#242DD4BF"),
            Color.parseColor("#FB7185"), Color.parseColor("#26FB7185"),
            Color.parseColor("#EFF6FF"), Color.parseColor("#9CB3D4"),
            Color.parseColor("#677FA3"), Color.parseColor("#0B1321")
        )
        AppThemeId.COPPER_SLATE -> ThemePalette(
            id, "Copper",
            Color.parseColor("#11100F"), Color.parseColor("#191715"),
            Color.parseColor("#211E1B"), Color.parseColor("#45382B"),
            Color.parseColor("#2A221A"), Color.parseColor("#141210"),
            Color.parseColor("#F59E0B"), Color.parseColor("#B45309"),
            Color.parseColor("#2BF59E0B"), Color.parseColor("#11100F"),
            Color.parseColor("#34D399"), Color.parseColor("#2434D399"),
            Color.parseColor("#F87171"), Color.parseColor("#26F87171"),
            Color.parseColor("#FAF6F0"), Color.parseColor("#B5A798"),
            Color.parseColor("#7D7165"), Color.parseColor("#161412")
        )
        AppThemeId.OBSIDIAN_GOLD -> ThemePalette(
            id, "Gold",
            Color.parseColor("#0A0D12"), Color.parseColor("#121720"),
            Color.parseColor("#161C27"), Color.parseColor("#3C3623"),
            Color.parseColor("#212224"), Color.parseColor("#0C1016"),
            Color.parseColor("#D4AF37"), Color.parseColor("#8C6F17"),
            Color.parseColor("#2CD4AF37"), Color.parseColor("#0A0D12"),
            Color.parseColor("#10B981"), Color.parseColor("#2410B981"),
            Color.parseColor("#F43F5E"), Color.parseColor("#26F43F5E"),
            Color.parseColor("#F8FAFC"), Color.parseColor("#A5B0C0"),
            Color.parseColor("#6E7989"), Color.parseColor("#0E1219")
        )
        AppThemeId.SYNTHWAVE_DUSK -> ThemePalette(
            id, "Synth",
            Color.parseColor("#110A19"), Color.parseColor("#190F25"),
            Color.parseColor("#201430"), Color.parseColor("#472959"),
            Color.parseColor("#2B163C"), Color.parseColor("#130C1C"),
            Color.parseColor("#FB7185"), Color.parseColor("#9F1239"),
            Color.parseColor("#2DFB7185"), Color.parseColor("#FFFFFF"),
            Color.parseColor("#22D3EE"), Color.parseColor("#2422D3EE"),
            Color.parseColor("#FCA5A5"), Color.parseColor("#26FCA5A5"),
            Color.parseColor("#FDF4FF"), Color.parseColor("#BEA8CE"),
            Color.parseColor("#846E94"), Color.parseColor("#160E20")
        )
        AppThemeId.NORDIC_FOREST -> ThemePalette(
            id, "Forest",
            Color.parseColor("#0A110F"), Color.parseColor("#111C18"),
            Color.parseColor("#16241F"), Color.parseColor("#2A453B"),
            Color.parseColor("#1B2F28"), Color.parseColor("#0C1412"),
            Color.parseColor("#4ADE80"), Color.parseColor("#15803D"),
            Color.parseColor("#284ADE80"), Color.parseColor("#0A110F"),
            Color.parseColor("#60A5FA"), Color.parseColor("#2460A5FA"),
            Color.parseColor("#FB7185"), Color.parseColor("#26FB7185"),
            Color.parseColor("#F0FDF4"), Color.parseColor("#9BB8AA"),
            Color.parseColor("#668274"), Color.parseColor("#0E1714")
        )
        AppThemeId.GRAPHITE_MINT -> ThemePalette(
            id, "Mint",
            Color.parseColor("#0F1214"), Color.parseColor("#161B1E"),
            Color.parseColor("#1C2226"), Color.parseColor("#313E44"),
            Color.parseColor("#202B2E"), Color.parseColor("#121619"),
            Color.parseColor("#2DD4BF"), Color.parseColor("#0F766E"),
            Color.parseColor("#282DD4BF"), Color.parseColor("#0F1214"),
            Color.parseColor("#A3E635"), Color.parseColor("#24A3E635"),
            Color.parseColor("#F87171"), Color.parseColor("#26F87171"),
            Color.parseColor("#F1F5F9"), Color.parseColor("#9AA9B2"),
            Color.parseColor("#677780"), Color.parseColor("#13171A")
        )
    }
}
