package com.example.mockgps

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.TextInputEditText
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var storage: LocationStorage
    private lateinit var locationManager: LocationManager

    private lateinit var cardStatus: MaterialCardView
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvStatusCoords: TextView
    private lateinit var btnStopMock: MaterialButton
    private lateinit var etLocationName: TextInputEditText
    private lateinit var btnCaptureLocation: MaterialButton
    private lateinit var tvEmptyList: TextView
    private lateinit var layoutSavedLocations: LinearLayout
    private lateinit var btnDeveloperOptions: MaterialButton

    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeSignals = mutableListOf<CancellationSignal>()
    private var legacyLocationListener: LocationListener? = null
    private var captureTimeoutRunnable: Runnable? = null
    private var isCapturingLocation = false
    private var pendingCaptureAfterPermission = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val fineGranted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarseGranted = results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (fineGranted || coarseGranted || hasLocationPermission()) {
            if (pendingCaptureAfterPermission) {
                pendingCaptureAfterPermission = false
                captureCurrentLocation()
            }
        } else {
            pendingCaptureAfterPermission = false
            Toast.makeText(
                this,
                getString(R.string.toast_location_permission_required),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        runOnUiThread {
            refreshUi()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        storage = LocationStorage(this)
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        cardStatus = findViewById(R.id.cardStatus)
        tvStatusTitle = findViewById(R.id.tvStatusTitle)
        tvStatusCoords = findViewById(R.id.tvStatusCoords)
        btnStopMock = findViewById(R.id.btnStopMock)
        etLocationName = findViewById(R.id.etLocationName)
        btnCaptureLocation = findViewById(R.id.btnCaptureLocation)
        tvEmptyList = findViewById(R.id.tvEmptyList)
        layoutSavedLocations = findViewById(R.id.layoutSavedLocations)
        btnDeveloperOptions = findViewById(R.id.btnDeveloperOptions)

        btnCaptureLocation.setOnClickListener {
            captureCurrentLocation()
        }

        btnStopMock.setOnClickListener {
            stopMockLocation()
        }

        btnDeveloperOptions.setOnClickListener {
            openDeveloperOptions()
        }

        requestRequiredPermissionsIfNeeded()
        refreshUi()
    }

    override fun onStart() {
        super.onStart()
        storage.prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        refreshUi()
    }

    override fun onStop() {
        storage.prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        cancelPendingLocationRequests()
        super.onStop()
    }

    private fun requestRequiredPermissionsIfNeeded() {
        val missingPermissions = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            missingPermissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            missingPermissions.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            missingPermissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (missingPermissions.isNotEmpty()) {
            permissionLauncher.launch(missingPermissions.toTypedArray())
        }
    }

    private fun hasLocationPermission(): Boolean {
        val fineGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fineGranted || coarseGranted
    }

    @SuppressLint("MissingPermission")
    private fun captureCurrentLocation() {
        if (storage.isMockActive()) {
            Toast.makeText(
                this,
                getString(R.string.toast_stop_mock_first),
                Toast.LENGTH_LONG
            ).show()
            return
        }

        if (!hasLocationPermission()) {
            pendingCaptureAfterPermission = true
            requestRequiredPermissionsIfNeeded()
            return
        }

        if (!LocationManagerCompat.isLocationEnabled(locationManager)) {
            Toast.makeText(
                this,
                getString(R.string.toast_enable_location_service),
                Toast.LENGTH_LONG
            ).show()
            try {
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            } catch (_: Exception) {
                // Ignore if settings cannot be opened.
            }
            return
        }

        val enteredName = etLocationName.text?.toString()?.trim()
            .orEmpty()
            .ifBlank { getString(R.string.default_location_name) }

        cancelPendingLocationRequests()
        isCapturingLocation = true
        btnCaptureLocation.isEnabled = false
        Toast.makeText(this, getString(R.string.toast_fetching_location), Toast.LENGTH_SHORT).show()

        // Timeout fallback so indoor GPS never hangs indefinitely.
        val timeout = Runnable {
            if (isCapturingLocation) {
                onLocationCaptured(enteredName, getBestLastKnownLocation())
            }
        }
        captureTimeoutRunnable = timeout
        mainHandler.postDelayed(timeout, CAPTURE_TIMEOUT_MS)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val candidateProviders = mutableListOf<String>()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                isProviderAvailableAndEnabled(LocationManager.FUSED_PROVIDER)
            ) {
                candidateProviders.add(LocationManager.FUSED_PROVIDER)
            }
            if (isProviderAvailableAndEnabled(LocationManager.GPS_PROVIDER)) {
                candidateProviders.add(LocationManager.GPS_PROVIDER)
            }
            if (isProviderAvailableAndEnabled(LocationManager.NETWORK_PROVIDER)) {
                candidateProviders.add(LocationManager.NETWORK_PROVIDER)
            }

            if (candidateProviders.isEmpty()) {
                onLocationCaptured(enteredName, getBestLastKnownLocation())
                return
            }

            var remainingCallbacks = candidateProviders.size
            for (provider in candidateProviders) {
                val signal = CancellationSignal()
                activeSignals.add(signal)
                try {
                    locationManager.getCurrentLocation(provider, signal, mainExecutor) { loc ->
                        if (!isCapturingLocation) return@getCurrentLocation
                        if (loc != null) {
                            onLocationCaptured(enteredName, loc)
                        } else {
                            remainingCallbacks--
                            if (remainingCallbacks <= 0) {
                                onLocationCaptured(enteredName, getBestLastKnownLocation())
                            }
                        }
                    }
                } catch (_: Exception) {
                    remainingCallbacks--
                    if (remainingCallbacks <= 0 && isCapturingLocation) {
                        onLocationCaptured(enteredName, getBestLastKnownLocation())
                    }
                }
            }
        } else {
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    if (isCapturingLocation) {
                        onLocationCaptured(enteredName, location)
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            }
            legacyLocationListener = listener

            var requestedAny = false
            val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            for (provider in providers) {
                if (isProviderAvailableAndEnabled(provider)) {
                    try {
                        locationManager.requestLocationUpdates(
                            provider,
                            0L,
                            0f,
                            listener,
                            Looper.getMainLooper()
                        )
                        requestedAny = true
                    } catch (_: Exception) {
                        // Try next provider.
                    }
                }
            }

            if (!requestedAny) {
                onLocationCaptured(enteredName, getBestLastKnownLocation())
            }
        }
    }

    private fun cancelPendingLocationRequests() {
        isCapturingLocation = false
        captureTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        captureTimeoutRunnable = null

        for (signal in activeSignals) {
            try {
                signal.cancel()
            } catch (_: Exception) {
                // Ignore cancellation exceptions.
            }
        }
        activeSignals.clear()

        legacyLocationListener?.let { listener ->
            try {
                locationManager.removeUpdates(listener)
            } catch (_: Exception) {
                // Ignore cleanup exceptions.
            }
        }
        legacyLocationListener = null
        btnCaptureLocation.isEnabled = true
    }

    private fun onLocationCaptured(locationName: String, location: Location?) {
        if (!isCapturingLocation) return
        cancelPendingLocationRequests()

        if (location == null) {
            Toast.makeText(
                this,
                getString(R.string.toast_location_fetch_failed),
                Toast.LENGTH_LONG
            ).show()
            return
        }

        storage.saveOrUpdateLocation(locationName, location.latitude, location.longitude)
        Toast.makeText(
            this,
            getString(R.string.toast_location_saved_format, locationName),
            Toast.LENGTH_SHORT
        ).show()
        refreshUi()
    }

    @SuppressLint("MissingPermission")
    private fun getBestLastKnownLocation(): Location? {
        val providers = mutableListOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            providers.add(0, LocationManager.FUSED_PROVIDER)
        }
        var bestLocation: Location? = null
        for (provider in providers) {
            val loc = try {
                locationManager.getLastKnownLocation(provider)
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
            if (loc != null && (bestLocation == null || loc.time > bestLocation.time)) {
                bestLocation = loc
            }
        }
        return bestLocation
    }

    private fun isProviderAvailableAndEnabled(provider: String): Boolean {
        return try {
            locationManager.allProviders.contains(provider) &&
                locationManager.isProviderEnabled(provider)
        } catch (_: Exception) {
            false
        }
    }

    private fun startMockLocation(location: SavedLocation) {
        if (!hasLocationPermission()) {
            requestRequiredPermissionsIfNeeded()
            return
        }

        val serviceIntent = Intent(this, MockLocationService::class.java).apply {
            putExtra(MockLocationService.EXTRA_LOCATION_ID, location.id)
            putExtra(MockLocationService.EXTRA_NAME, location.name)
            putExtra(MockLocationService.EXTRA_LAT, location.latitude)
            putExtra(MockLocationService.EXTRA_LON, location.longitude)
        }
        ContextCompat.startForegroundService(this, serviceIntent)
    }

    private fun stopMockLocation() {
        stopService(Intent(this, MockLocationService::class.java))
        storage.clearActiveMock()
        refreshUi()
    }

    private fun openDeveloperOptions() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(
                this,
                getString(R.string.toast_dev_options_fallback),
                Toast.LENGTH_LONG
            ).show()
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Exception) {
                // Ignore if Settings cannot be opened.
            }
        }
    }

    private fun refreshUi() {
        updateStatusBanner()
        populateSavedLocations()
    }

    private fun updateStatusBanner() {
        val state = storage.getActiveMockState()
        if (state.isActive) {
            cardStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_active_bg))
            cardStatus.strokeColor = ContextCompat.getColor(this, R.color.status_active_stroke)
            tvStatusTitle.setTextColor(ContextCompat.getColor(this, R.color.status_active_text))
            tvStatusTitle.text = getString(R.string.status_active_format, state.name)
            tvStatusCoords.text = formatCoordinates(state.latitude, state.longitude)
            tvStatusCoords.visibility = View.VISIBLE
            btnStopMock.visibility = View.VISIBLE
            btnStopMock.isEnabled = true
        } else {
            cardStatus.setCardBackgroundColor(
                ContextCompat.getColor(this, R.color.status_inactive_bg)
            )
            cardStatus.strokeColor = ContextCompat.getColor(this, R.color.status_inactive_stroke)
            tvStatusTitle.setTextColor(ContextCompat.getColor(this, R.color.status_inactive_text))
            tvStatusTitle.text = getString(R.string.status_stopped)
            tvStatusCoords.visibility = View.GONE
            btnStopMock.visibility = View.GONE
            btnStopMock.isEnabled = false
        }
    }

    private fun populateSavedLocations() {
        val locations = storage.getSavedLocations()

        layoutSavedLocations.removeAllViews()
        if (locations.isEmpty()) {
            tvEmptyList.visibility = View.VISIBLE
            return
        }

        tvEmptyList.visibility = View.GONE
        val inflater = LayoutInflater.from(this)
        for (item in locations) {
            val itemView = inflater.inflate(R.layout.item_saved_location, layoutSavedLocations, false)
            val tvName = itemView.findViewById<TextView>(R.id.tvItemName)
            val tvCoords = itemView.findViewById<TextView>(R.id.tvItemCoords)
            val btnActivate = itemView.findViewById<MaterialButton>(R.id.btnActivate)
            val btnDelete = itemView.findViewById<MaterialButton>(R.id.btnDelete)

            tvName.text = item.name
            tvCoords.text = formatCoordinates(item.latitude, item.longitude)

            btnActivate.setOnClickListener {
                startMockLocation(item)
            }

            btnDelete.setOnClickListener {
                val currentActive = storage.getActiveMockState()
                if (currentActive.isActive && currentActive.locationId == item.id) {
                    stopMockLocation()
                }
                storage.deleteLocation(item.id)
                refreshUi()
            }

            layoutSavedLocations.addView(itemView)
        }
    }

    private fun formatCoordinates(latitude: Double, longitude: Double): String {
        return String.format(Locale.US, "%.6f, %.6f", latitude, longitude)
    }

    companion object {
        private const val CAPTURE_TIMEOUT_MS = 7000L
    }
}
