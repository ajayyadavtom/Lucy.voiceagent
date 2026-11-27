package com.lucy.voiceagent

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import timber.log.Timber

/**
 * LucyTileService: Quick Settings Tile for instant activation of Lucy voice assistant
 * directly from the system notification shade.
 */
class LucyTileService : TileService() {

	override fun onStartListening() {
		super.onStartListening()
		val tile = qsTile
		tile?.state = Tile.STATE_INACTIVE
		tile?.updateTile()
	}

	override fun onClick() {
		super.onClick()
		Timber.d("LucyTileService clicked")
		Toast.makeText(this, "Activating Lucy Assistant", Toast.LENGTH_SHORT).show()

		LucyOverlayService.startOverlay(this, startListening = true)

		val tile = qsTile
		tile?.state = Tile.STATE_ACTIVE
		tile?.updateTile()
	}
}
