package com.example.mockgps

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import java.util.Locale
import kotlin.random.Random

class MockLocationService : Service() {

    private lateinit var locationManager: LocationManager
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var storage: LocationStorage
    private val handler = Handler(Looper.getMainLooper())

    private var wakeLock: PowerManager.WakeLock? = null
    private var activeLocationId: String = ""
    private var activeLocationName: String = ""
    private var activeLat: Double = 0.0
    private var activeLon: Double = 0.0
    private var gmsMockEnabled: Boolean = false
    private var tickCount: Int = 0
    private val registeredProviders = mutableSetOf<String>()

    private val mockRunnable = object : Runnable {
        override fun run() {
            try {
                tickCount++
                // Self-heal GMS mock mode every ~10 ticks if Play Services restarted.
                if (!gmsMockEnabled && tickCount % 10 == 0) {
                    enableFusedMockModeSafely()
                }
                injectMockLocations(activeLat, activeLon)
                handler.postDelayed(this, storage.getUpdateIntervalMs())
            } catch (_: SecurityException) {
                notifyDeveloperOptionsRequired()
                storage.clearActiveMock()
                stopSelf()
            } catch (e: Exception) {
                showErrorToast(e.localizedMessage ?: "Unknown error")
                storage.clearActiveMock()
                stopSelf()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        storage = LocationStorage(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                storage.clearActiveMock()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_NEXT_LOCATION -> {
                switchToNextSavedLocation()
                return START_STICKY
            }
        }

        val locationId: String
        val locationName: String
        val latitude: Double
        val longitude: Double

        if (intent != null && intent.hasExtra(EXTRA_LAT) && intent.hasExtra(EXTRA_LON)) {
            locationId = intent.getStringExtra(EXTRA_LOCATION_ID).orEmpty()
            locationName = intent.getStringExtra(EXTRA_NAME)
                .orEmpty()
                .ifBlank { LocationStorage.DEFAULT_LOCATION_NAME }
            latitude = intent.getDoubleExtra(EXTRA_LAT, 0.0)
            longitude = intent.getDoubleExtra(EXTRA_LON, 0.0)
        } else {
            val savedState = storage.getActiveMockState()
            if (!savedState.isActive) {
                stopSelf()
                return START_NOT_STICKY
            }
            locationId = savedState.locationId
            locationName = savedState.name.ifBlank { LocationStorage.DEFAULT_LOCATION_NAME }
            latitude = savedState.latitude
            longitude = savedState.longitude
        }

        val notification = buildNotification(locationName, latitude, longitude)
        val foregroundServiceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else {
            0
        }

        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, foregroundServiceType)
        } catch (_: SecurityException) {
            storage.clearActiveMock()
            Toast.makeText(
                applicationContext,
                getString(R.string.toast_location_permission_required),
                Toast.LENGTH_LONG
            ).show()
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            activeLocationId = locationId
            activeLocationName = locationName
            activeLat = latitude
            activeLon = longitude
            acquireWakeLockSafely()
            setupTestProviders()
            enableFusedMockModeSafely()
            storage.setActiveMock(locationId, locationName, latitude, longitude)
            updateDiagnosticStatus()
            requestTileRefresh()
            handler.removeCallbacks(mockRunnable)
            handler.post(mockRunnable)
            handler.post {
                Toast.makeText(
                    applicationContext,
                    getString(R.string.toast_mock_started_format, locationName),
                    Toast.LENGTH_SHORT
                ).show()
            }
        } catch (_: SecurityException) {
            storage.clearActiveMock()
            notifyDeveloperOptionsRequired()
            stopSelf()
            return START_NOT_STICKY
        } catch (e: Exception) {
            storage.clearActiveMock()
            showErrorToast(e.localizedMessage ?: "Unknown error")
            stopSelf()
            return START_NOT_STICKY
        }

        return START_STICKY
    }

    private fun switchToNextSavedLocation() {
        val list = storage.getSavedLocations()
        if (list.isEmpty()) return
        val currentIdx = list.indexOfFirst { it.id == activeLocationId }
        val nextItem = list[(currentIdx + 1) % list.size]

        activeLocationId = nextItem.id
        activeLocationName = nextItem.name
        activeLat = nextItem.latitude
        activeLon = nextItem.longitude
        storage.setActiveMock(nextItem.id, nextItem.name, nextItem.latitude, nextItem.longitude)

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(nextItem.name, nextItem.latitude, nextItem.longitude))
        requestTileRefresh()
        handler.post {
            Toast.makeText(
                applicationContext,
                getString(R.string.toast_mock_started_format, nextItem.name),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        storage.clearActiveMock()
        disableFusedMockModeSafely()
        removeTestProvidersSafely()
        releaseWakeLockSafely()
        requestTileRefresh()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLockSafely() {
        try {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LocationPin::MockWakeLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
            // Continue without wake lock if restricted.
        }
    }

    private fun releaseWakeLockSafely() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
            // Ignore.
        } finally {
            wakeLock = null
        }
    }

