package ir.amareh.vpn.ui

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import ir.amareh.vpn.databinding.ItemFreeCountryBinding
import ir.amareh.vpn.databinding.ItemFreeServerBinding
import ir.amareh.vpn.model.VlessConfig
import java.util.Locale

class FreeVlessAdapter(
    private var palette: ThemePalette,
    private var strings: Strings,
    private val onConnect: (VlessConfig) -> Unit,
    private val onSave: (VlessConfig) -> Unit,
    private val onPingOne: (VlessConfig) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    sealed class Row {
        data class CountryHeader(
            val countryKey: String,
            val countryName: String,
            val flag: String,
            val count: Int,
            val bestPingMs: Int,
            val expanded: Boolean
        ) : Row()

        data class ConfigItem(val config: VlessConfig) : Row()
    }

    private var allConfigs: List<VlessConfig> = emptyList()
    private val expandedCountries = mutableSetOf<String>()
    private val testingIds = mutableSetOf<String>()
    private var rows: List<Row> = emptyList()

    fun submitConfigs(list: List<VlessConfig>) {
        allConfigs = list
        rebuildRows()
    }

    fun setTesting(id: String, testing: Boolean) {
        if (testing) testingIds.add(id) else testingIds.remove(id)
        notifyDataSetChanged()
    }

    fun updateStyle(newPalette: ThemePalette, newStrings: Strings) {
        palette = newPalette
        strings = newStrings
        notifyDataSetChanged()
    }

    fun toggleCountry(countryKey: String) {
        if (!expandedCountries.remove(countryKey)) {
            expandedCountries.add(countryKey)
        }
        rebuildRows()
    }

    private fun rebuildRows() {
        val grouped = allConfigs.groupBy { it.countryName.ifBlank { "Global" } }
        val sortedCountries = grouped.entries.sortedWith(
            compareBy<Map.Entry<String, List<VlessConfig>>> { entry ->
                val best = entry.value.filter { it.lastPingMs > 0 }.minOfOrNull { it.lastPingMs }
                best ?: Int.MAX_VALUE
            }.thenByDescending { it.value.size }
                .thenBy { it.key.lowercase(Locale.US) }
        )

        val next = mutableListOf<Row>()
        for ((countryName, configs) in sortedCountries) {
            val flag = configs.firstOrNull()?.flagEmoji ?: "🌐"
            val bestPing = configs.filter { it.lastPingMs > 0 }.minOfOrNull { it.lastPingMs } ?: -1
            val isExpanded = expandedCountries.contains(countryName)
            next.add(
                Row.CountryHeader(
                    countryKey = countryName,
                    countryName = countryName,
                    flag = flag,
                    count = configs.size,
                    bestPingMs = bestPing,
                    expanded = isExpanded
                )
            )
            if (isExpanded) {
                val sortedConfigs = configs.sortedWith(
                    compareBy<VlessConfig> { if (it.lastPingMs > 0) it.lastPingMs else Int.MAX_VALUE }
                        .thenBy { it.name.lowercase(Locale.US) }
                )
                for (c in sortedConfigs) {
                    next.add(Row.ConfigItem(c))
                }
            }
        }
        rows = next
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int = when (rows[position]) {
        is Row.CountryHeader -> TYPE_COUNTRY
        is Row.ConfigItem -> TYPE_CONFIG
    }

    override fun getItemCount(): Int = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_COUNTRY) {
            CountryVH(ItemFreeCountryBinding.inflate(inflater, parent, false))
        } else {
            ConfigVH(ItemFreeServerBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is Row.CountryHeader -> (holder as CountryVH).bind(row)
            is Row.ConfigItem -> (holder as ConfigVH).bind(row.config)
        }
    }

    inner class CountryVH(private val b: ItemFreeCountryBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(row: Row.CountryHeader) {
            val d = b.root.resources.displayMetrics.density
            b.countryCard.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 17f * d
                setColor(if (row.expanded) palette.heroStart else palette.card)
                setStroke(
                    if (row.expanded) (1.6f * d).toInt() else (1f * d).toInt(),
                    if (row.expanded) palette.accent else palette.cardStroke
                )
            }
            b.tvCountryFlag.text = row.flag
            b.tvCountryName.text = row.countryName
            b.tvCountryName.setTextColor(palette.textPrimary)
            b.tvCountryCount.text = strings.freeServerCount(row.count)
            b.tvCountryCount.setTextColor(palette.textSecondary)

            val pColor = pingColor(row.bestPingMs)
            val pBg = pingBg(row.bestPingMs)
            b.tvCountryBestPing.text = if (row.bestPingMs > 0) "${row.bestPingMs} ms" else "-- ms"
            b.tvCountryBestPing.setTextColor(pColor)
            b.tvCountryBestPing.background = GradientDrawable().apply {
                cornerRadius = 10f * d
                setColor(pBg)
            }

            b.tvCountryChevron.text = if (row.expanded) "⌃" else "⌄"
            b.tvCountryChevron.setTextColor(if (row.expanded) palette.accent else palette.textSecondary)

            b.countryCard.setOnClickListener { toggleCountry(row.countryKey) }
        }
    }

    inner class ConfigVH(private val b: ItemFreeServerBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(c: VlessConfig) {
            val d = b.root.resources.displayMetrics.density
            b.freeServerCard.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 15f * d
                setColor(palette.bgElevated)
                setStroke((1f * d).toInt(), palette.cardStroke)
            }
            b.tvFreeFlag.text = c.flagEmoji
            b.tvFreeHost.text = c.displayEndpoint
            b.tvFreeHost.setTextColor(palette.textPrimary)

            val sniPart = if (c.sni.isNotBlank()) " • ${c.sni}" else ""
            b.tvFreeIp.text = "${c.badgeText}$sniPart"
            b.tvFreeIp.setTextColor(palette.textSecondary)

            b.tvFreeCountryTag.text = "${c.countryName} • ${c.name}"
            b.tvFreeCountryTag.setTextColor(palette.textMuted)

            val isTesting = testingIds.contains(c.id)
            val pingLabel = when {
                isTesting -> "..."
                c.lastPingMs > 0 -> "${c.lastPingMs} ms"
                c.lastPingMs == -2 -> "Timeout"
                else -> "Ping"
            }
            b.tvFreePing.text = pingLabel
            b.tvFreePing.setTextColor(pingColor(c.lastPingMs))
            b.tvFreePing.background = GradientDrawable().apply {
                cornerRadius = 9f * d
                setColor(pingBg(c.lastPingMs))
            }
            b.tvFreePing.setOnClickListener { onPingOne(c) }

            b.btnFreeSave.text = strings.freeSave
            b.btnFreeSave.setTextColor(palette.textPrimary)
            b.btnFreeSave.background = GradientDrawable().apply {
                cornerRadius = 10f * d
                setColor(palette.card)
                setStroke((1f * d).toInt(), palette.cardStroke)
            }
            b.btnFreeSave.setOnClickListener { onSave(c) }

            b.btnFreeConnect.text = strings.freeConnect
            b.btnFreeConnect.setTextColor(palette.accentFg)
            b.btnFreeConnect.background = GradientDrawable().apply {
                cornerRadius = 10f * d
                setColor(palette.accent)
            }
            b.btnFreeConnect.setOnClickListener { onConnect(c) }
        }
    }

    private fun pingColor(ms: Int): Int = when {
        ms > 0 && ms < 250 -> palette.connected
        ms in 250..499 -> palette.accent
        ms >= 500 || ms == -2 -> palette.danger
        else -> palette.textSecondary
    }

    private fun pingBg(ms: Int): Int = when {
        ms > 0 && ms < 250 -> palette.connectedSoft
        ms in 250..499 -> palette.accentSoft
        ms >= 500 || ms == -2 -> palette.dangerSoft
        else -> palette.card
    }

    companion object {
        private const val TYPE_COUNTRY = 0
        private const val TYPE_CONFIG = 1
    }
}
