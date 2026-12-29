package ir.amareh.vpn.ui

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import ir.amareh.vpn.databinding.ItemProfileBinding
import ir.amareh.vpn.model.VpnProfile

class ProfileAdapter(
    private var palette: ThemePalette,
    private var strings: Strings,
    private val onSelect: (VpnProfile) -> Unit,
    private val onShare: (VpnProfile) -> Unit,
    private val onEdit: (VpnProfile) -> Unit,
    private val onDelete: (VpnProfile) -> Unit
) : RecyclerView.Adapter<ProfileAdapter.VH>() {

    private var items: List<VpnProfile> = emptyList()
    private var selectedId: String? = null

    fun submit(list: List<VpnProfile>, selectedProfileId: String?) {
        items = list
        selectedId = selectedProfileId
        notifyDataSetChanged()
    }

    fun updateStyle(newPalette: ThemePalette, newStrings: Strings) {
        palette = newPalette
        strings = newStrings
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemProfileBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(items[position])

    inner class VH(private val b: ItemProfileBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(p: VpnProfile) {
            val isSelected = p.id == selectedId
            val d = b.root.resources.displayMetrics.density

            b.profileCard.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18f * d
                setColor(palette.card)
                setStroke(
                    if (isSelected) (1.8f * d).toInt() else (1f * d).toInt(),
                    if (isSelected) palette.accent else palette.cardStroke
                )
            }

            b.dotSelected.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (isSelected) palette.connected else palette.textMuted)
            }

            b.tvProfileName.text = p.name
            b.tvProfileName.setTextColor(palette.textPrimary)
            b.tvProfileEndpoint.text = p.displayEndpoint
            b.tvProfileEndpoint.setTextColor(palette.textSecondary)

            val sslTag = if (p.ignoreSslCert) "SSL-Any" else "SSL-Strict"
            b.tvProfileMeta.text = "user: ${p.username.ifBlank { "—" }} • $sslTag"
            b.tvProfileMeta.setTextColor(palette.textMuted)

            val pingColor = when {
                p.lastPingMs <= 0 -> palette.textMuted
                p.lastPingMs < 220 -> palette.connected
                p.lastPingMs < 450 -> palette.accent
                else -> palette.danger
            }
            b.tvProfilePing.text = if (p.lastPingMs > 0) "${p.lastPingMs} ms" else "-- ms"
            b.tvProfilePing.setTextColor(pingColor)
            b.tvProfilePing.background = GradientDrawable().apply {
                cornerRadius = 10f * d
                setColor(
                    when {
                        p.lastPingMs <= 0 -> palette.bgElevated
                        p.lastPingMs < 220 -> palette.connectedSoft
                        p.lastPingMs < 450 -> palette.accentSoft
                        else -> palette.dangerSoft
                    }
                )
            }

            val chipBg = { strokeColor: Int, fillColor: Int ->
                GradientDrawable().apply {
                    cornerRadius = 9f * d
                    setColor(fillColor)
                    setStroke((1f * d).toInt(), strokeColor)
                }
            }

            b.btnProfileShare.text = strings.share
            b.btnProfileShare.setTextColor(palette.textPrimary)
            b.btnProfileShare.background = chipBg(palette.cardStroke, palette.bgElevated)

            b.btnProfileEdit.text = strings.edit
            b.btnProfileEdit.setTextColor(palette.accent)
            b.btnProfileEdit.background = chipBg(palette.cardStroke, palette.accentSoft)

            b.btnProfileDelete.text = strings.delete
            b.btnProfileDelete.setTextColor(palette.danger)
            b.btnProfileDelete.background = chipBg(palette.cardStroke, palette.dangerSoft)

            b.profileCard.setOnClickListener { onSelect(p) }
            b.btnProfileShare.setOnClickListener { onShare(p) }
            b.btnProfileEdit.setOnClickListener { onEdit(p) }
            b.btnProfileDelete.setOnClickListener { onDelete(p) }
        }
    }
}
