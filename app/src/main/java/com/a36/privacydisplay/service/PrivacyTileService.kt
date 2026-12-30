package com.a36.privacydisplay.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.a36.privacydisplay.R
import com.a36.privacydisplay.data.PrivacyMode
import com.a36.privacydisplay.data.PrivacyPreferences
import com.a36.privacydisplay.ui.MainActivity

class PrivacyTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pending = PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                startActivityAndCollapse(pending)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
            return
        }

        val prefs = PrivacyPreferences(this)
        val currentlyActive = PrivacyOverlayService.isRunning && prefs.isEnabled
        if (currentlyActive) {
            PrivacyOverlayService.startAction(this, PrivacyOverlayService.ACTION_STOP)
            updateTileUi(active = false, mode = prefs.mode)
        } else {
            PrivacyOverlayService.startAction(this, PrivacyOverlayService.ACTION_START)
            updateTileUi(active = true, mode = prefs.mode)
        }
    }

    private fun refreshTile() {
        val prefs = PrivacyPreferences(this)
        val active = PrivacyOverlayService.isRunning && prefs.isEnabled
        updateTileUi(active = active, mode = prefs.mode)
    }

    private fun updateTileUi(active: Boolean, mode: PrivacyMode) {
        val tile = qsTile ?: return
        tile.label = getString(R.string.tile_label)
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (active) {
                when (mode) {
                    PrivacyMode.FILTER -> getString(R.string.mode_filter)
                    PrivacyMode.CURTAIN -> getString(R.string.mode_curtain)
                    PrivacyMode.MAXIMUM -> getString(R.string.mode_maximum)
                }
            } else {
                getString(R.string.state_off)
            }
        }
        tile.updateTile()
    }
}
