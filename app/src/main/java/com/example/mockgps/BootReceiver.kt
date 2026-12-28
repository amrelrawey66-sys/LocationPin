package com.example.mockgps

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        val storage = LocationStorage(context)
        if (!storage.isAutoStartOnBootEnabled()) return

        val lastLocation = storage.getLastUsedLocation() ?: return
        val serviceIntent = Intent(context, MockLocationService::class.java).apply {
            putExtra(MockLocationService.EXTRA_LOCATION_ID, lastLocation.id)
            putExtra(MockLocationService.EXTRA_NAME, lastLocation.name)
            putExtra(MockLocationService.EXTRA_LAT, lastLocation.latitude)
            putExtra(MockLocationService.EXTRA_LON, lastLocation.longitude)
        }
        try {
            ContextCompat.startForegroundService(context, serviceIntent)
        } catch (_: Exception) {
            // Foreground service launch may be restricted on some OEMs until app opens once.
        }
    }
}
