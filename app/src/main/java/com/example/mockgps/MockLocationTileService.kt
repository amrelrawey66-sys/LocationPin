package com.example.mockgps

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.content.ContextCompat

class MockLocationTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileState()
    }

    override fun onClick() {
        super.onClick()
        val storage = LocationStorage(this)
        if (storage.isMockActive()) {
            stopService(Intent(this, MockLocationService::class.java))
            storage.clearActiveMock()
        } else {
            val target = storage.getLastUsedLocation()
            if (target == null) {
                Toast.makeText(
                    applicationContext,
                    getString(R.string.empty_saved_locations),
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                val intent = Intent(this, MockLocationService::class.java).apply {
                    putExtra(MockLocationService.EXTRA_LOCATION_ID, target.id)
                    putExtra(MockLocationService.EXTRA_NAME, target.name)
                    putExtra(MockLocationService.EXTRA_LAT, target.latitude)
                    putExtra(MockLocationService.EXTRA_LON, target.longitude)
                }
                try {
                    ContextCompat.startForegroundService(this, intent)
                } catch (_: Exception) {
                    Toast.makeText(
                        applicationContext,
                        getString(R.string.toast_location_permission_required),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
        syncTileState()
    }

    private fun syncTileState() {
        val tile = qsTile ?: return
        val storage = LocationStorage(this)
        val activeState = storage.getActiveMockState()
        if (activeState.isActive) {
            tile.state = Tile.STATE_ACTIVE
            tile.label = activeState.name.ifBlank { getString(R.string.app_name) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = getString(R.string.btn_active_now)
            }
        } else {
            tile.state = Tile.STATE_INACTIVE
            tile.label = getString(R.string.app_name)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = getString(R.string.status_stopped)
            }
        }
        tile.updateTile()
    }
}
