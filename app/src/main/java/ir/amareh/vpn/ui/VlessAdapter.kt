package ir.amareh.vpn.ui

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import ir.amareh.vpn.databinding.ItemVlessBinding
import ir.amareh.vpn.model.VlessConfig

class VlessAdapter(
    private var palette: ThemePalette,
    private var strings: Strings,
    private val onConnect: (VlessConfig) -> Unit,
    private val onPing: (VlessConfig) -> Unit,
    private val onCopy: (VlessConfig) -> Unit,
    private val onShare: (VlessConfig) -> Unit,
    private val onDelete: (VlessConfig) -> Unit
) : RecyclerView.Adapter<VlessAdapter.VH>() {

    private var items: List<VlessConfig> = emptyList()

    fun submit(list: List<VlessConfig>) {
        items = list
        notifyDataSetChanged()
    }

    fun updateStyle(newPalette: ThemePalette, newStrings: Strings) {
        palette = newPalette
        strings = newStrings
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        return VH(ItemVlessBinding.inflate(LayoutInflater.from(parent.context), parent, false))
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(items[position])

    inner class VH(private val b: ItemVlessBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(c: VlessConfig) {
            val d = b.root.resources.displayMetrics.density
            b.vlessCard.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 17f * d
                setColor(palette.card)
                setStroke((1f * d).toInt(), palette.cardStroke)
            }

            b.tvVlessName.text = c.name
            b.tvVlessName.setTextColor(palette.textPrimary)
            b.tvVlessEndpoint.text = c.displayEndpoint
            b.tvVlessEndpoint.setTextColor(palette.textSecondary)
            b.tvVlessMeta.text = if (c.sni.isNotBlank()) "${c.badgeText} • ${c.sni}" else c.badgeText
            b.tvVlessMeta.setTextColor(palette.textMuted)

            val pColor = when {
                c.lastPingMs > 0 && c.lastPingMs < 250 -> palette.connected
                c.lastPingMs in 250..499 -> palette.accent
                c.lastPingMs >= 500 || c.lastPingMs == -2 -> palette.danger
                else -> palette.textSecondary
            }
            val pBg = when {
                c.lastPingMs > 0 && c.lastPingMs < 250 -> palette.connectedSoft
                c.lastPingMs in 250..499 -> palette.accentSoft
                c.lastPingMs >= 500 || c.lastPingMs == -2 -> palette.dangerSoft
                else -> palette.bgElevated
            }
            b.tvVlessPing.text = when {
                c.lastPingMs > 0 -> "${c.lastPingMs} ms"
                c.lastPingMs == -2 -> "Timeout"
                else -> "Ping"
            }
            b.tvVlessPing.setTextColor(pColor)
            b.tvVlessPing.background = GradientDrawable().apply {
                cornerRadius = 9f * d
                setColor(pBg)
            }
            b.tvVlessPing.setOnClickListener { onPing(c) }

            val chip = { fill: Int ->
                GradientDrawable().apply {
                    cornerRadius = 9f * d
                    setColor(fill)
                    setStroke((1f * d).toInt(), palette.cardStroke)
                }
            }
            b.btnVlessConnect.text = strings.freeConnect
            b.btnVlessConnect.setTextColor(palette.accentFg)
            b.btnVlessConnect.background = GradientDrawable().apply {
                cornerRadius = 9f * d
                setColor(palette.accent)
            }
            b.btnVlessConnect.setOnClickListener { onConnect(c) }

            b.btnVlessCopy.text = strings.t("کپی", "Copy")
            b.btnVlessCopy.setTextColor(palette.textPrimary)
            b.btnVlessCopy.background = chip(palette.bgElevated)
            b.btnVlessCopy.setOnClickListener { onCopy(c) }

            b.btnVlessShare.text = strings.t("ارسال", "Open")
            b.btnVlessShare.setTextColor(palette.accent)
            b.btnVlessShare.background = chip(palette.accentSoft)
            b.btnVlessShare.setOnClickListener { onShare(c) }

            b.btnVlessDelete.text = strings.delete
            b.btnVlessDelete.setTextColor(palette.danger)
            b.btnVlessDelete.background = chip(palette.dangerSoft)
            b.btnVlessDelete.setOnClickListener { onDelete(c) }
        }
    }
}
