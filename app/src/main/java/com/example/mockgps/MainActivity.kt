package com.example.mockgps

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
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
import android.view.inputmethod.InputMethodManager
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
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private lateinit var storage: LocationStorage
    private lateinit var locationManager: LocationManager
    private lateinit var fusedLocationClient: FusedLocationProviderClient

    private lateinit var btnQuickTheme: TextView
    private lateinit var btnOpenSettings: TextView
    private lateinit var cardStatus: MaterialCardView
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvStatusCoords: TextView
    private lateinit var btnStopMock: MaterialButton
    private lateinit var btnLiveVerify: MaterialButton
    private lateinit var etLocationName: TextInputEditText
    private lateinit var btnPickFromMap: MaterialButton
    private lateinit var btnAddNewLocation: MaterialButton
    private lateinit var btnCaptureLocation: MaterialButton
    private lateinit var etManualCoords: TextInputEditText
    private lateinit var btnSaveManual: MaterialButton
    private lateinit var tvSavedHeader: TextView
    private lateinit var tilSearchSaved: TextInputLayout
    private lateinit var etSearchSaved: TextInputEditText
    private lateinit var tvEmptyList: TextView
    private lateinit var layoutSavedLocations: LinearLayout
    private lateinit var btnFooterSettings: MaterialButton

    private val mainHandler = Handler(Looper.getMainLooper())
    private val linkExecutor = Executors.newSingleThreadExecutor()
    private val activeSignals = mutableListOf<CancellationSignal>()
    private var gmsCancellationToken: CancellationTokenSource? = null
    private var legacyLocationListener: LocationListener? = null
    private var captureTimeoutRunnable: Runnable? = null
    private var isCapturingLocation = false
    private var pendingCaptureAfterPermission = false
    private var currentSearchFilter = ""

    private val mapPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val data = result.data!!
            val name = data.getStringExtra(MapPickerActivity.RESULT_NAME).orEmpty()
            val lat = data.getDoubleExtra(MapPickerActivity.RESULT_LAT, Double.NaN)
            val lon = data.getDoubleExtra(MapPickerActivity.RESULT_LON, Double.NaN)
            if (!lat.isNaN() && !lon.isNaN()) {
                val saved = storage.saveOrUpdateLocation(name, lat, lon)
                Toast.makeText(
                    this,
                    "${getString(R.string.toast_location_saved_format, saved.name)} (${formatCoordinates(lat, lon)})",
                    Toast.LENGTH_LONG
                ).show()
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
        storage.applySavedTheme()
        storage.applyAccentTheme(this, noActionBar = true)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        btnQuickTheme = findViewById(R.id.btnQuickTheme)
        btnOpenSettings = findViewById(R.id.btnOpenSettings)
        cardStatus = findViewById(R.id.cardStatus)
        tvStatusTitle = findViewById(R.id.tvStatusTitle)
        tvStatusCoords = findViewById(R.id.tvStatusCoords)
        btnStopMock = findViewById(R.id.btnStopMock)
        btnLiveVerify = findViewById(R.id.btnLiveVerify)
        etLocationName = findViewById(R.id.etLocationName)
        btnPickFromMap = findViewById(R.id.btnPickFromMap)
        btnAddNewLocation = findViewById(R.id.btnAddNewLocation)
        btnCaptureLocation = findViewById(R.id.btnCaptureLocation)
        etManualCoords = findViewById(R.id.etManualCoords)
        btnSaveManual = findViewById(R.id.btnSaveManual)
        tvSavedHeader = findViewById(R.id.tvSavedHeader)
        tilSearchSaved = findViewById(R.id.tilSearchSaved)
        etSearchSaved = findViewById(R.id.etSearchSaved)
        tvEmptyList = findViewById(R.id.tvEmptyList)
        layoutSavedLocations = findViewById(R.id.layoutSavedLocations)
        btnFooterSettings = findViewById(R.id.btnFooterSettings)

        updateQuickThemeIcon()
        btnQuickTheme.setOnClickListener {
            val isNightNow = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            storage.setThemeMode(
                if (isNightNow) LocationStorage.THEME_LIGHT else LocationStorage.THEME_DARK
            )
        }

        val openSettingsClick = View.OnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        btnOpenSettings.setOnClickListener(openSettingsClick)
        btnFooterSettings.setOnClickListener(openSettingsClick)

        btnPickFromMap.setOnClickListener {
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
        btnSaveManual.setOnClickListener { saveManualCoordinates() }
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

        requestRequiredPermissionsIfNeeded()
        refreshUi()
        handleIncomingIntent(intent)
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

    private fun updateQuickThemeIcon() {
        val isNightNow = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        btnQuickTheme.text = if (isNightNow) "☀" else "🌙"
    }

    private fun handleIncomingIntent(incomingIntent: Intent?) {
        if (incomingIntent == null) return
        when (incomingIntent.action) {
            Intent.ACTION_SEND -> {
                val sharedText = incomingIntent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
                if (sharedText.isNotEmpty()) {
                    etManualCoords.setText(sharedText)
                    saveManualCoordinates()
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
                    sb.append("الحالة الحالية: الموقع الوهمي متوقف\n\n")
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
                        sb.append("\n\n✓ ممتاز! خرائط Google وجميع التطبيقات تقرأ الموقع الوهمي بدقة تامة.")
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
        val meta = "الدقة: ${actual.accuracy.toInt()}م | العمر: ${ageSec}ث | وهمي: ${if (isMockFlag) "نعم" else "لا"}"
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
                if (nameText.isNotEmpty()) {
                    etLocationName.setText(nameText)
                } else if (storage.getSavedLocations().isNotEmpty()) {
                    etLocationName.setText("")
                }
                etManualCoords.setText(coordsText)
                saveManualCoordinates()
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
                val parsed = parseCoordinates(coordsRaw)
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

    private fun saveManualCoordinates() {
        val raw = etManualCoords.text?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) {
            Toast.makeText(this, getString(R.string.toast_invalid_coords), Toast.LENGTH_LONG).show()
            return
        }

        val urlInText = CoordinateParser.extractFirstUrl(raw)
        val sharedPlaceName = CoordinateParser.extractPlaceNameFromShareText(raw)
        if (urlInText != null) {
            val fromUrl = CoordinateParser.parseCoordinatesFromUrlOrHtml(urlInText)
            if (fromUrl != null) {
                val urlName = CoordinateParser.extractPlaceNameFromUrl(urlInText) ?: sharedPlaceName
                commitManualLocation(fromUrl.first, fromUrl.second, urlName)
                return
            }
            btnSaveManual.isEnabled = false
            hideKeyboard()
            Toast.makeText(this, getString(R.string.toast_resolving_link), Toast.LENGTH_SHORT).show()
            linkExecutor.execute {
                val (resolved, discoveredName) = CoordinateParser.resolveShortUrlNetwork(urlInText)
                val finalResult = resolved ?: discoveredName?.let { placeName ->
                    geocodePlaceNameWorldwide(placeName)?.let { (lat, lon) ->
                        ParsedLocationResult(lat, lon, placeName)
                    }
                }
                mainHandler.post {
                    if (isFinishing || isDestroyed) return@post
                    btnSaveManual.isEnabled = true
                    if (finalResult != null) {
                        val placeName = finalResult.suggestedName ?: sharedPlaceName
                        commitManualLocation(finalResult.latitude, finalResult.longitude, placeName)
                    } else {
                        Toast.makeText(
                            this,
                            getString(R.string.toast_invalid_coords),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
            return
        }

        val parsed = CoordinateParser.parsePlainCoordinates(raw)
        if (parsed == null) {
            Toast.makeText(this, getString(R.string.toast_invalid_coords), Toast.LENGTH_LONG).show()
            return
        }

        commitManualLocation(parsed.first, parsed.second, sharedPlaceName)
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
            val encoded = java.net.URLEncoder.encode(placeName, "UTF-8")
            val url = URL("https://photon.komoot.io/api/?q=$encoded&limit=1")
            conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("User-Agent", "LocationPinAndroidApp/4.0")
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

    private fun commitManualLocation(lat: Double, lon: Double, suggestedName: String? = null) {
        val typedName = etLocationName.text?.toString()?.trim().orEmpty()
        val hasSavedLocations = storage.getSavedLocations().isNotEmpty()
        val effectiveName = when {
            typedName.isNotEmpty() && !(hasSavedLocations && typedName == LocationStorage.DEFAULT_LOCATION_NAME && !suggestedName.isNullOrBlank()) -> typedName
            !suggestedName.isNullOrBlank() -> suggestedName
            else -> typedName
        }

        val saved = storage.saveOrUpdateLocation(effectiveName, lat, lon)
        etManualCoords.setText("")
        etLocationName.setText("")
        hideKeyboard()
        Toast.makeText(
            this,
            "${getString(R.string.toast_location_saved_format, saved.name)} (${formatCoordinates(lat, lon)})",
            Toast.LENGTH_LONG
        ).show()
        refreshUi()
    }

    private fun extractPlaceNameFromShareText(text: String): String? {
        val beforeUrl = text.substringBefore("http://").substringBefore("https://").trim()
        val firstLine = beforeUrl.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (firstLine.length in 2..60 && !firstLine.matches(Regex("""^[-+0-9.,°\s'"NSEWnsew]+$"""))) {
            return firstLine
        }
        return null
    }

    private fun extractPlaceNameFromUrl(url: String): String? {
        val m = Regex("""/maps/place/([^/@?]+)""").find(url) ?: return null
        val decoded = try {
            URLDecoder.decode(m.groupValues[1].replace('+', ' '), "UTF-8").trim()
        } catch (_: Exception) {
            ""
        }
        return decoded.takeIf { it.length in 2..60 }
    }

    private fun extractFirstUrl(text: String): String? {
        return Regex("""https?://\S+""").find(text)?.value?.trimEnd(')', ']', '.', ',', ';')
    }

    private fun resolveCoordinatesFromShortUrl(initialUrl: String): Triple<Double, Double, String?>? {
        var currentUrl = initialUrl
        var discoveredName: String? = extractPlaceNameFromUrl(initialUrl)
        for (hop in 0 until 8) {
            discoveredName = discoveredName ?: extractPlaceNameFromUrl(currentUrl)
            parseCoordinatesFromUrlOrHtml(currentUrl)?.let {
                return Triple(it.first, it.second, discoveredName)
            }

            var conn: HttpURLConnection? = null
            try {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 8000
                    readTimeout = 8000
                    requestMethod = "GET"
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
                    )
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val locationHeader = conn.getHeaderField("Location") ?: break
                    val nextUrl = URL(URL(currentUrl), locationHeader).toString()
                    val continueMatch = Regex("""[?&]continue=([^&]+)""").find(nextUrl)
                    currentUrl = if (continueMatch != null) {
                        try {
                            URLDecoder.decode(continueMatch.groupValues[1], "UTF-8")
                        } catch (_: Exception) {
                            nextUrl
                        }
                    } else {
                        nextUrl
                    }
                    discoveredName = discoveredName ?: extractPlaceNameFromUrl(currentUrl)
                    parseCoordinatesFromUrlOrHtml(currentUrl)?.let {
                        return Triple(it.first, it.second, discoveredName)
                    }
                    continue
                }

                val sb = StringBuilder()
                conn.inputStream.bufferedReader().use { reader ->
                    val chunk = CharArray(8192)
                    var total = 0
                    while (total < 400_000) {
                        val n = reader.read(chunk)
                        if (n <= 0) break
                        sb.append(chunk, 0, n)
                        total += n
                    }
                }
                parseCoordinatesFromUrlOrHtml(sb.toString())?.let {
                    return Triple(it.first, it.second, discoveredName)
                }
                break
            } catch (_: Exception) {
                break
            } finally {
                conn?.disconnect()
            }
        }
        return parseCoordinatesFromUrlOrHtml(currentUrl)?.let {
            Triple(it.first, it.second, discoveredName)
        } ?: discoveredName?.let { placeName ->
            geocodePlaceName(placeName)?.let { (lat, lon) -> Triple(lat, lon, placeName) }
        }
    }

    private fun geocodePlaceName(placeName: String): Pair<Double, Double>? {
        if (!Geocoder.isPresent()) return null
        return try {
            val geocoder = Geocoder(this, Locale.getDefault())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                var result: Pair<Double, Double>? = null
                val latch = CountDownLatch(1)
                geocoder.getFromLocationName(placeName, 1) { addresses ->
                    val first = addresses.firstOrNull()
                    if (first != null) {
                        result = first.latitude to first.longitude
                    }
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

    private fun parseCoordinatesFromUrlOrHtml(text: String): Pair<Double, Double>? {
        val decoded = try {
            URLDecoder.decode(text, "UTF-8")
        } catch (_: Exception) {
            text
        }
        val candidates = listOf(text, decoded)
        val patterns = listOf(
            Regex("""!3d(-?\d+\.\d+)!4d(-?\d+\.\d+)"""),
            Regex("""@(-?\d+\.\d+)\s*,\s*(-?\d+\.\d+)"""),
            Regex("""[?&](?:q|ll|center|destination|sll)=(-?\d+\.\d+)\s*,\s*(-?\d+\.\d+)"""),
            Regex("""/search/(-?\d+\.\d+)\s*,\s*\+?(-?\d+\.\d+)"""),
            Regex("""center=(-?\d+\.\d+)%2C(-?\d+\.\d+)""", RegexOption.IGNORE_CASE),
            Regex("""\[null,null,(-?\d+\.\d+),(-?\d+\.\d+)\]"""),
            Regex("""\\"latitude\\"\s*:\s*(-?\d+\.\d+)\s*,\s*\\"longitude\\"\s*:\s*(-?\d+\.\d+)"""),
            Regex(""""latitude"\s*:\s*(-?\d+\.\d+)\s*,\s*"longitude"\s*:\s*(-?\d+\.\d+)""")
        )
        for (candidate in candidates) {
            for (pattern in patterns) {
                val m = pattern.find(candidate) ?: continue
                val lat = m.groupValues[1].toDoubleOrNull() ?: continue
                val lon = m.groupValues[2].toDoubleOrNull() ?: continue
                if (isValidLatLon(lat, lon)) return lat to lon
            }
        }
        return null
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        currentFocus?.windowToken?.let { token ->
            imm?.hideSoftInputFromWindow(token, 0)
        }
    }

    private fun normalizeDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                in '٠'..'٩' -> sb.append(('0'.code + (ch.code - '٠'.code)).toChar())
                in '۰'..'۹' -> sb.append(('0'.code + (ch.code - '۰'.code)).toChar())
                '٫' -> sb.append('.')
                '،', '؛' -> sb.append(',')
                '−', '–', '—' -> sb.append('-')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun parseCoordinates(rawInput: String): Pair<Double, Double>? {
        val normalized = normalizeDigits(rawInput).trim()
        if (normalized.isEmpty()) return null

        val atMatch = Regex("""@(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)""").find(normalized)
        if (atMatch != null) {
            val lat = atMatch.groupValues[1].toDoubleOrNull()
            val lon = atMatch.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && isValidLatLon(lat, lon)) return lat to lon
        }

        val bangMatch = Regex("""!3d(-?\d+(?:\.\d+)?)!4d(-?\d+(?:\.\d+)?)""").find(normalized)
        if (bangMatch != null) {
            val lat = bangMatch.groupValues[1].toDoubleOrNull()
            val lon = bangMatch.groupValues[2].toDoubleOrNull()
            if (lat != null && lon != null && isValidLatLon(lat, lon)) return lat to lon
        }

        val dmsRegex = Regex(
            """(\d{1,3})[°\s]+(\d{1,2})['′\s]+(\d{1,2}(?:\.\d+)?)["″\s]*([NnSsEeWw])"""
        )
        val dmsMatches = dmsRegex.findAll(normalized).toList()
        if (dmsMatches.size >= 2) {
            fun toDecimal(m: MatchResult): Double {
                val deg = m.groupValues[1].toDouble()
                val min = m.groupValues[2].toDouble()
                val sec = m.groupValues[3].toDouble()
                val dir = m.groupValues[4].uppercase(Locale.US)
                val value = deg + min / 60.0 + sec / 3600.0
                return if (dir == "S" || dir == "W") -value else value
            }
            val lat = toDecimal(dmsMatches[0])
            val lon = toDecimal(dmsMatches[1])
            if (isValidLatLon(lat, lon)) return lat to lon
        }

        val numberWithDirRegex = Regex("""(-?\d+(?:\.\d+)?)\s*°?\s*([NnSsEeWw])?""")
        val numMatches = numberWithDirRegex.findAll(normalized).toList()
        if (numMatches.size >= 2) {
            fun parseVal(m: MatchResult): Double? {
                val base = m.groupValues[1].toDoubleOrNull() ?: return null
                val dir = m.groupValues[2].uppercase(Locale.US)
                return when (dir) {
                    "S", "W" -> -kotlin.math.abs(base)
                    "N", "E" -> kotlin.math.abs(base)
                    else -> base
                }
            }
            val lat = parseVal(numMatches[0])
            val lon = parseVal(numMatches[1])
            if (lat != null && lon != null && isValidLatLon(lat, lon)) return lat to lon
        }

        return null
    }

    private fun isValidLatLon(lat: Double, lon: Double): Boolean {
        return lat in -90.0..90.0 && lon in -180.0..180.0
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
            Toast.makeText(
                this,
                getString(R.string.toast_location_fetch_failed),
                Toast.LENGTH_LONG
            ).show()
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
                "يرجى منح صلاحية الموقع الدقيق (Precise) لتفعيل الموقع الوهمي",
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
        updateQuickThemeIcon()
    }

    private fun updateStatusBanner() {
        val state = storage.getActiveMockState()
        if (state.isActive) {
            cardStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_active_bg))
            cardStatus.strokeColor = ContextCompat.getColor(this, R.color.status_active_stroke)
            tvStatusTitle.setTextColor(ContextCompat.getColor(this, R.color.status_active_text))
            tvStatusTitle.text = getString(R.string.status_active_format, state.name)
            val diag = storage.getMockDiagnostic()
            val coordsLine = formatCoordinates(state.latitude, state.longitude)
            tvStatusCoords.text = if (diag.isNotEmpty()) "$coordsLine\n$diag" else coordsLine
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
        val allLocations = storage.getSavedLocations()
        val activeState = storage.getActiveMockState()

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
            if (isThisActive) {
                card.setCardBackgroundColor(ContextCompat.getColor(this, R.color.status_active_bg))
                card.strokeColor = ContextCompat.getColor(this, R.color.status_active_stroke)
                btnActivate.text = getString(R.string.btn_active_now)
                btnActivate.backgroundTintList =
                    ContextCompat.getColorStateList(this, R.color.status_active_stroke)
            } else {
                card.setCardBackgroundColor(ContextCompat.getColor(this, R.color.card_surface))
                card.strokeColor = ContextCompat.getColor(this, R.color.card_stroke)
                btnActivate.text = getString(R.string.btn_activate)
                btnActivate.backgroundTintList =
                    ContextCompat.getColorStateList(this, R.color.primary_blue)
            }

            tvName.text = item.name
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

            btnActivate.setOnClickListener { startMockLocation(item) }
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
