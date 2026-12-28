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
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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

class MapPickerActivity : AppCompatActivity() {

    private lateinit var etMapSearch: TextInputEditText
    private lateinit var btnMapSearch: MaterialButton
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

    private var selectedLat: Double = 33.8938
    private var selectedLon: Double = 35.5418

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        val storage = LocationStorage(this)
        storage.applySavedTheme()
        storage.applyAccentTheme(this, noActionBar = false)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_map_picker)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        etMapSearch = findViewById(R.id.etMapSearch)
        btnMapSearch = findViewById(R.id.btnMapSearch)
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

        selectedLat = intent.getDoubleExtra(EXTRA_INIT_LAT, 33.8938)
        selectedLon = intent.getDoubleExtra(EXTRA_INIT_LON, 35.5418)
        val initName = intent.getStringExtra(EXTRA_INIT_NAME).orEmpty()
        if (initName.isNotEmpty()) {
            etMapLocationName.setText(initName)
        }
        updateCoordsLabel()
        fetchReverseAddress(selectedLat, selectedLon)

        webViewMap.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        webViewMap.settings.javaScriptEnabled = true
        webViewMap.settings.domStorageEnabled = true
        webViewMap.settings.cacheMode = WebSettings.LOAD_CACHE_ELSE_NETWORK
        webViewMap.webViewClient = WebViewClient()
        webViewMap.webChromeClient = WebChromeClient()
        webViewMap.addJavascriptInterface(MapBridge(), "AndroidMap")
        webViewMap.loadDataWithBaseURL(
            "https://maps.google.com",
            buildGoogleStyleLeafletHtml(selectedLat, selectedLon),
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
                    fetchReverseAddress(selectedLat, selectedLon)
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
        searchExecutor.shutdownNow()
        reverseGeocodeExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun updateCoordsLabel() {
        tvMapSelectedCoords.text = String.format(Locale.US, "%.6f, %.6f", selectedLat, selectedLon)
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
                            res = listOfNotNull(addr.locality, addr.adminArea, addr.countryName)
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
                        listOfNotNull(addr.locality, addr.adminArea, addr.countryName)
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

    private fun performSearch() {
        val query = etMapSearch.text?.toString()?.trim().orEmpty()
        if (query.isEmpty()) return

        // Direct coordinate paste inside map search bar!
        CoordinateParser.parsePlainCoordinates(query)?.let { (lat, lon) ->
            selectedLat = lat
            selectedLon = lon
            updateCoordsLabel()
            fetchReverseAddress(lat, lon)
            webViewMap.evaluateJavascript("setPin($lat, $lon, 16);", null)
            return
        }

        btnMapSearch.isEnabled = false
        searchExecutor.execute {
            val candidates = searchMultipleCandidates(query)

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
                        val labels = candidates.map { it.third }.toTypedArray()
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

    private fun applyPickedCandidate(candidate: Triple<Double, Double, String>, fallbackQuery: String) {
        val (foundLat, foundLon, displayName) = candidate
        selectedLat = foundLat
        selectedLon = foundLon
        updateCoordsLabel()
        fetchReverseAddress(foundLat, foundLon)
        if (etMapLocationName.text.isNullOrBlank()) {
            etMapLocationName.setText(displayName.substringBefore("،").ifBlank { fallbackQuery })
        }
        webViewMap.evaluateJavascript("setPin($foundLat, $foundLon, 16);", null)
    }

    private fun searchMultipleCandidates(query: String): List<Triple<Double, Double, String>> {
        val results = mutableListOf<Triple<Double, Double, String>>()
        // 1. Photon worldwide (fast & returns rich city+country labels)
        var conn: HttpURLConnection? = null
        try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = URL("https://photon.komoot.io/api/?q=$encoded&limit=5")
            conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 7000
                readTimeout = 7000
                setRequestProperty("User-Agent", "LocationPinAndroidApp/5.0")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val features = JSONObject(body).optJSONArray("features")
            if (features != null) {
                for (i in 0 until features.length()) {
                    val f = features.optJSONObject(i) ?: continue
                    val coords = f.getJSONObject("geometry").getJSONArray("coordinates")
                    val props = f.optJSONObject("properties")
                    val label = listOfNotNull(
                        props?.optString("name")?.takeIf { it.isNotBlank() },
                        props?.optString("city")?.takeIf { it.isNotBlank() },
                        props?.optString("country")?.takeIf { it.isNotBlank() }
                    ).distinct().joinToString("، ").ifBlank { query }
                    results.add(Triple(coords.getDouble(1), coords.getDouble(0), label))
                }
            }
        } catch (_: Exception) {
            // Fall through to Android Geocoder.
        } finally {
            conn?.disconnect()
        }

        if (results.isNotEmpty()) return results

        searchWithAndroidGeocoder(query, Locale.US)?.let { results.add(it) }
        if (results.isEmpty()) {
            searchWithAndroidGeocoder(query, Locale.getDefault())?.let { results.add(it) }
        }
        if (results.isEmpty()) {
            searchWithNominatim(query)?.let { results.add(it) }
        }
        return results
    }

    private fun searchWithAndroidGeocoder(query: String, locale: Locale): Triple<Double, Double, String>? {
        if (!Geocoder.isPresent()) return null
        return try {
            val geocoder = Geocoder(this, locale)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                var result: Triple<Double, Double, String>? = null
                val latch = CountDownLatch(1)
                geocoder.getFromLocationName(query, 1) { addresses ->
                    val first = addresses.firstOrNull()
                    if (first != null) {
                        val name = first.featureName ?: first.locality ?: first.countryName ?: query
                        result = Triple(first.latitude, first.longitude, name)
                    }
                    latch.countDown()
                }
                latch.await(5, TimeUnit.SECONDS)
                result
            } else {
                @Suppress("DEPRECATION")
                val addresses = geocoder.getFromLocationName(query, 1)
                val first = addresses?.firstOrNull() ?: return null
                val name = first.featureName ?: first.locality ?: first.countryName ?: query
                Triple(first.latitude, first.longitude, name)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun searchWithPhoton(query: String): Triple<Double, Double, String>? {
        var conn: HttpURLConnection? = null
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = URL("https://photon.komoot.io/api/?q=$encoded&limit=1")
            conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("User-Agent", "LocationPinAndroidApp/4.0")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val features = JSONObject(body).optJSONArray("features") ?: return null
            if (features.length() == 0) return null
            val first = features.getJSONObject(0)
            val coords = first.getJSONObject("geometry").getJSONArray("coordinates")
            val lon = coords.getDouble(0)
            val lat = coords.getDouble(1)
            val props = first.optJSONObject("properties")
            val name = props?.optString("name").orEmpty().ifBlank { query }
            Triple(lat, lon, name)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun searchWithNominatim(query: String): Triple<Double, Double, String>? {
        var conn: HttpURLConnection? = null
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = URL("https://nominatim.openstreetmap.org/search?format=json&limit=1&q=$encoded")
            conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("User-Agent", "LocationPinAndroidApp/4.0 (contact: support@locationpin.app)")
                setRequestProperty("Accept-Language", "ar,en")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val arr = JSONArray(body)
            if (arr.length() == 0) return null
            val obj = arr.getJSONObject(0)
            val lat = obj.optString("lat").toDoubleOrNull() ?: return null
            val lon = obj.optString("lon").toDoubleOrNull() ?: return null
            val name = obj.optString("name").ifBlank { query }
            Triple(lat, lon, name)
        } catch (_: Exception) {
            null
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
                fetchReverseAddress(lat, lon)
            }
        }
    }

    private fun buildGoogleStyleLeafletHtml(lat: Double, lon: Double): String {
        return """
            <!DOCTYPE html>
            <html>
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
              <link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css" />
              <script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js"></script>
              <style>
                html, body, #map { margin: 0; padding: 0; width: 100%; height: 100%; }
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
                var map = L.map('map', { zoomControl: true, preferCanvas: true }).setView([$lat, $lon], 15);

                var googleNormal = L.tileLayer('https://mt{s}.google.com/vt/lyrs=m&hl=ar&x={x}&y={y}&z={z}', {
                  maxZoom: 20, subdomains: ['0','1','2','3'], attribution: 'Google Maps'
                });
                var googleSat = L.tileLayer('https://mt{s}.google.com/vt/lyrs=s&hl=ar&x={x}&y={y}&z={z}', {
                  maxZoom: 20, subdomains: ['0','1','2','3'], attribution: 'Google Satellite'
                });
                var googleHybrid = L.tileLayer('https://mt{s}.google.com/vt/lyrs=y&hl=ar&x={x}&y={y}&z={z}', {
                  maxZoom: 20, subdomains: ['0','1','2','3'], attribution: 'Google Hybrid'
                });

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
                  map.panTo(e.latlng, { animate: true });
                });
                function setPin(lat, lon, zoom) {
                  map.setView([lat, lon], zoom || 16, { animate: true });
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