    private fun requestTileRefresh() {
        try {
            TileService.requestListeningState(
                this,
                ComponentName(this, MockLocationTileService::class.java)
            )
        } catch (_: Exception) {
            // Ignore.
        }
    }

    private fun setupTestProviders() {
        registerSingleTestProvider(LocationManager.GPS_PROVIDER)

        try {
            registerSingleTestProvider(LocationManager.NETWORK_PROVIDER)
        } catch (_: Exception) {
            // Some devices restrict network test provider.
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                registerSingleTestProvider(LocationManager.FUSED_PROVIDER)
            } catch (_: Exception) {
                // Some devices restrict fused test provider.
            }
        }
    }

    private fun registerSingleTestProvider(provider: String) {
        try {
            locationManager.removeTestProvider(provider)
        } catch (_: IllegalArgumentException) {
            // Not registered yet.
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val properties = ProviderProperties.Builder()
                .setHasNetworkRequirement(false)
                .setHasSatelliteRequirement(false)
                .setHasCellRequirement(false)
                .setHasMonetaryCost(false)
                .setHasAltitudeSupport(true)
                .setHasSpeedSupport(true)
                .setHasBearingSupport(true)
                .setPowerUsage(ProviderProperties.POWER_USAGE_LOW)
                .setAccuracy(ProviderProperties.ACCURACY_FINE)
                .build()
            locationManager.addTestProvider(provider, properties)
        } else {
            @Suppress("DEPRECATION")
            locationManager.addTestProvider(
                provider,
                false,
                false,
                false,
                false,
                true,
                true,
                true,
                Criteria.POWER_LOW,
                Criteria.ACCURACY_FINE
            )
        }

        locationManager.setTestProviderEnabled(provider, true)
        registeredProviders.add(provider)
    }

    @SuppressLint("MissingPermission")
    private fun enableFusedMockModeSafely() {
        try {
            fusedLocationClient.setMockMode(true)
                .addOnSuccessListener {
                    gmsMockEnabled = true
                    updateDiagnosticStatus()
                    injectGmsLocationNow(activeLat, activeLon)
                }
                .addOnFailureListener {
                    gmsMockEnabled = false
                    updateDiagnosticStatus()
                }
        } catch (_: Exception) {
            gmsMockEnabled = false
            updateDiagnosticStatus()
        }
    }

    @SuppressLint("MissingPermission")
    private fun disableFusedMockModeSafely() {
        if (!gmsMockEnabled) return
        try {
            fusedLocationClient.setMockMode(false)
        } catch (_: Exception) {
            // Ignore.
        } finally {
            gmsMockEnabled = false
        }
    }

    @SuppressLint("MissingPermission")
    private fun injectMockLocations(latitude: Double, longitude: Double) {
        val nowMillis = System.currentTimeMillis()
        val nowNanos = SystemClock.elapsedRealtimeNanos()
        val (injectLat, injectLon) = applyNaturalDriftIfEnabled(latitude, longitude)

        for (provider in registeredProviders.toList()) {
            try {
                val mockLocation = buildMockLocation(provider, injectLat, injectLon, nowMillis, nowNanos)
                locationManager.setTestProviderLocation(provider, mockLocation)
            } catch (se: SecurityException) {
                if (provider == LocationManager.GPS_PROVIDER) throw se
            } catch (_: IllegalArgumentException) {
                try {
                    registerSingleTestProvider(provider)
                    val mockLocation = buildMockLocation(provider, injectLat, injectLon, nowMillis, nowNanos)
                    locationManager.setTestProviderLocation(provider, mockLocation)
                } catch (_: Exception) {
                    // Continue injecting other providers.
                }
            }
        }

        if (gmsMockEnabled) {
            injectGmsLocationNow(injectLat, injectLon, nowMillis, nowNanos)
        }
    }

    private fun applyNaturalDriftIfEnabled(latitude: Double, longitude: Double): Pair<Double, Double> {
        if (!storage.isNaturalDriftEnabled()) return latitude to longitude
        val dLat = Random.nextDouble(-0.000014, 0.000014)
        val dLon = Random.nextDouble(-0.000014, 0.000014)
        return (latitude + dLat) to (longitude + dLon)
    }

    @SuppressLint("MissingPermission")
    private fun injectGmsLocationNow(
        latitude: Double,
        longitude: Double,
        nowMillis: Long = System.currentTimeMillis(),
        nowNanos: Long = SystemClock.elapsedRealtimeNanos()
    ) {
        try {
            val gmsLocation = buildMockLocation(
                LocationManager.GPS_PROVIDER,
                latitude,
                longitude,
                nowMillis,
                nowNanos
            )
            fusedLocationClient.setMockLocation(gmsLocation)
            fusedLocationClient.flushLocations()
        } catch (_: Exception) {
            // Ignore.
        }
    }

    private fun buildMockLocation(
        provider: String,
        latitude: Double,
        longitude: Double,
        nowMillis: Long,
        nowNanos: Long
    ): Location {
        val driftEnabled = storage.isNaturalDriftEnabled()
        val realisticAccuracy = if (driftEnabled) Random.nextDouble(2.0, 4.5).toFloat() else 2.0f
        val realisticAltitude = if (driftEnabled) Random.nextDouble(9.5, 11.5) else 10.0

        return Location(provider).apply {
            this.latitude = latitude
            this.longitude = longitude
            altitude = realisticAltitude
            accuracy = realisticAccuracy
            speed = 0.0f
            bearing = 0.0f
            time = nowMillis
            elapsedRealtimeNanos = nowNanos
            extras = Bundle().apply {
                putInt("satellites", 12)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                verticalAccuracyMeters = realisticAccuracy
                speedAccuracyMetersPerSecond = 0.1f
                bearingAccuracyDegrees = 0.1f
            }
        }
    }

    private fun updateDiagnosticStatus() {
        val gpsOk = registeredProviders.contains(LocationManager.GPS_PROVIDER)
        val netOk = registeredProviders.contains(LocationManager.NETWORK_PROVIDER)
        val gmsText = if (gmsMockEnabled) "Google: ✓" else "Google: ✗"
        val diag = "GPS: ${if (gpsOk) "✓" else "✗"} | Net: ${if (netOk) "✓" else "✗"} | $gmsText"
        storage.setMockDiagnostic(diag)
    }

    private fun removeTestProvidersSafely() {
        for (provider in registeredProviders.toList()) {
            try {
                locationManager.setTestProviderEnabled(provider, false)
                locationManager.removeTestProvider(provider)
            } catch (_: SecurityException) {
                // Ignore.
            } catch (_: IllegalArgumentException) {
                // Ignore.
            }
        }
        registeredProviders.clear()
    }

    private fun notifyDeveloperOptionsRequired() {
        handler.post {
            Toast.makeText(
                applicationContext,
                getString(R.string.toast_select_dev_options),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun showErrorToast(message: String) {
        handler.post {
            Toast.makeText(
                applicationContext,
                getString(R.string.toast_mock_error_format, message),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            val notificationManager =
                getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(name: String, latitude: Double, longitude: Double): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, MockLocationService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val nextIntent = Intent(this, MockLocationService::class.java).apply {
            action = ACTION_NEXT_LOCATION
        }
        val nextPendingIntent = PendingIntent.getService(
            this,
            2,
            nextIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val coordsText = String.format(Locale.US, "%.6f, %.6f", latitude, longitude)

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_location_pin)
            .setContentTitle(getString(R.string.notification_title_format, name))
            .setContentText(coordsText)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPendingIntent)
            .addAction(0, getString(R.string.btn_stop_mock), stopPendingIntent)

        if (storage.getSavedLocations().size > 1) {
            builder.addAction(0, getString(R.string.btn_next_location), nextPendingIntent)
        }

        return builder.build()
    }

    companion object {
        const val NOTIFICATION_ID = 101
        private const val CHANNEL_ID = "location_pin_mock_channel"

        const val ACTION_STOP = "com.example.mockgps.ACTION_STOP"
        const val ACTION_NEXT_LOCATION = "com.example.mockgps.ACTION_NEXT_LOCATION"
        const val EXTRA_LOCATION_ID = "extra_location_id"
        const val EXTRA_NAME = "extra_name"
        const val EXTRA_LAT = "extra_lat"
        const val EXTRA_LON = "extra_lon"
    }
}
