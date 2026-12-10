package com.newyear.snow

import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class SnowTile : TileService() {
    override fun onStartListening() {
        refresh()
    }

    override fun onClick() {
        val on = !SnowService.snowOn(this)
        getSharedPreferences("snow", MODE_PRIVATE).edit().putBoolean("enabled", on).apply()
        SnowService.instance?.updateVisibility()
        refresh()
    }

    private fun refresh() {
        val t = qsTile ?: return
        t.label = "Снег"
        t.icon = Icon.createWithResource(this, R.drawable.ic_snow)
        t.state = if (SnowService.snowOn(this)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.updateTile()
    }
}
