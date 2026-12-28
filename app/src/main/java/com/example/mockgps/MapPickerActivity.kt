package com.example.mockgps

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class MapPickerActivity : AppCompatActivity() {

    private lateinit var etMapSearch: TextInputEditText
    private lateinit var btnMapSearch: MaterialButton
    private lateinit var layoutQuickCities: LinearLayout
    private lateinit var btnLayerNormal: MaterialButton
    private lateinit var btnLayerSatellite: MaterialButton
    private lateinit var btnLayerHybrid: MaterialButton
    private lateinit var btnMapMyLocation: MaterialButton
    private lateinit var webViewMap: WebView
    private lateinit var tvMapSelectedCoords: TextView
    private lateinit var tvMapSelectedAddress: TextView
    private lateinit var etMapLocationName: TextInputEditText
    private lateinit var btnConfirmMapLocation: MaterialButton
    private lateinit var btnPreviewInGoogleMaps: MaterialButton

    private val mainHandler = Handler(Looper.getMainLooper())
    private val searchExecutor = Executors.newSingleThreadExecutor()
    private val reverseGeocodeExecutor = Executors.newSingleThreadExecutor()
    private var pendingReverseRunnable: Runnable? = null

    // Default center: Kuwait City (29.3759, 47.9774)
    private var selectedLat: Double = 29.3759
    private var selectedLon: Double = 47.9774

    private data class SearchCandidate(
        val lat: Double,
        val lon: Double,
        val label: String,
        val shortName: String,
        val priorityBoost: Int
    )

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        val storage = LocationStorage(this)
        storage.applySavedLanguage()
        storage.applySavedTheme()
        storage.applyAccentTheme(this, noActionBar = false)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_map_picker)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        etMapSearch = findViewById(R.id.etMapSearch)
        btnMapSearch = findViewById(R.id.btnMapSearch)
        layoutQuickCities = findViewById(R.id.layoutQuickCities)
        btnLayerNormal = findViewById(R.id.btnLayerNormal)
        btnLayerSatellite = findViewById(R.id.btnLayerSatellite)
        btnLayerHybrid = findViewById(R.id.btnLayerHybrid)
        btnMapMyLocation = findViewById(R.id.btnMapMyLocation)
        webViewMap = findViewById(R.id.webViewMap)
        tvMapSelectedCoords = findViewById(R.id.tvMapSelectedCoords)
        tvMapSelectedAddress = findViewById(R.id.tvMapSelectedAddress)
        etMapLocationName = findViewById(R.id.etMapLocationName)
        btnConfirmMapLocation = findViewById(R.id.btnConfirmMapLocation)
        btnPreviewInGoogleMaps = findViewById(R.id.btnPreviewInGoogleMaps)

        selectedLat = intent.getDoubleExtra(EXTRA_INIT_LAT, 29.3759)
        selectedLon = intent.getDoubleExtra(EXTRA_INIT_LON, 47.9774)
        val initName = intent.getStringExtra(EXTRA_INIT_NAME).orEmpty()
        if (initName.isNotEmpty()) {
            etMapLocationName.setText(initName)
        }
        updateCoordsLabel()
        scheduleReverseAddress(selectedLat, selectedLon)
        setupQuickCityChips()

        // Smooth 60fps WebView map settings (no WebView zoom fighting Leaflet touch)
        webViewMap.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        webViewMap.isVerticalScrollBarEnabled = false
        webViewMap.isHorizontalScrollBarEnabled = false
        webViewMap.overScrollMode = View.OVER_SCROLL_NEVER
        webViewMap.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_CACHE_ELSE_NETWORK
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        webViewMap.webViewClient = WebViewClient()
        webViewMap.webChromeClient = WebChromeClient()
        webViewMap.addJavascriptInterface(MapBridge(), "AndroidMap")
        webViewMap.loadDataWithBaseURL(
            "https://maps.google.com",
            buildSmoothGoogleLeafletHtml(selectedLat, selectedLon),
            "text/html",
            "UTF-8",
            null
        )

        btnMapSearch.setOnClickListener { performSearch() }
        etMapSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                performSearch()
                true
            } else {
                false
            }
        }

        btnLayerNormal.setOnClickListener {
            webViewMap.evaluateJavascript("setLayer('normal');", null)
            highlightLayerButton(btnLayerNormal)
        }
        btnLayerSatellite.setOnClickListener {
            webViewMap.evaluateJavascript("setLayer('satellite');", null)
            highlightLayerButton(btnLayerSatellite)
        }
        btnLayerHybrid.setOnClickListener {
            webViewMap.evaluateJavascript("setLayer('hybrid');", null)
            highlightLayerButton(btnLayerHybrid)
        }

        btnMapMyLocation.setOnClickListener { flyToMyCurrentLocation() }

        btnPreviewInGoogleMaps.setOnClickListener {
            val label = URLEncoder.encode(
                etMapLocationName.text?.toString()?.trim().orEmpty().ifBlank { "Location Pin" },
                "UTF-8"
            )
            val uri = Uri.parse("geo:$selectedLat,$selectedLon?q=$selectedLat,$selectedLon($label)")
            val mapIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.google.android.apps.maps")
            }
            try {
                startActivity(mapIntent)
            } catch (_: Exception) {
                try {
                    startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("https://www.google.com/maps/search/?api=1&query=$selectedLat,$selectedLon")
                        )
                    )
                } catch (_: Exception) {
                    // Ignore.
                }
            }
        }

        btnConfirmMapLocation.setOnClickListener {
            val name = etMapLocationName.text?.toString()?.trim().orEmpty()
            val result = Intent().apply {
                putExtra(RESULT_NAME, name)
                putExtra(RESULT_LAT, selectedLat)
                putExtra(RESULT_LON, selectedLon)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun setupQuickCityChips() {
        val quickCities = listOf(
            Triple("الكويت", 29.3759, 47.9774),
            Triple("حولي", 29.3328, 48.0286),
            Triple("السالمية", 29.3339, 48.0761),
            Triple("الفروانية", 29.2775, 47.9586),
            Triple("الأحمدي", 29.0769, 48.0838),
            Triple("الجهراء", 29.3375, 47.6581),
            Triple("القاهرة", 30.0444, 31.2357),
            Triple("الجيزة", 30.0131, 31.2089),
            Triple("الإسكندرية", 31.2001, 29.9187),
            Triple("المنصورة", 31.0409, 31.3785),
            Triple("دبي", 25.2048, 55.2708),
            Triple("الرياض", 24.7136, 46.6753)
        )
        val density = resources.displayMetrics.density
        layoutQuickCities.removeAllViews()
        for ((cityName, lat, lon) in quickCities) {
            val chip = MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = cityName
                textSize = 11f
                minWidth = 0
                minimumWidth = 0
                insetTop = 0
                insetBottom = 0
                setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
                cornerRadius = (16 * density).toInt()
                setTextColor(ContextCompat.getColor(this@MapPickerActivity, R.color.text_primary))
                strokeColor = ContextCompat.getColorStateList(this@MapPickerActivity, R.color.card_stroke)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (32 * density).toInt()
                ).apply {
                    marginEnd = (6 * density).toInt()
                }
                setOnClickListener {
                    selectedLat = lat
                    selectedLon = lon
                    updateCoordsLabel()
                    scheduleReverseAddress(lat, lon)
                    if (etMapLocationName.text.isNullOrBlank()) {
                        etMapLocationName.setText(cityName)
                    }
                    webViewMap.evaluateJavascript("setPin($lat, $lon, 13);", null)
                }
            }
            layoutQuickCities.addView(chip)
        }
    }

    private fun highlightLayerButton(activeBtn: MaterialButton) {
        val all = listOf(btnLayerNormal, btnLayerSatellite, btnLayerHybrid)
        for (btn in all) {
            if (btn == activeBtn) {
                btn.setTextColor(ContextCompat.getColor(this, R.color.primary_blue))
                btn.strokeColor = ContextCompat.getColorStateList(this, R.color.primary_blue)
            } else {
                btn.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
                btn.strokeColor = ContextCompat.getColorStateList(this, R.color.card_stroke)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun flyToMyCurrentLocation() {
        val fineGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!fineGranted) {
            Toast.makeText(this, getString(R.string.toast_location_permission_required), Toast.LENGTH_SHORT).show()
            return
        }
        LocationServices.getFusedLocationProviderClient(this).lastLocation
            .addOnSuccessListener { loc ->
                if (loc != null) {
                    selectedLat = loc.latitude
                    selectedLon = loc.longitude
                    updateCoordsLabel()
                    scheduleReverseAddress(selectedLat, selectedLon)
                    webViewMap.evaluateJavascript("setPin($selectedLat, $selectedLon, 16);", null)
                } else {
                    Toast.makeText(this, getString(R.string.toast_location_fetch_failed), Toast.LENGTH_SHORT).show()
                }
            }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onDestroy() {
        pendingReverseRunnable?.let { mainHandler.removeCallbacks(it) }
        searchExecutor.shutdownNow()
        reverseGeocodeExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun updateCoordsLabel() {
        tvMapSelectedCoords.text = String.format(Locale.US, "%.6f, %.6f", selectedLat, selectedLon)
    }

    private fun scheduleReverseAddress(lat: Double, lon: Double) {
        pendingReverseRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable { fetchReverseAddress(lat, lon) }
        pendingReverseRunnable = r
        mainHandler.postDelayed(r, 450L)
    }

    private fun fetchReverseAddress(lat: Double, lon: Double) {
        if (!Geocoder.isPresent()) return
        reverseGeocodeExecutor.execute {
            val addressText = try {
                val geocoder = Geocoder(this, Locale("ar"))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    var res: String? = null
                    val latch = CountDownLatch(1)
                    geocoder.getFromLocation(lat, lon, 1) { list ->
                        val addr = list.firstOrNull()
                        if (addr != null) {
                            res = listOfNotNull(addr.subLocality, addr.locality, addr.adminArea, addr.countryName)
                                .distinct()
                                .joinToString("، ")
                        }
                        latch.countDown()
                    }
                    latch.await(4, TimeUnit.SECONDS)
                    res
                } else {
                    @Suppress("DEPRECATION")
                    val addr = geocoder.getFromLocation(lat, lon, 1)?.firstOrNull()
                    if (addr != null) {
                        listOfNotNull(addr.subLocality, addr.locality, addr.adminArea, addr.countryName)
                            .distinct()
                            .joinToString("، ")
                    } else null
                }
            } catch (_: Exception) {
                null
            }

            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                if (!addressText.isNullOrBlank()) {
                    tvMapSelectedAddress.text = addressText
                    tvMapSelectedAddress.visibility = View.VISIBLE
                } else {
                    tvMapSelectedAddress.visibility = View.GONE
                }
            }
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        currentFocus?.windowToken?.let { imm?.hideSoftInputFromWindow(it, 0) }
    }

    private fun performSearch() {
        val query = etMapSearch.text?.toString()?.trim().orEmpty()
        if (query.isEmpty()) return
        hideKeyboard()

        // Direct coordinate paste inside map search bar!
        CoordinateParser.parsePlainCoordinates(query)?.let { (lat, lon) ->
            selectedLat = lat
            selectedLon = lon
            updateCoordsLabel()
            scheduleReverseAddress(lat, lon)
            webViewMap.evaluateJavascript("setPin($lat, $lon, 16);", null)
            return
        }

        btnMapSearch.isEnabled = false
        searchExecutor.execute {
            val candidates = searchWorldwideWithKuwaitEgyptFocus(query)

            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                btnMapSearch.isEnabled = true
                when {
                    candidates.isEmpty() -> {
                        Toast.makeText(
                            this,
                            "لم يتم العثور على المكان، يمكنك تحريك الخريطة أو الضغط مباشرة",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    candidates.size == 1 -> {
                        applyPickedCandidate(candidates[0], query)
                    }
                    else -> {
                        val labels = candidates.map { it.label }.toTypedArray()
                        AlertDialog.Builder(this)
                            .setTitle("اختر المكان الدقيق")
                            .setItems(labels) { _, which ->
                                applyPickedCandidate(candidates[which], query)
                            }
                            .setNegativeButton(R.string.btn_cancel, null)
                            .show()
                    }
                }
            }
        }
    }

    private fun applyPickedCandidate(candidate: SearchCandidate, fallbackQuery: String) {
        selectedLat = candidate.lat
        selectedLon = candidate.lon
        updateCoordsLabel()
        scheduleReverseAddress(candidate.lat, candidate.lon)
        if (etMapLocationName.text.isNullOrBlank()) {
            etMapLocationName.setText(candidate.shortName.ifBlank { fallbackQuery })
        }
        webViewMap.evaluateJavascript("setPin(${candidate.lat}, ${candidate.lon}, 16);", null)
    }

    /**
     * Multi-engine search prioritizing Kuwait & Egypt matches while returning full worldwide results.
     */
    private fun searchWorldwideWithKuwaitEgyptFocus(query: String): List<SearchCandidate> {
        val rawResults = mutableListOf<SearchCandidate>()

        // 1. Android Geocoder (Google's own database — best for Kuwait blocks/streets & Egypt areas!)
        rawResults.addAll(searchAndroidGeocoderList(query, Locale("ar")))
        rawResults.addAll(searchAndroidGeocoderList(query, Locale.US))

        // If user typed a short area name without specifying country, also check Kuwait & Egypt explicitly
        val lower = query.lowercase(Locale.US)
        val mentionsCountry = lower.contains("كويت") || lower.contains("kuwait") ||
            lower.contains("مصر") || lower.contains("egypt") ||
            lower.contains("لبنان") || lower.contains("lebanon") ||
            lower.contains("سعود") || lower.contains("saudi") ||
            lower.contains("امارات") || lower.contains("uae") || lower.contains("dubai")
        if (!mentionsCountry && rawResults.size < 3) {
            rawResults.addAll(searchAndroidGeocoderList("$query, الكويت", Locale("ar")))
            rawResults.addAll(searchAndroidGeocoderList("$query, مصر", Locale("ar")))
        }

        // 2. Nominatim worldwide (Arabic + English)
        if (rawResults.size < 5) {
            rawResults.addAll(searchNominatimList(query))
        }

        // 3. Photon worldwide fallback
        if (rawResults.size < 3) {
            rawResults.addAll(searchPhotonList(query))
        }

        // Deduplicate results within ~500m and sort with Kuwait & Egypt priority boost
        val deduped = mutableListOf<SearchCandidate>()
        for (c in rawResults.sortedByDescending { it.priorityBoost }) {
            val isDuplicate = deduped.any {
                abs(it.lat - c.lat) < 0.005 && abs(it.lon - c.lon) < 0.005
            }
            if (!isDuplicate) {
                deduped.add(c)
                if (deduped.size >= 6) break
            }
        }
        return deduped
    }

    private fun computeRegionBoost(countryCode: String?, label: String): Int {
        val cc = countryCode?.uppercase(Locale.US).orEmpty()
        val l = label.lowercase(Locale.US)
        return when {
            cc == "KW" || l.contains("الكويت") || l.contains("kuwait") -> 100
            cc == "EG" || l.contains("مصر") || l.contains("egypt") -> 95
            else -> 10
        }
    }

    private fun searchAndroidGeocoderList(query: String, locale: Locale): List<SearchCandidate> {
        if (!Geocoder.isPresent()) return emptyList()
        return try {
            val geocoder = Geocoder(this, locale)
            val addresses = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                var list: List<android.location.Address> = emptyList()
                val latch = CountDownLatch(1)
                geocoder.getFromLocationName(query, 5) { res ->
                    list = res
                    latch.countDown()
                }
                latch.await(4, TimeUnit.SECONDS)
                list
            } else {
                @Suppress("DEPRECATION")
                geocoder.getFromLocationName(query, 5).orEmpty()
            }

            addresses.map { addr ->
                val shortName = addr.featureName ?: addr.subLocality ?: addr.locality ?: query
                val label = listOfNotNull(
                    addr.featureName,
                    addr.subLocality,
                    addr.locality,
                    addr.adminArea,
                    addr.countryName
                ).distinct().joinToString("، ").ifBlank { query }
                SearchCandidate(
                    lat = addr.latitude,
                    lon = addr.longitude,
                    label = label,
                    shortName = shortName,
                    priorityBoost = computeRegionBoost(addr.countryCode, label) + 10
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun searchNominatimList(query: String): List<SearchCandidate> {
        var conn: HttpURLConnection? = null
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = URL("https://nominatim.openstreetmap.org/search?format=json&addressdetails=1&limit=5&q=$encoded")
            conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("User-Agent", "LocationPinAndroidApp/5.2 (support@locationpin.app)")
                setRequestProperty("Accept-Language", "ar,en")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONArray(body)
            val list = mutableListOf<SearchCandidate>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val lat = obj.optString("lat").toDoubleOrNull() ?: continue
                val lon = obj.optString("lon").toDoubleOrNull() ?: continue
                val display = obj.optString("display_name", query)
                val shortName = obj.optString("name").ifBlank { display.substringBefore(",") }
                val cc = obj.optJSONObject("address")?.optString("country_code")
                list.add(
                    SearchCandidate(
                        lat = lat,
                        lon = lon,
                        label = display.take(90),
                        shortName = shortName,
                        priorityBoost = computeRegionBoost(cc, display)
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        } finally {
            conn?.disconnect()
        }
    }

    private fun searchPhotonList(query: String): List<SearchCandidate> {
        var conn: HttpURLConnection? = null
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = URL("https://photon.komoot.io/api/?q=$encoded&limit=5")
            conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("User-Agent", "LocationPinAndroidApp/5.2")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val features = JSONObject(body).optJSONArray("features") ?: return emptyList()
            val list = mutableListOf<SearchCandidate>()
            for (i in 0 until features.length()) {
                val f = features.optJSONObject(i) ?: continue
                val coords = f.getJSONObject("geometry").getJSONArray("coordinates")
                val props = f.optJSONObject("properties")
                val shortName = props?.optString("name").orEmpty().ifBlank { query }
                val label = listOfNotNull(
                    props?.optString("name")?.takeIf { it.isNotBlank() },
                    props?.optString("city")?.takeIf { it.isNotBlank() },
                    props?.optString("country")?.takeIf { it.isNotBlank() }
                ).distinct().joinToString("، ").ifBlank { query }
                val cc = props?.optString("countrycode")
                list.add(
                    SearchCandidate(
                        lat = coords.getDouble(1),
                        lon = coords.getDouble(0),
                        label = label,
                        shortName = shortName,
                        priorityBoost = computeRegionBoost(cc, label)
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        } finally {
            conn?.disconnect()
        }
    }

    inner class MapBridge {
        @JavascriptInterface
        fun onPinMoved(lat: Double, lon: Double) {
            mainHandler.post {
                selectedLat = lat
                selectedLon = lon
                updateCoordsLabel()
                scheduleReverseAddress(lat, lon)
            }
        }
    }

    private fun buildSmoothGoogleLeafletHtml(lat: Double, lon: Double): String {
        return """
            <!DOCTYPE html>
            <html>
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
              <link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css" />
              <script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js"></script>
              <style>
                html, body, #map {
                  margin: 0; padding: 0; width: 100%; height: 100%;
                  background: #E5E7EB;
                  touch-action: none;
                  -webkit-user-select: none;
                  user-select: none;
                }
                .leaflet-tile {
                  will-change: transform;
                }
                .center-pin {
                  position: fixed;
                  top: 50%;
                  left: 50%;
                  transform: translate(-50%, -100%);
                  z-index: 1000;
                  pointer-events: none;
                  font-size: 36px;
                  filter: drop-shadow(0 3px 4px rgba(0,0,0,0.45));
                }
                .center-dot {
                  position: fixed;
                  top: 50%;
                  left: 50%;
                  width: 8px;
                  height: 8px;
                  margin-left: -4px;
                  margin-top: -4px;
                  border-radius: 50%;
                  background: #EF4444;
                  border: 2px solid #FFFFFF;
                  z-index: 999;
                  pointer-events: none;
                }
              </style>
            </head>
            <body>
              <div id="map"></div>
              <div class="center-dot"></div>
              <div class="center-pin">📍</div>
              <script>
                var map = L.map('map', {
                  zoomControl: true,
                  preferCanvas: true,
                  fadeAnimation: false,
                  zoomAnimation: true,
                  inertia: true,
                  inertiaDeceleration: 3000
                }).setView([$lat, $lon], 14);

                var tileOpts = {
                  maxZoom: 20,
                  subdomains: ['0','1','2','3'],
                  keepBuffer: 6,
                  updateWhenIdle: false,
                  updateWhenZooming: false,
                  crossOrigin: true
                };

                var googleNormal = L.tileLayer('https://mt{s}.google.com/vt/lyrs=m&hl=ar&x={x}&y={y}&z={z}', tileOpts);
                var googleSat = L.tileLayer('https://mt{s}.google.com/vt/lyrs=s&hl=ar&x={x}&y={y}&z={z}', tileOpts);
                var googleHybrid = L.tileLayer('https://mt{s}.google.com/vt/lyrs=y&hl=ar&x={x}&y={y}&z={z}', tileOpts);

                var currentLayer = googleNormal.addTo(map);

                function setLayer(type) {
                  map.removeLayer(currentLayer);
                  if (type === 'satellite') {
                    currentLayer = googleSat.addTo(map);
                  } else if (type === 'hybrid') {
                    currentLayer = googleHybrid.addTo(map);
                  } else {
                    currentLayer = googleNormal.addTo(map);
                  }
                }

                function notifyCenter() {
                  var c = map.getCenter();
                  if (window.AndroidMap) {
                    window.AndroidMap.onPinMoved(c.lat, c.lng);
                  }
                }
                map.on('moveend', notifyCenter);
                map.on('click', function(e) {
                  map.panTo(e.latlng, { animate: true, duration: 0.25 });
                });
                function setPin(lat, lon, zoom) {
                  map.setView([lat, lon], zoom || 15, { animate: true });
                  notifyCenter();
                }
              </script>
            </body>
            </html>
        """.trimIndent()
    }

    companion object {
        const val EXTRA_INIT_LAT = "extra_init_lat"
        const val EXTRA_INIT_LON = "extra_init_lon"
        const val EXTRA_INIT_NAME = "extra_init_name"
        const val RESULT_NAME = "result_name"
        const val RESULT_LAT = "result_lat"
        const val RESULT_LON = "result_lon"
    }
}
