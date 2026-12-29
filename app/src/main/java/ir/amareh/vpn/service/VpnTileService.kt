package ir.amareh.vpn.service

import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import ir.amareh.vpn.data.PrefsStore
import ir.amareh.vpn.model.VpnStateBus
import ir.amareh.vpn.ui.MainActivity

class VpnTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val snap = VpnStateBus.snapshot.value
        if (snap.isActive) {
            val stopIntent = Intent(this, AmarehVpnService::class.java).apply {
                action = AmarehVpnService.ACTION_DISCONNECT
            }
            startService(stopIntent)
            qsTile?.apply {
                state = Tile.STATE_INACTIVE
                updateTile()
            }
            return
        }

        val prepare = VpnService.prepare(this)
        val profile = PrefsStore(this).getSelectedProfile()
        if (prepare != null || profile == null) {
            val open = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(
                    this,
                    10,
                    open,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(open)
            }
            return
        }

        val startIntent = Intent(this, AmarehVpnService::class.java).apply {
            action = AmarehVpnService.ACTION_CONNECT
            putExtra(AmarehVpnService.EXTRA_PROFILE_ID, profile.id)
        }
        ContextCompat.startForegroundService(this, startIntent)
        qsTile?.apply {
            state = Tile.STATE_ACTIVE
            label = profile.name
            updateTile()
        }
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val snap = VpnStateBus.snapshot.value
        tile.state = if (snap.isActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (snap.isActive && snap.activeProfileName.isNotBlank()) {
            snap.activeProfileName
        } else {
            "Amareh VPN"
        }
        tile.updateTile()
    }
}
