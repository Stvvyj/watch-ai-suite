package com.watchai.app.call

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * OriginOS Control Center Quick Settings tile for 1-tap toggle of WatchAI voice call.
 */
class WatchAiTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        WatchAiSessionService.toggleCall(this)
        syncTile()
    }

    private fun syncTile() {
        val tile = qsTile ?: return
        val active = SessionStateHolder.state.value.isCallActive
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (active) "AI 通話中" else "手錶 AI 通話"
        tile.updateTile()
    }
}
