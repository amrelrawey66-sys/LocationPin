package com.example.mockgps

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private lateinit var storage: LocationStorage
    private lateinit var locationManager: LocationManager
    private lateinit var fusedLocationClient: FusedLocationProviderClient

    private lateinit var rootScrollView: View
    private lateinit var headerContainer: View
    private lateinit var btnQuickLang: TextView
    private lateinit var btnQuickTheme: View
    private lateinit var btnOpenSettings: View
    private lateinit var cardStatus: MaterialCardView
    private lateinit var tvStatusDot: TextView
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvStatusCoords: TextView
    private lateinit var btnStopMock: MaterialButton
    private lateinit var btnLiveVerify: MaterialButton
    private lateinit var etLocationName: TextInputEditText
    private lateinit var btnPickFromMap: MaterialButton
    private lateinit var btnAddNewLocation: MaterialButton
    private lateinit var btnCaptureLocation: MaterialButton
    private lateinit var tvSavedHeader: TextView
    private lateinit var tilSearchSaved: TextInputLayout
    private lateinit var etSearchSaved: TextInputEditText
    private lateinit var tvEmptyList: TextView
    private lateinit var layoutSavedLocations: LinearLayout

    private val mainHandler = Handler(Looper.getMainLooper())
    private val linkExecutor = Executors.newSingleThreadExecutor()
    private val activeSignals = mutableListOf<CancellationSignal>()
    private var gmsCancellationToken: CancellationTokenSource? = null
    private var legacyLocationListener: LocationListener? = null
    private var captureTimeoutRunnable: Runnable? = null
    private var isCapturingLocation = false
    private var pendingCaptureAfterPermission = false
    private var currentSearchFilter = ""
    private var editingLocationIdForMap: String? = null
    private var lastAppliedAccent: Int = -1
    private var lastAppliedThemeMode: Int = -1
    private var lastAppliedGlassOpacity: Int = -1

    private val mapPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val editId = editingLocationIdForMap
        editingLocationIdForMap = null
        if (result.resultCode == RESULT_OK && result.data != null) {
            val data = result.data!!
            val name = data.getStringExtra(MapPickerActivity.RESULT_NAME).orEmpty()
            val lat = data.getDoubleExtra(MapPickerActivity.RESULT_LAT, Double.NaN)
            val lon = data.getDoubleExtra(MapPickerActivity.RESULT_LON, Double.NaN)
            if (!lat.isNaN() && !lon.isNaN()) {
                if (editId != null) {
                    val updated = storage.updateExistingLocation(editId, name, lat, lon)
                    if (updated != null) {
                        Toast.makeText(
                            this,
                            getString(R.string.toast_location_updated_format, updated.name),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                } else {
                    val saved = storage.saveOrUpdateLocation(name, lat, lon)
                    Toast.makeText(
                        this,
                        "${getString(R.string.toast_location_saved_format, saved.name)} (${formatCoordinates(lat, lon)})",
                        Toast.LENGTH_LONG
                    ).show()
                }
                refreshUi()
            }
        }
    }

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
        storage = LocationStorage(this)
        storage.applySavedLanguage()
        storage.applySavedTheme()
        storage.applyAccentTheme(this, noActionBar = true)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        rootScrollView = findViewById(R.id.rootScrollView)
        headerContainer = findViewById(R.id.headerContainer)
        btnQuickLang = findViewById(R.id.btnQuickLang)
        btnQuickTheme = findViewById(R.id.btnQuickTheme)
        btnOpenSettings = findViewById(R.id.btnOpenSettings)
        cardStatus = findViewById(R.id.cardStatus)
        tvStatusDot = findViewById(R.id.tvStatusDot)
        tvStatusTitle = findViewById(R.id.tvStatusTitle)
        tvStatusCoords = findViewById(R.id.tvStatusCoords)
        btnStopMock = findViewById(R.id.btnStopMock)
        btnLiveVerify = findViewById(R.id.btnLiveVerify)
        etLocationName = findViewById(R.id.etLocationName)
        btnPickFromMap = findViewById(R.id.btnPickFromMap)
        btnAddNewLocation = findViewById(R.id.btnAddNewLocation)
        btnCaptureLocation = findViewById(R.id.btnCaptureLocation)
        tvSavedHeader = findViewById(R.id.tvSavedHeader)
        tilSearchSaved = findViewById(R.id.tilSearchSaved)
        etSearchSaved = findViewById(R.id.etSearchSaved)
        tvEmptyList = findViewById(R.id.tvEmptyList)
        layoutSavedLocations = findViewById(R.id.layoutSavedLocations)

        btnQuickLang.text = if (storage.getAppLanguage() == LocationStorage.LANG_EN) "ع" else "EN"
        btnQuickLang.setOnClickListener {
            val nextLang = if (storage.getAppLanguage() == LocationStorage.LANG_EN) {
                LocationStorage.LANG_AR
            } else {
                LocationStorage.LANG_EN
            }
            storage.setAppLanguage(nextLang)
        }

        btnQuickTheme.setOnClickListener {
            val nextMode = when (storage.getThemeMode()) {
                LocationStorage.THEME_LIGHT -> LocationStorage.THEME_DARK
                LocationStorage.THEME_DARK -> LocationStorage.THEME_DARK_GLASS
                else -> LocationStorage.THEME_LIGHT
            }
            storage.setThemeMode(nextMode)
            recreate()
        }

        btnOpenSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        btnPickFromMap.setOnClickListener {
            editingLocationIdForMap = null
            val mapIntent = Intent(this, MapPickerActivity::class.java)
            val lastSaved = storage.getSavedLocations().firstOrNull()
            if (lastSaved != null) {
                mapIntent.putExtra(MapPickerActivity.EXTRA_INIT_LAT, lastSaved.latitude)
                mapIntent.putExtra(MapPickerActivity.EXTRA_INIT_LON, lastSaved.longitude)
            }
            mapPickerLauncher.launch(mapIntent)
        }

        btnAddNewLocation.setOnClickListener { showAddLocationDialog() }
        btnCaptureLocation.setOnClickListener { captureCurrentLocation() }
        btnStopMock.setOnClickListener { stopMockLocation() }
        btnLiveVerify.setOnClickListener { verifyLiveSystemLocation() }

        etSearchSaved.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                currentSearchFilter = s?.toString()?.trim().orEmpty()
                populateSavedLocations()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        applyVisualTheme()
        requestRequiredPermissionsIfNeeded()
        refreshUi()
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (lastAppliedAccent != storage.getAccentTheme() ||
            lastAppliedThemeMode != storage.getThemeMode() ||
            lastAppliedGlassOpacity != storage.getGlassTransparency()
        ) {
            applyVisualTheme()
            refreshUi()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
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

    override fun onDestroy() {
        linkExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun applyVisualTheme() {
        lastAppliedAccent = storage.getAccentTheme()
        lastAppliedThemeMode = storage.getThemeMode()
        lastAppliedGlassOpacity = storage.getGlassTransparency()
        ThemeManager.applyFullScreenTheme(this, storage, rootScrollView, headerContainer)
    }

    private fun handleIncomingIntent(incomingIntent: Intent?) {
        if (incomingIntent == null) return
        when (incomingIntent.action) {
            Intent.ACTION_SEND -> {
                val sharedText = incomingIntent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
                val sharedSubject = incomingIntent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim()?.takeIf { it.isNotBlank() }
                if (sharedText.isNotEmpty()) {
                    processLinkOrCoords(sharedText, customName = sharedSubject)
                }
            }
            Intent.ACTION_VIEW -> {
                val dataStr = incomingIntent.dataString?.trim().orEmpty()
                if (dataStr.isNotEmpty()) {
                    processLinkOrCoords(dataStr, customName = null)
                }
            }
            ACTION_ACTIVATE_SHORTCUT -> {
                val id = incomingIntent.getStringExtra(EXTRA_SHORTCUT_LOCATION_ID).orEmpty()
                val target = storage.findLocationById(id)
                if (target != null) {
                    startMockLocation(target)
                }
            }
        }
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
    private fun verifyLiveSystemLocation() {
        if (!hasLocationPermission()) {
            requestRequiredPermissionsIfNeeded()
            return
        }

        btnLiveVerify.isEnabled = false
        Toast.makeText(this, getString(R.string.verifying_live_location), Toast.LENGTH_SHORT).show()

        val activeState = storage.getActiveMockState()
        val gpsLoc = try {
            locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
        } catch (_: Exception) {
            null
        }
        val netLoc = try {
            locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        } catch (_: Exception) {
            null
        }
        val fusedSysLoc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                locationManager.getLastKnownLocation(LocationManager.FUSED_PROVIDER)
            } catch (_: Exception) {
                null
            }
        } else null

        val tokenSource = CancellationTokenSource()
        fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, tokenSource.token)
            .addOnCompleteListener { task ->
                if (isFinishing || isDestroyed) return@addOnCompleteListener
                btnLiveVerify.isEnabled = true
                val gmsLoc = if (task.isSuccessful) task.result else null

                val sb = StringBuilder()
                if (activeState.isActive) {
                    sb.append("الموقع المثبّت المطلوب:\n")
                    sb.append("${activeState.name}: ${formatCoordinates(activeState.latitude, activeState.longitude)}\n\n")
                } else {
                    sb.append("الحالة الحالية: تثبيت الموقع متوقف\n\n")
                }

                sb.append("1) GPS النظام:\n")
                sb.append(formatDetailedProviderCheck(gpsLoc, activeState))
                sb.append("\n\n2) Network النظام:\n")
                sb.append(formatDetailedProviderCheck(netLoc, activeState))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    sb.append("\n\n3) Fused النظام (Android 12+):\n")
                    sb.append(formatDetailedProviderCheck(fusedSysLoc, activeState))
                }
                sb.append("\n\n4) Google Maps (Play Services Fused — حي):\n")
                sb.append(formatDetailedProviderCheck(gmsLoc, activeState))

                if (activeState.isActive && gmsLoc != null) {
                    val dist = FloatArray(1)
                    Location.distanceBetween(
                        activeState.latitude, activeState.longitude,
                        gmsLoc.latitude, gmsLoc.longitude, dist
                    )
                    if (dist[0] > 100f) {
                        sb.append("\n\n⚠ تنبيه: خرائط Google ما زالت تقرأ موقعاً مختلفاً. أوقف 'دقة الموقع من Google' و'البحث عبر Wi-Fi' من إعدادات الموقع في هاتفك.")
                    } else {
                        sb.append("\n\n✓ ممتاز! خرائط Google وجميع التطبيقات تقرأ الموقع المثبّت بدقة تامة.")
                    }
                }

                AlertDialog.Builder(this)
                    .setTitle(R.string.btn_live_verify)
                    .setMessage(sb.toString())
                    .setPositiveButton("حسناً", null)
                    .show()
            }
    }

    private fun formatDetailedProviderCheck(actual: Location?, activeState: ActiveMockState): String {
        if (actual == null) return "لا توجد قراءة حالياً"
        val coords = formatCoordinates(actual.latitude, actual.longitude)
        val ageSec = ((System.currentTimeMillis() - actual.time) / 1000L).coerceAtLeast(0L)
        val isMockFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            actual.isMock
        } else {
            @Suppress("DEPRECATION")
            actual.isFromMockProvider
        }
        val meta = "الدقة: ${actual.accuracy.toInt()}م | العمر: ${ageSec}ث | مثبّت: ${if (isMockFlag) "نعم" else "لا"}"
        if (!activeState.isActive) return "$coords\n$meta"

        val results = FloatArray(1)
        Location.distanceBetween(
            activeState.latitude,
            activeState.longitude,
            actual.latitude,
            actual.longitude,
            results
        )
        val distMeters = results[0].toInt()
        val matchNote = if (distMeters <= 50) "متطابق ✓ (فرق $distMeters متر)" else "مختلف ✗ (فرق $distMeters متر)"
        return "$coords\n$matchNote\n$meta"
    }

    private fun showAddLocationDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_add_location, null)
        val etDialogName = dialogView.findViewById<TextInputEditText>(R.id.etDialogName)
        val etDialogCoords = dialogView.findViewById<TextInputEditText>(R.id.etDialogCoords)
        val btnDialogPaste = dialogView.findViewById<MaterialButton>(R.id.btnDialogPaste)
        val btnDialogOpenMaps = dialogView.findViewById<MaterialButton>(R.id.btnDialogOpenMaps)

        btnDialogPaste.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clipText = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
            if (clipText.isEmpty()) {
                Toast.makeText(this, getString(R.string.toast_clipboard_empty), Toast.LENGTH_SHORT).show()
            } else {
                etDialogCoords.setText(clipText)
            }
        }

        btnDialogOpenMaps.setOnClickListener { openGoogleMaps() }

        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_add_location_title)
            .setView(dialogView)
            .setPositiveButton(R.string.btn_save_manual) { _, _ ->
                val nameText = etDialogName.text?.toString()?.trim().orEmpty()
                val coordsText = etDialogCoords.text?.toString()?.trim().orEmpty()
                processLinkOrCoords(coordsText, nameText.ifBlank { null })
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun showEditLocationDialog(item: SavedLocation) {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_add_location, null)
        val etDialogName = dialogView.findViewById<TextInputEditText>(R.id.etDialogName)
        val etDialogCoords = dialogView.findViewById<TextInputEditText>(R.id.etDialogCoords)
        val btnDialogPaste = dialogView.findViewById<MaterialButton>(R.id.btnDialogPaste)
        val btnDialogOpenMaps = dialogView.findViewById<MaterialButton>(R.id.btnDialogOpenMaps)

        etDialogName.setText(item.name)
        etDialogCoords.setText(formatCoordinates(item.latitude, item.longitude))

        btnDialogPaste.setOnClickListener {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clipText = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
            if (clipText.isNotEmpty()) etDialogCoords.setText(clipText)
        }
        btnDialogOpenMaps.setOnClickListener { openGoogleMaps() }

        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_edit_location_title)
            .setView(dialogView)
            .setPositiveButton(R.string.btn_save_changes) { _, _ ->
                val newName = etDialogName.text?.toString()?.trim().orEmpty().ifBlank { item.name }
                val coordsRaw = etDialogCoords.text?.toString()?.trim().orEmpty()
                val parsed = CoordinateParser.parsePlainCoordinates(coordsRaw)
                if (parsed == null) {
                    Toast.makeText(this, getString(R.string.toast_invalid_coords), Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val updated = storage.updateExistingLocation(item.id, newName, parsed.first, parsed.second)
                if (updated != null) {
                    Toast.makeText(
                        this,
                        getString(R.string.toast_location_updated_format, updated.name),
                        Toast.LENGTH_SHORT
                    ).show()
                    refreshUi()
                }
            }
            .setNeutralButton(R.string.btn_edit_on_map) { _, _ ->
                editingLocationIdForMap = item.id
                val mapIntent = Intent(this, MapPickerActivity::class.java).apply {
                    putExtra(MapPickerActivity.EXTRA_INIT_LAT, item.latitude)
                    putExtra(MapPickerActivity.EXTRA_INIT_LON, item.longitude)
                    putExtra(MapPickerActivity.EXTRA_INIT_NAME, item.name)
                }
                mapPickerLauncher.launch(mapIntent)
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun pinHomeScreenShortcut(item: SavedLocation) {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(this)) {
            Toast.makeText(this, getString(R.string.toast_shortcut_unsupported), Toast.LENGTH_LONG).show()
            return
        }

        val shortcutIntent = Intent(this, MainActivity::class.java).apply {
            action = ACTION_ACTIVATE_SHORTCUT
            putExtra(EXTRA_SHORTCUT_LOCATION_ID, item.id)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val shortcut = ShortcutInfoCompat.Builder(this, "loc_${item.id}")
            .setShortLabel(item.name.take(24))
            .setLongLabel("تفعيل: ${item.name}")
            .setIcon(IconCompat.createWithResource(this, R.drawable.ic_launcher))
            .setIntent(shortcutIntent)
            .build()

        ShortcutManagerCompat.requestPinShortcut(this, shortcut, null)
        Toast.makeText(this, getString(R.string.toast_shortcut_created), Toast.LENGTH_SHORT).show()
    }

    private fun openGoogleMaps() {
        val mapsIntent = packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
        if (mapsIntent != null) {
            startActivity(mapsIntent)
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com")))
        } catch (_: Exception) {
            // Ignore.
        }
    }

    private fun processLinkOrCoords(raw: String, customName: String?) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            Toast.makeText(this, getString(R.string.toast_invalid_coords), Toast.LENGTH_LONG).show()
            return
        }

        val urlInText = CoordinateParser.extractFirstUrl(trimmed)
        val sharedPlaceName = CoordinateParser.extractPlaceNameFromShareText(trimmed)
        if (urlInText != null) {
            val fromUrl = CoordinateParser.parseCoordinatesFromUrlOrHtml(urlInText)
            if (fromUrl != null) {
                val urlName = customName ?: CoordinateParser.extractPlaceNameFromUrl(urlInText) ?: sharedPlaceName
                commitManualLocation(fromUrl.first, fromUrl.second, urlName)
                return
            }
            Toast.makeText(this, getString(R.string.toast_resolving_link), Toast.LENGTH_SHORT).show()
            linkExecutor.execute {
                val (resolved, discoveredName) = CoordinateParser.resolveShortUrlNetwork(urlInText)
                val finalResult = resolved ?: discoveredName?.let { placeName ->
                    geocodePlaceNameWorldwide(placeName)?.let { (lat, lon) ->
                        ParsedLocationResult(lat, lon, placeName)
                    }
                }
                val resolvedPlaceName = customName
                    ?: finalResult?.suggestedName
                    ?: sharedPlaceName
                    ?: finalResult?.let { reverseGeocodePlaceName(it.latitude, it.longitude) }
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    if (finalResult != null) {
                        commitManualLocation(
                            finalResult.latitude,
                            finalResult.longitude,
                            CoordinateParser.shortenPlaceName(resolvedPlaceName) ?: resolvedPlaceName
                        )
                    } else {
                        // Stage 2 fallback: resolve JS-rendered Google Maps short links via hidden WebView
                        resolveUrlWithHiddenWebView(urlInText, customName ?: sharedPlaceName)
                    }
                }
            }
            return
        }

        val parsed = CoordinateParser.parsePlainCoordinates(trimmed)
        if (parsed == null) {
            Toast.makeText(this, getString(R.string.toast_invalid_coords), Toast.LENGTH_LONG).show()
            return
        }

        commitManualLocation(parsed.first, parsed.second, customName ?: sharedPlaceName)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun resolveUrlWithHiddenWebView(url: String, fallbackName: String?) {
        val webView = WebView(this)
        var finished = false

        val timeoutRunnable = Runnable {
            if (!finished) {
                finished = true
                try {
                    webView.stopLoading()
                    webView.destroy()
                } catch (_: Exception) {}
                Toast.makeText(this, getString(R.string.toast_invalid_coords), Toast.LENGTH_LONG).show()
            }
        }
        mainHandler.postDelayed(timeoutRunnable, 8000L)

        fun tryExtractFromUrl(candidateUrl: String?, pageTitle: String?) {
            if (finished || candidateUrl.isNullOrBlank()) return
            val coords = CoordinateParser.parseCoordinatesFromUrlOrHtml(candidateUrl) ?: return
            finished = true
            mainHandler.removeCallbacks(timeoutRunnable)
            val nameFromUrl = CoordinateParser.extractPlaceNameFromUrl(candidateUrl)
            val nameFromTitle = CoordinateParser.shortenPlaceName(pageTitle)
            val bestName = fallbackName ?: nameFromUrl ?: nameFromTitle
            try {
                webView.stopLoading()
                webView.destroy()
            } catch (_: Exception) {}
            commitManualLocation(coords.first, coords.second, bestName)
        }

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            userAgentString =
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
        }
        webView.webViewClient = object : WebViewClient() {
            override fun doUpdateVisitedHistory(view: WebView?, updatedUrl: String?, isReload: Boolean) {
                tryExtractFromUrl(updatedUrl, view?.title)
            }

            override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                tryExtractFromUrl(loadedUrl, view?.title)
            }
        }
        webView.loadUrl(url)
    }

    private fun commitManualLocation(lat: Double, lon: Double, suggestedName: String? = null) {
        val typedName = etLocationName.text?.toString()?.trim().orEmpty()
        val hasSavedLocations = storage.getSavedLocations().isNotEmpty()
        val effectiveName = when {
            !suggestedName.isNullOrBlank() -> suggestedName
            typedName.isNotEmpty() && !(hasSavedLocations && typedName == LocationStorage.DEFAULT_LOCATION_NAME) -> typedName
            else -> typedName
        }

        val saved = storage.saveOrUpdateLocation(effectiveName, lat, lon)
        etLocationName.setText("")
        Toast.makeText(
            this,
            "${getString(R.string.toast_location_saved_format, saved.name)} (${formatCoordinates(lat, lon)})",
            Toast.LENGTH_LONG
        ).show()
        refreshUi()
    }

    private fun reverseGeocodePlaceName(lat: Double, lon: Double): String? {
        if (!Geocoder.isPresent()) return null
        return try {
            val locale = if (storage.getAppLanguage() == LocationStorage.LANG_EN) Locale.US else Locale("ar")
            val geocoder = Geocoder(this, locale)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                var name: String? = null
                val latch = CountDownLatch(1)
                geocoder.getFromLocation(lat, lon, 1) { list ->
                    val a = list.firstOrNull()
                    if (a != null) {
                        name = listOfNotNull(a.featureName, a.subLocality, a.locality)
                            .firstOrNull { it.length in 2..50 && !it.matches(Regex("""^\d+$""")) }
                    }
                    latch.countDown()
                }
                latch.await(4, TimeUnit.SECONDS)
                name
            } else {
                @Suppress("DEPRECATION")
                val a = geocoder.getFromLocation(lat, lon, 1)?.firstOrNull() ?: return null
                listOfNotNull(a.featureName, a.subLocality, a.locality)
                    .firstOrNull { it.length in 2..50 && !it.matches(Regex("""^\d+$""")) }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun geocodePlaceNameWorldwide(placeName: String): Pair<Double, Double>? {
        return geocodeWithLocale(placeName, Locale.US)
            ?: geocodeWithLocale(placeName, Locale.getDefault())
            ?: geocodeWithPhoton(placeName)
    }

    private fun geocodeWithLocale(placeName: String, locale: Locale): Pair<Double, Double>? {
        if (!Geocoder.isPresent()) return null
        return try {
            val geocoder = Geocoder(this, locale)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                var result: Pair<Double, Double>? = null
                val latch = CountDownLatch(1)
                geocoder.getFromLocationName(placeName, 1) { addresses ->
                    val first = addresses.firstOrNull()
                    if (first != null) result = first.latitude to first.longitude
                    latch.countDown()
                }
                latch.await(5, TimeUnit.SECONDS)
                result
            } else {
                @Suppress("DEPRECATION")
                val first = geocoder.getFromLocationName(placeName, 1)?.firstOrNull() ?: return null
                first.latitude to first.longitude
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun geocodeWithPhoton(placeName: String): Pair<Double, Double>? {
        var conn: HttpURLConnection? = null
        return try {
            val encoded = URLEncoder.encode(placeName, "UTF-8")
            val url = URL("https://photon.komoot.io/api/?q=$encoded&limit=1")
            conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("User-Agent", "LocationPinAndroidApp/5.0")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val features = org.json.JSONObject(body).optJSONArray("features") ?: return null
            if (features.length() == 0) return null
            val coords = features.getJSONObject(0).getJSONObject("geometry").getJSONArray("coordinates")
            coords.getDouble(1) to coords.getDouble(0)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    @SuppressLint("MissingPermission")
    private fun captureCurrentLocation() {
        if (storage.isMockActive()) {
            Toast.makeText(this, getString(R.string.toast_stop_mock_first), Toast.LENGTH_LONG).show()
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
                // Ignore.
            }
            return
        }

        val enteredName = etLocationName.text?.toString()?.trim().orEmpty()

        cancelPendingLocationRequests()
        isCapturingLocation = true
        btnCaptureLocation.isEnabled = false
        Toast.makeText(this, getString(R.string.toast_fetching_location), Toast.LENGTH_SHORT).show()

        val timeout = Runnable {
            if (isCapturingLocation) {
                fallbackToLastKnownLocation(enteredName)
            }
        }
        captureTimeoutRunnable = timeout
        mainHandler.postDelayed(timeout, CAPTURE_TIMEOUT_MS)

        try {
            val tokenSource = CancellationTokenSource()
            gmsCancellationToken = tokenSource
            fusedLocationClient.getCurrentLocation(
                Priority.PRIORITY_HIGH_ACCURACY,
                tokenSource.token
            ).addOnSuccessListener { gmsLocation ->
                if (isCapturingLocation && gmsLocation != null) {
                    onLocationCaptured(enteredName, gmsLocation)
                }
            }
        } catch (_: Exception) {
            // Fall through.
        }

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

            for (provider in candidateProviders) {
                val signal = CancellationSignal()
                activeSignals.add(signal)
                try {
                    locationManager.getCurrentLocation(provider, signal, mainExecutor) { loc ->
                        if (isCapturingLocation && loc != null) {
                            onLocationCaptured(enteredName, loc)
                        }
                    }
                } catch (_: Exception) {
                    // Other providers handle it.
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
                    } catch (_: Exception) {
                        // Try next provider.
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun fallbackToLastKnownLocation(locationName: String) {
        try {
            fusedLocationClient.lastLocation
                .addOnSuccessListener { gmsLast ->
                    if (!isCapturingLocation) return@addOnSuccessListener
                    onLocationCaptured(locationName, gmsLast ?: getBestLastKnownLocation())
                }
                .addOnFailureListener {
                    if (!isCapturingLocation) return@addOnFailureListener
                    onLocationCaptured(locationName, getBestLastKnownLocation())
                }
        } catch (_: Exception) {
            onLocationCaptured(locationName, getBestLastKnownLocation())
        }
    }

    private fun cancelPendingLocationRequests() {
        isCapturingLocation = false
        captureTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        captureTimeoutRunnable = null

        try {
            gmsCancellationToken?.cancel()
        } catch (_: Exception) {
            // Ignore.
        }
        gmsCancellationToken = null

        for (signal in activeSignals) {
            try {
                signal.cancel()
            } catch (_: Exception) {
                // Ignore.
            }
        }
        activeSignals.clear()

        legacyLocationListener?.let { listener ->
            try {
                locationManager.removeUpdates(listener)
            } catch (_: Exception) {
                // Ignore.
            }
        }
        legacyLocationListener = null
        btnCaptureLocation.isEnabled = true
    }

    private fun onLocationCaptured(locationName: String, location: Location?) {
        if (!isCapturingLocation) return
        cancelPendingLocationRequests()

        if (location == null) {
            Toast.makeText(this, getString(R.string.toast_location_fetch_failed), Toast.LENGTH_LONG).show()
            return
        }

        val saved = storage.saveOrUpdateLocation(locationName, location.latitude, location.longitude)
        etLocationName.setText("")
        Toast.makeText(
            this,
            getString(R.string.toast_location_saved_format, saved.name),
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
        val fineGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!fineGranted) {
            Toast.makeText(
                this,
                "يرجى منح صلاحية الموقع الدقيق (Precise) لتثبيت الموقع",
                Toast.LENGTH_LONG
            ).show()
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

    private fun refreshUi() {
        updateStatusBanner()
        populateSavedLocations()
    }

    private fun updateStatusBanner() {
        val state = storage.getActiveMockState()
        ThemeManager.styleCard(this, cardStatus, storage, isHighlightedActive = state.isActive)
        if (state.isActive) {
            val activeColor = if (storage.isDarkGlassMode()) Color.parseColor("#6EE7B7")
            else ContextCompat.getColor(this, R.color.status_active_text)
            tvStatusDot.setTextColor(Color.parseColor("#10B981"))
            tvStatusTitle.setTextColor(activeColor)
            tvStatusTitle.text = getString(R.string.status_active_format, state.name)
            val diag = storage.getMockDiagnostic()
            val coordsLine = formatCoordinates(state.latitude, state.longitude)
            tvStatusCoords.text = if (diag.isNotEmpty()) "$coordsLine\n$diag" else coordsLine
            tvStatusCoords.visibility = View.VISIBLE
            btnStopMock.visibility = View.VISIBLE
            btnStopMock.isEnabled = true
        } else {
            val inactiveColor = ContextCompat.getColor(this, R.color.status_inactive_text)
            tvStatusDot.setTextColor(inactiveColor)
            tvStatusTitle.setTextColor(inactiveColor)
            tvStatusTitle.text = getString(R.string.status_stopped)
            tvStatusCoords.visibility = View.GONE
            btnStopMock.visibility = View.GONE
            btnStopMock.isEnabled = false
        }
    }

    private fun populateSavedLocations() {
        val allLocations = storage.getSavedLocations()
        val activeState = storage.getActiveMockState()
        val palette = ThemeManager.getAccentPalette(storage.getAccentTheme())

        tvSavedHeader.text = if (allLocations.isEmpty()) {
            getString(R.string.section_saved_title)
        } else {
            getString(R.string.section_saved_title_count, allLocations.size)
        }

        tilSearchSaved.visibility = if (allLocations.size >= 2) View.VISIBLE else View.GONE

        val filtered = if (currentSearchFilter.isEmpty()) {
            allLocations
        } else {
            allLocations.filter {
                it.name.contains(currentSearchFilter, ignoreCase = true) ||
                    formatCoordinates(it.latitude, it.longitude).contains(currentSearchFilter)
            }
        }

        layoutSavedLocations.removeAllViews()
        if (filtered.isEmpty()) {
            tvEmptyList.visibility = View.VISIBLE
            return
        }

        tvEmptyList.visibility = View.GONE
        val inflater = LayoutInflater.from(this)
        for (item in filtered) {
            val itemView = inflater.inflate(R.layout.item_saved_location, layoutSavedLocations, false)
            val card = itemView as MaterialCardView
            val tvName = itemView.findViewById<TextView>(R.id.tvItemName)
            val btnFavorite = itemView.findViewById<TextView>(R.id.btnFavorite)
            val tvCoords = itemView.findViewById<TextView>(R.id.tvItemCoords)
            val btnActivate = itemView.findViewById<MaterialButton>(R.id.btnActivate)
            val btnEdit = itemView.findViewById<MaterialButton>(R.id.btnEdit)
            val btnShortcut = itemView.findViewById<MaterialButton>(R.id.btnShortcut)
            val btnDelete = itemView.findViewById<MaterialButton>(R.id.btnDelete)

            val isThisActive = activeState.isActive && activeState.locationId == item.id
            ThemeManager.styleCard(this, card, storage, isHighlightedActive = isThisActive)

            if (isThisActive) {
                btnActivate.text = getString(R.string.btn_active_now)
                btnActivate.backgroundTintList =
                    ContextCompat.getColorStateList(this, R.color.danger_red)
            } else {
                btnActivate.text = getString(R.string.btn_activate)
                btnActivate.backgroundTintList = ColorStateList.valueOf(palette.primaryColor)
            }

            tvName.text = if (isThisActive) "● ${item.name}" else item.name
            btnFavorite.text = if (item.isFavorite) "★" else "☆"
            tvCoords.text = "${formatCoordinates(item.latitude, item.longitude)}  ↗"
            tvCoords.setOnClickListener {
                val uri = Uri.parse("geo:${item.latitude},${item.longitude}?q=${item.latitude},${item.longitude}")
                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                    setPackage("com.google.android.apps.maps")
                }
                try {
                    startActivity(intent)
                } catch (_: Exception) {
                    try {
                        startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("https://www.google.com/maps/search/?api=1&query=${item.latitude},${item.longitude}")
                            )
                        )
                    } catch (_: Exception) {
                        // Ignore.
                    }
                }
            }

            btnFavorite.setOnClickListener {
                storage.toggleFavorite(item.id)
                refreshUi()
            }

            // Toggle ON/OFF directly from the location's own button!
            btnActivate.setOnClickListener {
                if (isThisActive) {
                    stopMockLocation()
                } else {
                    startMockLocation(item)
                }
            }
            btnEdit.setOnClickListener { showEditLocationDialog(item) }
            btnShortcut.setOnClickListener { pinHomeScreenShortcut(item) }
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
        private const val CAPTURE_TIMEOUT_MS = 10000L
        const val ACTION_ACTIVATE_SHORTCUT = "com.example.mockgps.ACTION_ACTIVATE_SHORTCUT"
        const val EXTRA_SHORTCUT_LOCATION_ID = "extra_shortcut_location_id"
    }
}
