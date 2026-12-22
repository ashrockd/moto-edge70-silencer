package com.ashrockd.motosilencer

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Optional Quick Settings tile showing the active mode and letting users cycle with one tap.
 */
class SilencerTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        DebugLog.i("Tile", "Quick Settings tile clicked")
        RingerController.executeAction(this, KeyAction.CYCLE, "QSTile")
        updateTile()
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val mode = RingerController.getCurrentMode(this)
        tile.label = mode.label
        tile.state = when (mode) {
            AlertMode.RING -> Tile.STATE_INACTIVE
            AlertMode.VIBRATE, AlertMode.SILENT, AlertMode.DND -> Tile.STATE_ACTIVE
        }
        val iconRes = when (mode) {
            AlertMode.RING -> R.drawable.ic_mode_ring
            AlertMode.VIBRATE -> R.drawable.ic_mode_vibrate
            AlertMode.SILENT -> R.drawable.ic_mode_silent
            AlertMode.DND -> R.drawable.ic_mode_dnd
        }
        tile.icon = Icon.createWithResource(this, iconRes)
        tile.updateTile()
    }

    companion object {
        fun requestRefresh(context: Context) {
            runCatching {
                requestListeningState(
                    context,
                    ComponentName(context, SilencerTileService::class.java)
                )
            }
        }
    }
}
